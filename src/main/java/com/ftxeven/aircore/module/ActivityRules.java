package com.ftxeven.aircore.module;

import com.ftxeven.aircore.model.Position;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;
import org.jetbrains.annotations.Nullable;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;

// which activity a config watches: what ends afk, what cancels a countdown
public record ActivityRules(Set<Trigger> triggers,
                            double moveThreshold,
                            double lookThreshold) {

    public enum Trigger {
        MOVE, LOOK, DAMAGE, INTERACT, INVENTORY, CHAT, COMMAND;

        public String key() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public ActivityRules {
        triggers = Set.copyOf(triggers);
    }

    public static ActivityRules idle(@Nullable ConfigurationSection sec) {
        Set<Trigger> all = EnumSet.complementOf(EnumSet.of(Trigger.DAMAGE));

        return read(sec, all, all);
    }

    public static ActivityRules cancelOn(@Nullable ConfigurationSection sec) {
        return read(sec, EnumSet.allOf(Trigger.class), EnumSet.of(Trigger.MOVE, Trigger.DAMAGE));
    }

    public boolean has(Trigger trigger) {
        return triggers.contains(trigger);
    }

    public boolean tracksMovement() {
        return has(Trigger.MOVE) || has(Trigger.LOOK);
    }

    // what going from 'from' to 'to' counts as, null when it is too little
    public @Nullable Trigger movement(Position from,
                                      Position to) {
        if (has(Trigger.MOVE) && (!from.world().equals(to.world())
                || from.distanceSquared(to) >= moveThreshold * moveThreshold)) {
            return Trigger.MOVE;
        }

        double yaw = Math.abs(from.yaw() - to.yaw()) % 360;
        double turned = Math.max(Math.min(yaw, 360 - yaw), Math.abs(from.pitch() - to.pitch()));

        return has(Trigger.LOOK) && turned >= lookThreshold ? Trigger.LOOK : null;
    }

    private static ActivityRules read(@Nullable ConfigurationSection sec,
                                      Set<Trigger> supported,
                                      Set<Trigger> defaults) {
        ConfigurationSection source = sec != null ? sec : new MemoryConfiguration();
        Set<Trigger> triggers = EnumSet.noneOf(Trigger.class);

        for (Trigger trigger : supported) {
            if (source.getBoolean(trigger.key(), defaults.contains(trigger))) {
                triggers.add(trigger);
            }
        }

        return new ActivityRules(
                triggers,
                Math.max(0, source.getDouble("move-threshold", 0.15)),
                Math.max(0, source.getDouble("look-threshold", 10)));
    }
}