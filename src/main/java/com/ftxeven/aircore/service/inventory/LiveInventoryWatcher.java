package com.ftxeven.aircore.service.inventory;

import com.ftxeven.aircore.util.ItemStacks;
import com.ftxeven.aircore.util.Scheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.function.BiConsumer;
import java.util.function.Supplier;

// reports what changes in an online player's inventory, by comparing it every tick on their own thread
final class LiveInventoryWatcher {

    private static final long PERIOD_TICKS = 1L;

    private final Player player;
    private final Supplier<Inventory> container;
    private final BiConsumer<Integer, ItemStack> onSlotChanged;

    private ItemStack @Nullable [] lastSeen;
    private volatile @Nullable ScheduledTask task;
    private volatile boolean stopped;

    LiveInventoryWatcher(Player player,
                         Supplier<Inventory> container,
                         BiConsumer<Integer, ItemStack> onSlotChanged) {
        this.player = player;
        this.container = container;
        this.onSlotChanged = onSlotChanged;
    }

    // Lifecycle

    void start() {
        Scheduler.runEntity(player, this::begin);
    }

    void stop() {
        stopped = true;

        ScheduledTask current = task;
        task = null;

        if (current != null) {
            current.cancel();
        }
    }

    // what the plugin wrote itself isn't a change to report. Called on the player's thread
    void acknowledge(int slot,
                     @Nullable ItemStack item) {
        if (lastSeen != null && slot >= 0 && slot < lastSeen.length) {
            lastSeen[slot] = ItemStacks.copy(item);
        }
    }

    // Internals

    private void begin() {
        if (!stopped) {
            lastSeen = ItemStacks.copyAll(container.get().getContents());
            schedule();
        }
    }

    private void schedule() {
        if (stopped) {
            return;
        }

        ScheduledTask scheduled = Scheduler.runEntityTimer(
                player,
                this::poll,
                this::schedule,
                PERIOD_TICKS,
                PERIOD_TICKS
        ).orElse(null);

        task = scheduled;

        // stopped while this was being scheduled
        if (stopped && scheduled != null) {
            scheduled.cancel();
        }
    }

    private void poll() {
        if (lastSeen == null) {
            return;
        }

        Inventory inventory = container.get();
        int size = Math.min(lastSeen.length, inventory.getSize());

        for (int slot = 0; slot < size; slot++) {
            ItemStack current = inventory.getItem(slot);

            if (!ItemStacks.matches(current, lastSeen[slot])) {
                ItemStack copy = ItemStacks.copy(current);
                lastSeen[slot] = copy;
                onSlotChanged.accept(slot, copy);
            }
        }
    }
}