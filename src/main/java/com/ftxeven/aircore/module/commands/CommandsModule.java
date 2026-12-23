package com.ftxeven.aircore.module.commands;

import com.ftxeven.aircore.command.Feedback;
import com.ftxeven.aircore.command.player.PlayerLookup;
import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.core.command.CommandRegistrar;
import com.ftxeven.aircore.core.command.argument.DurationUnits;
import com.ftxeven.aircore.core.command.argument.Targets;
import com.ftxeven.aircore.core.command.tabcomplete.TabCompleteEngine;
import com.ftxeven.aircore.core.condition.ConditionEvaluator;
import com.ftxeven.aircore.gui.PluginGuiManager;
import com.ftxeven.aircore.gui.action.ActionSupport;
import com.ftxeven.aircore.module.announcements.AnnouncementsModule;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.CommandDef;
import com.ftxeven.aircore.module.economy.EconomyModule;
import com.ftxeven.aircore.module.variables.VariableFeedback;
import com.ftxeven.aircore.module.variables.VariablesModule;
import com.ftxeven.aircore.service.ServiceManager;
import com.ftxeven.aircore.util.Messenger;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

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
    private final ArgParser parser;
    private final CommandActions actions;
    private final CommandRequirements requirements;

    private volatile CommandCatalog catalog = CommandCatalog.EMPTY;
    // the labels built-in commands hold, which a custom one can't take
    private volatile Map<String, String> reserved = Map.of();
    // root path -> the labels it was registered under, null until register()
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

        ConditionEvaluator conditions = new ConditionEvaluator(plugin.getLogger()::warning);
        PlayerLookup resolver = new PlayerLookup(services.players(), configs::main);
        Feedback feedback = new Feedback(configs, messenger, services);
        Targets targets = new Targets(resolver, () -> configs.commands().selectors(), feedback);

        this.parser = new ArgParser(configs, services.players(), resolver, targets, durations);
        this.actions = new CommandActions(
                conditions,
                guis,
                services.players(),
                targets,
                variables,
                new VariableFeedback(configs, feedback),
                announcements,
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
        // loading waits for register(), the first moment the built-in labels are known
    }

    public void reload() {
        load();
    }

    public void stop() {
        permissions.sync(Set.of());
    }

    private void load() {
        CommandValidator.Environment environment = new CommandValidator.Environment(
                reserved,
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

    // Once, at startup and after the built-in commands (CommandManager). A root label can't be added later, but
    // everything else in the files applies on reload
    public void register(CommandRegistrar registrar,
                         TabCompleteEngine completer) {
        reserved = registrar.labels().stream()
                .collect(Collectors.toUnmodifiableMap(Function.identity(), label -> "a built-in command"));
        load();

        CommandInvoker invoker = new CommandInvoker(
                configs,
                messenger,
                services,
                parser,
                requirements,
                actions,
                completer,
                () -> catalog,
                plugin.getLogger());
        Map<String, Set<String>> labels = new HashMap<>();

        for (CommandDef root : catalog.roots()) {
            registrar.register(invoker.handler(root));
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
                plugin.getLogger().warning("Custom command '" + root.path() + "' was added or has new labels since "
                        + "startup - they will not work until the server restarts");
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
}