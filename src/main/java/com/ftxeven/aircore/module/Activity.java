package com.ftxeven.aircore.module;

import com.ftxeven.aircore.model.Position;
import com.ftxeven.aircore.util.Scheduler;
import io.papermc.paper.event.player.AsyncChatEvent;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.jetbrains.annotations.Nullable;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class Activity {

    private Activity() {
    }

    public enum Trigger {
        MOVE,
        LOOK,
        DAMAGE,
        INTERACT,
        INVENTORY,
        CHAT,
        COMMAND;

        public String key() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public static boolean isInteraction(PlayerInteractEvent event) {
        return event.getAction() != Action.PHYSICAL;
    }

    // Rules

    public record Rules(Set<Trigger> triggers,
                        double moveThreshold,
                        double lookThreshold) {

        public Rules {
            triggers = Set.copyOf(triggers);
        }

        public static Rules activity(@Nullable ConfigurationSection sec) {
            Set<Trigger> all = EnumSet.complementOf(EnumSet.of(Trigger.DAMAGE));

            return read(sec, all, all);
        }

        public static Rules cancelOn(@Nullable ConfigurationSection sec) {
            return read(sec, EnumSet.allOf(Trigger.class), EnumSet.of(Trigger.MOVE, Trigger.DAMAGE));
        }

        private static Rules read(@Nullable ConfigurationSection sec,
                                  Set<Trigger> supported,
                                  Set<Trigger> defaults) {
            ConfigurationSection source = sec != null
                    ? sec
                    : new MemoryConfiguration();
            Set<Trigger> triggers = EnumSet.noneOf(Trigger.class);

            for (Trigger trigger : supported) {
                if (source.getBoolean(trigger.key(), defaults.contains(trigger))) {
                    triggers.add(trigger);
                }
            }

            return new Rules(
                    triggers,
                    Math.max(0, source.getDouble("move-threshold", 0.15)),
                    Math.max(0, source.getDouble("look-threshold", 10)));
        }

        public boolean has(Trigger trigger) {
            return triggers.contains(trigger);
        }

        public boolean tracksMovement() {
            return has(Trigger.MOVE) || has(Trigger.LOOK);
        }

        public @Nullable Trigger movement(Position from,
                                          Position to) {
            if (has(Trigger.MOVE)
                    && (!from.world().equals(to.world())
                    || Positions.distanceSquared(from, to) >= moveThreshold * moveThreshold)) {
                return Trigger.MOVE;
            }

            if (has(Trigger.LOOK) && degreesTurned(from, to) >= lookThreshold) {
                return Trigger.LOOK;
            }

            return null;
        }

        private static double degreesTurned(Position from,
                                            Position to) {
            double yaw = Math.abs(from.yaw() - to.yaw()) % 360;

            return Math.max(Math.min(yaw, 360 - yaw), Math.abs(from.pitch() - to.pitch()));
        }
    }

    // Countdowns

    public sealed interface CancelReason {
        record Triggered(Trigger trigger) implements CancelReason {}

        record Replaced() implements CancelReason {}

        record Died() implements CancelReason {}

        record Disconnected() implements CancelReason {}
    }

    public interface Session {

        default void onTick(int secondsRemaining) { }

        default void onCancel(CancelReason reason) { }

        void onComplete();
    }

    public static final class Countdowns {

        private static final class Running {

            private final Position anchor;
            private final Rules rules;
            private final Session session;
            private int secondsLeft;
            private volatile ScheduledTask task;

            private Running(Position anchor,
                            Rules rules,
                            Session session,
                            int secondsLeft) {
                this.anchor = anchor;
                this.rules = rules;
                this.session = session;
                this.secondsLeft = secondsLeft;
            }

            private void stop() {
                ScheduledTask current = task;

                if (current != null) {
                    current.cancel();
                }
            }
        }

        private final Map<UUID, Running> active = new ConcurrentHashMap<>();

        public boolean isActive(UUID uuid) {
            return active.containsKey(uuid);
        }

        public void start(Player player,
                          double seconds,
                          boolean repeat,
                          Rules rules,
                          Session session) {
            UUID uuid = player.getUniqueId();

            cancel(uuid, new CancelReason.Replaced());

            long ticks = Math.round(seconds * 20);

            if (ticks <= 0) {
                session.onComplete();

                return;
            }

            long firstStep = (ticks - 1) % 20 + 1;
            Running running = new Running(
                    Positions.of(player.getLocation()),
                    rules,
                    session,
                    (int) ((ticks - firstStep) / 20));

            active.put(uuid, running);

            Scheduler.runEntityTimer(player, () -> tick(uuid, running, repeat), firstStep, 20L)
                    .ifPresent(task -> running.task = task);
            session.onTick((int) ((ticks + 19) / 20));
        }

        public void cancel(UUID uuid,
                           CancelReason reason) {
            Running running = active.get(uuid);

            if (running != null) {
                cancel(uuid, running, reason);
            }
        }

        // Events

        public void handleMove(PlayerMoveEvent event) {
            if (active.isEmpty()) {
                return;
            }

            Running running = active.get(event.getPlayer().getUniqueId());

            if (running == null || !running.rules.tracksMovement()) {
                return;
            }

            Trigger moved = running.rules.movement(running.anchor, Positions.of(event.getTo()));

            if (moved != null) {
                trigger(event.getPlayer(), moved);
            }
        }

        public void handleDamage(EntityDamageEvent event) {
            if (!event.isCancelled() && event.getEntity() instanceof Player player) {
                trigger(player, Trigger.DAMAGE);
            }
        }

        public void handleInteract(PlayerInteractEvent event) {
            if (isInteraction(event)) {
                trigger(event.getPlayer(), Trigger.INTERACT);
            }
        }

        public void handleInteractEntity(PlayerInteractEntityEvent event) {
            trigger(event.getPlayer(), Trigger.INTERACT);
        }

        public void handleInventoryClick(InventoryClickEvent event) {
            if (event.getWhoClicked() instanceof Player player) {
                trigger(player, Trigger.INVENTORY);
            }
        }

        public void handleChat(AsyncChatEvent event) {
            trigger(event.getPlayer(), Trigger.CHAT);
        }

        public void handleCommand(PlayerCommandPreprocessEvent event) {
            trigger(event.getPlayer(), Trigger.COMMAND);
        }

        public void handleDeath(UUID uuid) {
            cancel(uuid, new CancelReason.Died());
        }

        public void handleQuit(UUID uuid) {
            cancel(uuid, new CancelReason.Disconnected());
        }

        // Internal

        private void trigger(Player player,
                             Trigger trigger) {
            UUID uuid = player.getUniqueId();
            Running running = active.get(uuid);

            if (running == null || !running.rules.has(trigger)) {
                return;
            }

            Runnable action = () -> cancel(uuid, running, new CancelReason.Triggered(trigger));

            if (Bukkit.isOwnedByCurrentRegion(player)) {
                action.run();
            } else {
                Scheduler.runEntity(player, action);
            }
        }

        private void cancel(UUID uuid,
                            Running running,
                            CancelReason reason) {
            if (active.remove(uuid, running)) {
                running.stop();
                running.session.onCancel(reason);
            }
        }

        private void tick(UUID uuid,
                          Running running,
                          boolean repeat) {
            if (active.get(uuid) != running) {
                running.stop();

                return;
            }

            int left = running.secondsLeft--;

            if (left > 0) {
                if (repeat) {
                    running.session.onTick(left);
                }

                return;
            }

            if (active.remove(uuid, running)) {
                running.stop();
                running.session.onComplete();
            }
        }
    }
}