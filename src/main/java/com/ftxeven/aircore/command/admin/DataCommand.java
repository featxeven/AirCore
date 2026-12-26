package com.ftxeven.aircore.command.admin;

import com.ftxeven.aircore.AirCore;
import com.ftxeven.aircore.command.Feedback;
import com.ftxeven.aircore.config.StorageConfig;
import com.ftxeven.aircore.transfer.TransferOptions;
import com.ftxeven.aircore.transfer.backend.TransferTask;
import com.ftxeven.aircore.transfer.importer.ImportSource;
import com.ftxeven.aircore.transfer.importer.ImportSources;
import com.ftxeven.aircore.transfer.importer.ImportTask;
import com.ftxeven.aircore.core.util.Scheduler;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.logging.Level;

// console-only commands that rewrite stored data: "migrate" and "transfer"
final class DataCommand extends Subcommand {

    private static final List<String> FLAGS = List.of("--dry-run", "--overwrite", "--force");

    private final AirCore plugin;
    private final Arity positional;
    private final Collection<String> choices;
    private final String onlineRisk;
    private final Planner planner;
    private final AtomicBoolean running = new AtomicBoolean();

    private DataCommand(AirCore plugin,
                        Feedback feedback,
                        String name,
                        String arguments,
                        Arity positional,
                        Collection<String> choices,
                        String onlineRisk,
                        Planner planner) {
        super(feedback, name, arguments, Arity.atLeast(positional.min()));
        this.plugin = plugin;
        this.positional = positional;
        this.choices = choices;
        this.onlineRisk = onlineRisk;
        this.planner = planner;
    }

    static DataCommand migrate(AirCore plugin,
                               Feedback feedback) {
        return new DataCommand(plugin, feedback, "migrate",
                "<" + String.join("|", ImportSources.ids()) + "> [path] [flags]",
                Arity.atLeast(1),
                ImportSources.ids(),
                "Their data would be overwritten when they disconnect.",
                (sender, values) -> importPlan(plugin, sender, values));
    }

    static DataCommand transfer(AirCore plugin,
                                Feedback feedback) {
        List<String> storages = Arrays.stream(StorageConfig.Driver.values())
                .map(driver -> driver.name().toLowerCase(Locale.ROOT))
                .toList();

        return new DataCommand(plugin, feedback, "transfer",
                "<from> <to> [flags]",
                Arity.exactly(2),
                storages,
                "Their data can still change while it is copied.",
                (sender, values) -> transferPlan(plugin, sender, values));
    }

    @Override
    public void execute(Invocation invocation) {
        CommandSender sender = invocation.sender();

        if (sender instanceof Player) {
            feedback.send(sender, "errors.access.console-only");
            return;
        }

        List<String> values = new ArrayList<>();
        Set<String> flags = new LinkedHashSet<>();

        for (String arg : invocation.args()) {
            if (arg.startsWith("--")) {
                flags.add(arg.toLowerCase(Locale.ROOT));
            } else {
                values.add(arg);
            }
        }

        if (positional.tooFew(values.size()) || positional.tooMany(values.size())) {
            sendUsage(invocation);
            return;
        }

        Optional<String> unknown = flags.stream().filter(flag -> !FLAGS.contains(flag)).findFirst();

        if (unknown.isPresent()) {
            reply(sender, "Unknown flag '" + unknown.get() + "'. Usage: " + invocation.format(usage(sender)));
            return;
        }

        boolean force = flags.contains("--force");
        int online = Bukkit.getOnlinePlayers().size();

        if (!force && online > 0) {
            reply(sender, online + " player(s) are online. " + onlineRisk + " Kick everyone first, or add --force.");
            return;
        }

        TransferOptions options =
                new TransferOptions(flags.contains("--dry-run"), flags.contains("--overwrite"), force);

        planner.plan(sender, values).ifPresent(job -> launch(sender, options, job));
    }

