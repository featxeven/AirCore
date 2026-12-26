package com.ftxeven.aircore.module;

import com.ftxeven.aircore.AirCore;
import com.ftxeven.aircore.command.Feedback;
import com.ftxeven.aircore.command.player.PlayerLookup;
import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.core.action.ActionEngine;
import com.ftxeven.aircore.core.action.CommonActions;
import com.ftxeven.aircore.core.action.SenderScope;
import com.ftxeven.aircore.core.command.argument.Targets;
import com.ftxeven.aircore.core.condition.ConditionEvaluator;
import com.ftxeven.aircore.model.PlayerProfile;
import com.ftxeven.aircore.module.afk.AfkModule;
import com.ftxeven.aircore.module.announcements.AnnouncementsModule;
import com.ftxeven.aircore.module.chat.ChatModule;
import com.ftxeven.aircore.module.commands.CommandsModule;
import com.ftxeven.aircore.module.economy.EconomyModule;
import com.ftxeven.aircore.module.events.EventsModule;
import com.ftxeven.aircore.module.homes.HomesModule;
import com.ftxeven.aircore.module.kits.KitsModule;
import com.ftxeven.aircore.module.placeholders.PlaceholdersModule;
import com.ftxeven.aircore.module.teleport.TeleportModule;
import com.ftxeven.aircore.module.variables.VariablesModule;
import com.ftxeven.aircore.service.ServiceManager;
import com.ftxeven.aircore.core.message.Messenger;
import com.ftxeven.aircore.core.util.Scheduler;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.logging.Level;

// builds the modules, and passes the server's lifecycle on to them
public final class ModuleManager {

    private final AirCore plugin;
    private final List<PluginModule> modules = new ArrayList<>(); // in dependency order

    private PlaceholdersModule placeholders;
    private AnnouncementsModule announcements;
    private VariablesModule variables;
    private AfkModule afk;
    private ChatModule chat;
    private TeleportModule teleport;
    private HomesModule homes;
    private KitsModule kits;
    private EconomyModule economy;
    private CommandsModule commands;

    public ModuleManager(AirCore plugin) {
        this.plugin = plugin;
    }

    // Lifecycle

    public boolean load() {
        try {
            create(context());
            modules.forEach(PluginModule::start);
            register(new ActivityListener(this));

            return true;
        } catch (Exception | LinkageError e) {
            plugin.getLogger().log(Level.SEVERE, "Failed to load the modules, aborting startup", e);

            return false;
        }
    }

    public void reload() {
        modules.forEach(PluginModule::reload);
    }

    public void stop() {
        modules.reversed().forEach(PluginModule::stop);
    }

    // Players

    public void join(Player player) {
        forEnabled(module -> module.join(player));
    }

    public void ready(Player player,
                      PlayerProfile profile,
                      boolean firstJoin) {
        forEnabled(module -> module.ready(player, profile, firstJoin));
    }

    public void quit(Player player) {
        modules.forEach(module -> module.quit(player));
    }

    void forEnabled(Consumer<PluginModule> action) {
        for (PluginModule module : modules) {
            if (module.enabled()) {
                action.accept(module);
            }
        }
    }

    // Accessors

    public PlaceholdersModule placeholders() {
        return placeholders;
    }

    public AnnouncementsModule announcements() {
        return announcements;
    }

    public VariablesModule variables() {
        return variables;
    }

    public AfkModule afk() {
        return afk;
    }

    public ChatModule chat() {
        return chat;
    }

    public TeleportModule teleport() {
        return teleport;
    }

    public HomesModule homes() {
        return homes;
    }

    public KitsModule kits() {
        return kits;
    }

    public EconomyModule economy() {
        return economy;
    }

    public CommandsModule commands() {
        return commands;
    }

    // Internals

    // a module can only be handed the ones added above it
    private void create(ModuleContext context) {
        add(context.countdowns());
        placeholders = add(new PlaceholdersModule(context));
        add(new EventsModule(context)); // early, so join messages come first
        announcements = add(new AnnouncementsModule(context));
        variables = add(new VariablesModule(context));
        afk = add(new AfkModule(context));
        chat = add(new ChatModule(context, afk));
        teleport = add(new TeleportModule(context, afk));
        homes = add(new HomesModule(context, teleport));
        kits = add(new KitsModule(context));
        economy = add(new EconomyModule(context, afk));
        commands = add(new CommandsModule(context, economy, variables, announcements));
    }

    private <M extends PluginModule> M add(M module) {
        modules.add(module);

        if (module instanceof Listener listener) {
            register(listener);
        }

        return module;
    }

    private void register(Listener listener) {
        Bukkit.getPluginManager().registerEvents(listener, plugin);
    }

    private ModuleContext context() {
        ConfigManager configs = plugin.configs();
        Messenger messenger = plugin.messenger();
        ServiceManager services = plugin.services();
        Feedback feedback = new Feedback(configs, messenger, services);
        ConditionEvaluator conditions = new ConditionEvaluator(plugin.getLogger()::warning);
        Targets targets = new Targets(
                new PlayerLookup(services.profiles(), configs::main),
                () -> configs.commands().selectors(),
                feedback);

        return new ModuleContext(
                plugin,
                configs,
                messenger,
                services,
                feedback,
                GroupResolver.create(plugin),
                conditions,
                targets,
                actions(conditions, services, targets),
                new Countdowns());
    }

    // the one engine behind every module's actions: a key registered on it works in any YAML file
    private ActionEngine<SenderScope> actions(ConditionEvaluator conditions,
                                              ServiceManager services,
                                              Targets targets) {
        ActionEngine<SenderScope> actions = new ActionEngine<>(conditions, plugin.getLogger());
        CommonActions.all(targets).forEach(actions::register);

        // %target% and %target_realname% inside an 'each' block
        actions.members((scope, name) -> {
            List<UUID> ids = scope.members(name);

            return CompletableFuture
                    .supplyAsync(() -> services.profiles().identities(ids), Scheduler::runAsync)
                    .thenApply(found -> ids.stream()
                            .map(found::get)
                            .filter(Objects::nonNull)
                            .map(identity -> scope.copy()
                                    .put(values -> services.names().of(identity).writeTo(values, "target")))
                            .toList());
        });

        return actions;
    }
}