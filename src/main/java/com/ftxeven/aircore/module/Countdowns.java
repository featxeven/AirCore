package com.ftxeven.aircore.module;

import com.ftxeven.aircore.model.Position;
import com.ftxeven.aircore.util.Scheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerMoveEvent;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

// one countdown per player, broken by the activity its rules watch
public final class Countdowns implements PluginModule, Listener {

    public enum Reason {
        INTERRUPTED, REPLACED, DIED, QUIT
    }

    public interface Task {

        default void tick(int secondsLeft) {}

        default void cancelled(Reason reason) {}

        void complete();
    }

    private final Map<UUID, Running> active = new ConcurrentHashMap<>();

    public boolean isActive(UUID uuid) {
        return active.containsKey(uuid);
    }

    // on the player's thread. 'repeat' ticks every second instead of only at the start
    public void start(Player player,
                      int seconds,
                      boolean repeat,
                      ActivityRules rules,
                      Task task) {
        UUID uuid = player.getUniqueId();
        cancel(uuid, Reason.REPLACED);

        if (seconds <= 0) {
            task.complete();
            return;
        }

        Running running = new Running(Position.of(player.getLocation()), rules, task, seconds);
        active.put(uuid, running);

        Scheduler.runEntityTimer(player, () -> step(uuid, running, repeat), 20L, 20L)
                .ifPresent(timer -> running.timer = timer);
        task.tick(seconds);
    }

    public void cancel(UUID uuid,
                       Reason reason) {
        Running running = active.get(uuid);

        if (running != null) {
            cancel(uuid, running, reason);
        }
    }

    // What breaks a countdown

    @Override
    public void activity(Player player,
                         ActivityRules.Trigger trigger) {
        Running running = active.get(player.getUniqueId());

        if (running != null && running.rules.has(trigger)) {
            cancel(player.getUniqueId(), running, Reason.INTERRUPTED);
        }
    }

    @Override
    public void moved(PlayerMoveEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        Running running = active.get(uuid);

        if (running != null && running.rules.movement(running.anchor, Position.of(event.getTo())) != null) {
            cancel(uuid, running, Reason.INTERRUPTED);
        }
    }

    @Override
    public void quit(Player player) {
        cancel(player.getUniqueId(), Reason.QUIT);
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        cancel(event.getEntity().getUniqueId(), Reason.DIED);
    }

    // Internals

    private void cancel(UUID uuid,
                        Running running,
                        Reason reason) {
        if (active.remove(uuid, running)) {
            running.stop();
            running.task.cancelled(reason);
        }
    }

    private void step(UUID uuid,
                      Running running,
                      boolean repeat) {
        if (active.get(uuid) != running) {
            running.stop();
            return;
        }

        if (--running.left > 0) {
            if (repeat) {
                running.task.tick(running.left);
            }

            return;
        }

        if (active.remove(uuid, running)) {
            running.stop();
            running.task.complete();
        }
    }

    // Types

    private static final class Running {

        private final Position anchor;
        private final ActivityRules rules;
        private final Task task;
        private int left;
        private volatile ScheduledTask timer;

        private Running(Position anchor,
                        ActivityRules rules,
                        Task task,
                        int left) {
            this.anchor = anchor;
            this.rules = rules;
            this.task = task;
            this.left = left;
        }

        private void stop() {
            ScheduledTask current = timer;

            if (current != null) {
                current.cancel();
            }
        }
    }
}