    private void launch(CommandSender sender,
                        TransferOptions options,
                        Job job) {
        if (!running.compareAndSet(false, true)) {
            reply(sender, "The " + name() + " command is already running.");
            return;
        }

        Scheduler.runAsync(() -> {
            try {
                job.run(options, line -> Scheduler.runGlobal(() -> reply(sender, line)));
            } catch (Exception e) {
                plugin.getLogger().log(Level.SEVERE, "The " + name() + " command failed", e);
                Scheduler.runGlobal(() -> reply(sender, "The " + name() + " command failed: " + e.getMessage()));
            } finally {
                running.set(false);
            }
        });
    }

    @Override
    protected Collection<String> suggestions(CommandSender sender,
                                             String[] args) {
        if (args.length <= positional.min()) {
            return choices;
        }

        List<String> unused = new ArrayList<>(FLAGS);
        Arrays.stream(args, 0, args.length - 1).forEach(arg -> unused.remove(arg.toLowerCase(Locale.ROOT)));
        return unused;
    }

    // Plans

    private static Optional<Job> importPlan(AirCore plugin,
                                            CommandSender sender,
                                            List<String> values) {
        Optional<ImportSource> found = ImportSources.byId(values.getFirst());

        if (found.isEmpty()) {
            reply(sender, "Unknown migration source '" + values.getFirst() + "'. Available: "
                    + String.join(", ", ImportSources.ids()));
            return Optional.empty();
        }

        ImportSource source = found.get();
        // paths may hold spaces
        String typed = values.size() > 1
                ? String.join(" ", values.subList(1, values.size()))
                : source.defaultPath();
        Path root;

        try {
            Path path = Path.of(typed);
            // plugins/AirCore -> plugins -> server root
            Path serverRoot = plugin.getDataFolder().getAbsoluteFile().toPath().getParent().getParent();
            root = (path.isAbsolute() ? path : serverRoot.resolve(path)).normalize();
        } catch (InvalidPathException e) {
            reply(sender, "Invalid path: " + e.getMessage());
            return Optional.empty();
        }

        if (!Files.exists(root)) {
            reply(sender, "Nothing found at " + root);
            reply(sender, source.pathHint());
            return Optional.empty();
        }

        return Optional.of((options, output) -> {
            if (!options.dryRun()) {
                output.accept("Back up your database before continuing if you haven't already.");
            }

            new ImportTask(plugin, source, root, options, output).run();
        });
    }

    private static Optional<Job> transferPlan(AirCore plugin,
                                              CommandSender sender,
                                              List<String> values) {
        Optional<StorageConfig.Driver> from = driver(sender, values.get(0));
        Optional<StorageConfig.Driver> to = from.isPresent() ? driver(sender, values.get(1)) : Optional.empty();

        if (to.isEmpty()) {
            return Optional.empty();
        }

        if (from.get().canonical() == to.get().canonical()) {
            reply(sender, "Source and target are the same storage.");
            return Optional.empty();
        }

        // both ends use the settings of storage.yml, each with its own driver section
        StorageConfig.Database active = plugin.configs().storage().database();
        StorageConfig.Database source = active.withDriver(from.get());
        StorageConfig.Database target = active.withDriver(to.get());

        return Optional.of((options, output) -> new TransferTask(plugin, source, target, options, output).run());
    }

    private static Optional<StorageConfig.Driver> driver(CommandSender sender,
                                                         String typed) {
        Optional<StorageConfig.Driver> driver = Arrays.stream(StorageConfig.Driver.values())
                .filter(value -> value.name().equalsIgnoreCase(typed))
                .findFirst();

        if (driver.isEmpty()) {
            reply(sender, "Unknown storage '" + typed + "'.");
        }

        return driver;
    }

    private static void reply(CommandSender sender,
                              String message) {
        sender.sendMessage(Component.text(message));
    }

    // Types

    // checks the positional arguments, empty once the sender has been told what is wrong
    private interface Planner {
        Optional<Job> plan(CommandSender sender,
                           List<String> values);
    }

    // the work itself, run off-thread
    private interface Job {
        void run(TransferOptions options,
                 Consumer<String> output) throws Exception;
    }
}