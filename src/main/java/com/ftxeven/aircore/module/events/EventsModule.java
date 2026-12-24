package com.ftxeven.aircore.module.events;

import com.ftxeven.aircore.core.action.ActionList;
import com.ftxeven.aircore.model.PlayerProfile;
import com.ftxeven.aircore.module.ModuleContext;
import com.ftxeven.aircore.module.PluginModule;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.jetbrains.annotations.Nullable;

// what happens on join, leave and death
public final class EventsModule implements PluginModule, Listener {

    private final ModuleContext context;
    private final EventsConfig config;
    private final DeathMessages deaths;

    public EventsModule(ModuleContext context) {
        this.context = context;
        this.config = context.configs().events();
        this.deaths = new DeathMessages(context);
    }

    // Lifecycle

    @Override
    public boolean enabled() {
        return config.enabled();
    }

    @Override
    public void start() {
        config.actions().forEach(actions -> context.actions().check(actions, problem ->
                context.logger().warning(config.fileName() + ": " + problem)));
    }

    @Override
    public void reload() {
        start();
    }

    // Join

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        if (enabled() && config.join().enabled()) {
            event.joinMessage(null);
        }
    }

    // once the profile is loaded, so names and join numbers are right
    @Override
    public void ready(Player player,
                      PlayerProfile profile,
                      boolean firstJoin) {
        if (!config.join().enabled()) {
            return;
        }

        EventsConfig.Greeting greeting = config.join().greeting(firstJoin, context.groups().primaryGroup(player));

        if (greeting != null) {
            greet(player, profile, greeting.motd(), "join-motd");
            greet(player, profile, greeting.broadcast(), "join-broadcast");
        }
    }

    // Leave and death

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        if (!enabled() || !config.leave().enabled()) {
            return;
        }

        event.quitMessage(null);

        Player player = event.getPlayer();
        ActionList actions = context.groups().pick(config.leave().groups(), player);

        if (actions != null) {
            context.actions().run(actions, context.scope(player, "leave message"));
        }
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        EventsConfig.Death death = config.death();

        if (!enabled() || !death.enabled() || death.disabledWorlds().contains(player.getWorld().getName())) {
            return;
        }

        event.deathMessage(null);
        deaths.broadcast(player);
    }

    // Internals

    // 'each: online' goes through everyone on the server
    private void greet(Player player,
                       PlayerProfile profile,
                       @Nullable ActionList actions,
                       String key) {
        if (actions == null) {
            return;
        }

        context.actions().run(actions, context.scope(player, key)
                .put("join_number", String.valueOf(profile.joinNumber()))
                .members("online", Bukkit.getOnlinePlayers().stream().map(Player::getUniqueId).toList())
                .bossBar(key));
    }
}