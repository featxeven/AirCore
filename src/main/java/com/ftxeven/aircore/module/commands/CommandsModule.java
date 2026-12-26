package com.ftxeven.aircore.module.commands;

import com.ftxeven.aircore.core.action.ActionHandler;
import com.ftxeven.aircore.core.action.SenderScope;
import com.ftxeven.aircore.core.command.CommandRegistrar;
import com.ftxeven.aircore.core.command.argument.DurationUnits;
import com.ftxeven.aircore.core.command.tabcomplete.TabCompleteEngine;
import com.ftxeven.aircore.core.gui.GuiSession;
import com.ftxeven.aircore.core.action.ActionArgs;
import com.ftxeven.aircore.module.ModuleContext;
import com.ftxeven.aircore.module.PluginModule;
import com.ftxeven.aircore.module.announcements.AnnouncementsModule;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.CommandDef;
import com.ftxeven.aircore.module.economy.EconomyModule;
import com.ftxeven.aircore.module.variables.VariablesModule;
import com.ftxeven.aircore.core.util.Scheduler;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.plugin.PluginManager;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.stream.Collectors;

// custom commands: loading and registering them. Also brings the [open] action, usable in any YAML file
public final class CommandsModule implements PluginModule {

    private static final String PERMISSION_NOTE = "Defined by a custom command in modules/commands";
    private static final CompletableFuture<Void> DONE = CompletableFuture.completedFuture(null);

    private final ModuleContext context;
    private final CommandValidator validator;
    private final CommandRunner runner;
    private final Set<String> permissions = new HashSet<>(); // global thread only

    private volatile CommandCatalog catalog = CommandCatalog.EMPTY;
    private volatile Map<String, String> reserved = Map.of(); // labels the built-in commands hold
    private volatile @Nullable Map<String, Set<String>> registered; // root path -> labels, null until register()

    public CommandsModule(ModuleContext context,
                          EconomyModule economy,
                          VariablesModule variables,
                          AnnouncementsModule announcements) {
        this.context = context;

        DurationUnits durations = new DurationUnits(() -> context.configs().commands().durationUnits());
        CommandMessages messages = new CommandMessages(context, economy.formatter());

        this.validator = new CommandValidator(context, economy, variables, announcements, durations);
        this.runner = new CommandRunner(
                context,
                new ArgParser(context, messages, durations),
                new CommandRequirements(context, economy, messages),
                messages,
                () -> catalog);

        context.actions().register("open", ActionHandler.<SenderScope>awaited(this::open));
    }

    // Lifecycle: loading first waits for register(), when the built-in labels are known

    @Override
    public void reload() {
        load();
    }

    @Override
    public void stop() {
        syncPermissions(Set.of());
    }

    // once, at startup, after the built-in commands. New root labels need a restart, the rest applies on reload
    public void register(CommandRegistrar registrar,
                         TabCompleteEngine completer) {
        reserved = registrar.labels().stream()
                .collect(Collectors.toUnmodifiableMap(Function.identity(), label -> "a built-in command"));
        load();

        Map<String, Set<String>> labels = new HashMap<>();

        for (CommandDef root : catalog.roots()) {
            registrar.register(runner.handler(root, completer));
            labels.put(root.path(), root.labels());
        }

        registered = labels;
    }

    // API

    // the root commands that passed validation, subcommands nested inside
    public List<CommandDef> commands() {
        return catalog.roots();
    }

    // by path: "event" or "event.start"
    public Optional<CommandDef> find(String path) {
        return Optional.ofNullable(catalog.find(path));
    }

    // Action

    // [open] gui:<id> [page:<n>] [target:<real name>]
    private CompletableFuture<Void> open(SenderScope scope,
                                         String args) {
        if (!(scope.sender() instanceof Player viewer)) {
            return DONE;
        }

        Map<String, String> params = ActionArgs.parse(args);
        params.replaceAll((name, value) -> scope.resolve(value).trim()); // after splitting, so typed text can't add params

        String gui = params.getOrDefault("gui", "");
        String target = params.get("target");
        Map<String, Object> attributes = new HashMap<>();

        if (params.containsKey("page")) {
            attributes.put(GuiSession.ATTR_PAGE, page(scope, params.get("page")));
        }

        if (target == null) {
            context.plugin().guis().open(viewer, gui, null, attributes);
            return DONE;
        }

        if (target.isEmpty()) {
            return DONE;
        }

        CompletableFuture<Void> opened = new CompletableFuture<>();

        Scheduler.continueOn(viewer, context.services().profiles().resolveUuid(target), (found, error) -> {
            if (error != null) {
                opened.completeExceptionally(error);
                return;
            }

            found.ifPresentOrElse(
                    uuid -> context.plugin().guis().open(viewer, gui, uuid, attributes),
                    () -> context.logger().warning("[open] on " + scope.origin() + " has a target '" + target
                            + "' that has never joined"));
            opened.complete(null);
        });

        return opened;
    }

    private int page(SenderScope scope,
                     String written) {
        try {
            return Math.max(1, Integer.parseInt(written));
        } catch (NumberFormatException e) {
            context.logger().warning("[open] on " + scope.origin() + " has an invalid 'page:" + written
                    + "', using the first page");
            return 1;
        }
    }

    // Internals

    private void load() {
        CommandCatalog built = CommandCatalog.build(
                context.configs().customCommands().commands().values(),
                validator,
                reserved,
                context.logger()::warning);

        catalog = built;
        syncPermissions(built.permissions());
        warnNewLabels(built);
    }

    // makes the nodes registered here equal 'nodes': new ones are added (default op), gone ones removed
    private void syncPermissions(Set<String> nodes) {
        Runnable sync = () -> {
            PluginManager manager = Bukkit.getPluginManager();

            permissions.removeIf(node -> {
                if (nodes.contains(node)) {
                    return false;
                }

                manager.removePermission(node);
                return true;
            });

            for (String node : nodes) {
                // a node defined elsewhere (plugin.yml, another plugin) keeps its own definition
                if (manager.getPermission(node) == null) {
                    manager.addPermission(new Permission(node, PERMISSION_NOTE, PermissionDefault.OP));
                    permissions.add(node);
                }
            }
        };

        if (Bukkit.isGlobalTickThread()) {
            sync.run();
        } else {
            Scheduler.runGlobal(sync);
        }
    }

    private void warnNewLabels(CommandCatalog built) {
        Map<String, Set<String>> known = registered;

        if (known == null) {
            return;
        }

        built.roots().stream()
                .filter(root -> !root.labels().equals(known.get(root.path())))
                .forEach(root -> context.logger().warning("Custom command '" + root.path()
                        + "' was added or has new labels since startup, they will not work until a restart"));
    }
}