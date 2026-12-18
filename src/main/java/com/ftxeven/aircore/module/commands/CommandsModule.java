package com.ftxeven.aircore.module.commands;

import com.ftxeven.aircore.command.CommandDispatcher;
import com.ftxeven.aircore.command.Feedback;
import com.ftxeven.aircore.command.player.PlayerTargetResolver;
import com.ftxeven.aircore.command.player.Selectors;
import com.ftxeven.aircore.config.CommandsConfig;
import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.core.action.ActionDispatcher;
import com.ftxeven.aircore.core.action.ActionParser;
import com.ftxeven.aircore.core.command.DurationUnits;
import com.ftxeven.aircore.core.command.DynamicCommand;
import com.ftxeven.aircore.core.command.DynamicCommandRegistry;
import com.ftxeven.aircore.core.command.tabcomplete.TabCompleteEngine;
import com.ftxeven.aircore.core.condition.ConditionEvaluator;
import com.ftxeven.aircore.core.condition.FlagGate;
import com.ftxeven.aircore.gui.PluginGuiManager;
import com.ftxeven.aircore.gui.action.ActionSupport;
import com.ftxeven.aircore.module.announcements.AnnouncementsModule;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.CommandDef;
import com.ftxeven.aircore.module.economy.EconomyModule;
import com.ftxeven.aircore.module.variables.VariableFeedback;
import com.ftxeven.aircore.module.variables.VariablesModule;
import com.ftxeven.aircore.service.ServiceManager;
import com.ftxeven.aircore.util.Messenger;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

public final class CommandsModule {

    private final JavaPlugin plugin;
    private final ConfigManager configs;
    private final Messenger messenger;
    private final ServiceManager services;
    private final PluginGuiManager guis;
    private final VariablesModule variables;
    private final AnnouncementsModule announcements;
    private final EconomyModule economy;
    private final CommandPermissions permissions = new CommandPermissions();
    private final DurationUnits durations;
    private final Selectors selectors;
    private final ArgParser parser;
    private final CommandActions actions;
    private final CommandActionRunner runner;
    private final CommandRequirements requirements;

    private volatile CommandCatalog catalog = CommandCatalog.EMPTY;

    // root path -> the labels it was registered under; null until register()
    private volatile Map<String, Set<String>> registered;

    public CommandsModule(JavaPlugin plugin,
                          ConfigManager configs,
                          Messenger messenger,
                          ServiceManager services,
                          PluginGuiManager guis,
                          VariablesModule variables,
                          AnnouncementsModule announcements,
                          EconomyModule economy) {
        this.plugin = plugin;
        this.configs = configs;
        this.messenger = messenger;
        this.services = services;
        this.guis = guis;
        this.variables = variables;
        this.announcements = announcements;
        this.economy = economy;
        this.durations = new DurationUnits(() -> configs.commands().durationUnits());

        this.selectors = new Selectors(() -> configs.commands().selectors());
        ConditionEvaluator conditions = new ConditionEvaluator(plugin.getLogger()::warning);

        this.parser = new ArgParser(
                configs,
                services.players(),
                new PlayerTargetResolver(services.players(), configs::main),
                selectors,
                durations);

        this.actions = new CommandActions(
                guis,
                services.players(),
                selectors,
                variables,
                new VariableFeedback(configs, new Feedback(configs, messenger, services)),
                announcements);

        this.runner = new CommandActionRunner(
                new ActionDispatcher<>(actions.registry(), new ActionParser(plugin.getLogger()), conditions, new FlagGate()),
                conditions,
                messenger,
                services.players(),
                plugin.getLogger());

        this.requirements = new CommandRequirements(
                configs,
                conditions,
                economy,
                services.itemTaker(),
                plugin.getLogger());
    }

    // Lifecycle

    public void start() {
        load();
    }

    public void reload() {
        load();
    }

    public void stop() {
        permissions.sync(Set.of());
    }

    private void load() {
        CommandValidator.Environment environment = new CommandValidator.Environment(
                builtinLabels(),
                durations,
                actions::knows,
                this::guiEnabled,
                variables,
                announcements,
                economy);

        CommandCatalog built = CommandCatalog.build(
                configs.customCommands(),
                environment,
                plugin.getLogger()::warning);

        catalog = built;
        permissions.sync(built.permissions());
        warnLate(built);
    }

    // Registers the root commands that loaded, once, at startup (CommandManager). A label can't be added later, but
    // everything else in the files applies on reload: the executors read the catalog on every run
    public void register(DynamicCommandRegistry registry,
                         TabCompleteEngine tabs,
                         CommandDispatcher dispatcher) {
        CommandInvoker invoker = new CommandInvoker(
                configs,
                messenger,
                services,
                parser,
                runner,
                requirements,
                dispatcher,
                tabs,
                selectors,
                plugin.getLogger());
        Map<String, Set<String>> labels = new HashMap<>();

        for (CommandDef root : catalog.roots()) {
            registry.register(root.name(), root.aliases(), root.permission(), new Executor(root.path(), invoker));
            labels.put(root.path(), labelsOf(root));
        }

        registered = labels;
    }

    private void warnLate(CommandCatalog built) {
        Map<String, Set<String>> known = registered;

        if (known == null) {
            return;
        }

        for (CommandDef root : built.roots()) {
            if (!labelsOf(root).equals(known.get(root.path()))) {
                plugin.getLogger().warning("Custom command '" + root.path() + "' was added or has new labels since startup - "
                        + "they will not work until the server restarts");
            }
        }
    }

    private static Set<String> labelsOf(CommandDef def) {
        Set<String> labels = new LinkedHashSet<>();

        labels.add(def.name());
        labels.addAll(def.aliases());

        return labels;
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

    // Environment

    private boolean guiEnabled(String id) {
        return ActionSupport.guiEnabled(guis.guis(), id);
    }

    // every label AirCore's own commands.yml registers, so a custom command can't take one
    private Map<String, String> builtinLabels() {
        Map<String, String> labels = new HashMap<>();

        labels.put("aircore", "the /aircore command");

        for (CommandsConfig.Bundle bundle : configs.commands().bundles().values()) {
            if (!bundle.enabled()) {
                continue;
            }

            for (DynamicCommand command : bundle.commands().values()) {
                if (!command.enabled()) {
                    continue;
                }

                String owner = "the built-in command '" + command.name() + "'";

                claim(labels, command.name(), owner);
                command.aliases().forEach(alias -> claim(labels, alias, owner));
            }
        }

        configs.commands().shortcuts().forEach((key, shortcut) -> {
            String owner = "the shortcut '" + key + "'";

            claim(labels, key, owner);
            shortcut.aliases().forEach(alias -> claim(labels, alias, owner));
        });

        return labels;
    }

    private static void claim(Map<String, String> labels,
                              String label,
                              String owner) {
        labels.putIfAbsent(label.toLowerCase(Locale.ROOT), owner);
    }

    private final class Executor implements CommandExecutor, TabCompleter {

        private final String path;
        private final CommandInvoker invoker;

        private Executor(String path,
                         CommandInvoker invoker) {
            this.path = path;
            this.invoker = invoker;
        }

        @Override
        public boolean onCommand(CommandSender sender,
                                 Command command,
                                 String label,
                                 String[] args) {
            CommandDef def = catalog.find(path);

            if (def != null) {
                invoker.run(def, sender, label, args);
            }

            return true;
        }

        @Override
        public List<String> onTabComplete(CommandSender sender,
                                          Command command,
                                          String label,
                                          String[] args) {
            CommandDef def = catalog.find(path);

            return def != null
                    ? invoker.complete(def, sender, args)
                    : List.of();
        }
    }
}