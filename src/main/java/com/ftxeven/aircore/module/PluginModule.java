package com.ftxeven.aircore.module;

import com.ftxeven.aircore.model.PlayerProfile;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerMoveEvent;

// one feature. Everything is optional, and a module also implements Listener for events only it needs.
// Actions are registered in the constructor, as 'start' checks YAML that uses them
public interface PluginModule {

    // a disabled module hears nothing from players, but is still told when they leave
    default boolean enabled() {
        return true;
    }

    // Lifecycle

    // once every module exists
    default void start() {}

    default void reload() {}

    default void stop() {}

    // Players, each on their own thread

    default void join(Player player) {}

    // the profile is loaded and applied
    default void ready(Player player,
                       PlayerProfile profile,
                       boolean firstJoin) {}

    default void quit(Player player) {}

    default void activity(Player player,
                          ActivityRules.Trigger trigger) {}

    // override to keep a module's own command from counting
    default void command(Player player,
                         String label) {
        activity(player, ActivityRules.Trigger.COMMAND);
    }

    default void moved(PlayerMoveEvent event) {}
}