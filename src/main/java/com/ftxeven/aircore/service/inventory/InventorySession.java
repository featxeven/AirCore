package com.ftxeven.aircore.service.inventory;

import com.ftxeven.aircore.util.ItemStacks;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

// one inventory, shared by every handle open on it. Changed on the global thread only
final class InventorySession {

    private final Key key;
    private final CompletableFuture<Void> loaded = new CompletableFuture<>();
    // concurrent: the watcher reports from the target's thread
    private final Map<InventoryHandle, Consumer<InventoryHandle.SlotChange>> handles = new ConcurrentHashMap<>();
    private volatile @Nullable Source source; // null until loaded

    InventorySession(Key key) {
        this.key = key;
    }

    Key key() {
        return key;
    }

    CompletableFuture<Void> loaded() {
        return loaded;
    }

    @Nullable Source source() {
        return source;
    }

    // Source

    void attach(Player player) {
        LiveInventoryWatcher watcher = new LiveInventoryWatcher(
                player,
                () -> key.kind().of(player),
                (slot, item) -> notifyChange(slot, item, null));

        close();
        source = new Online(player, watcher);
        watcher.start();
    }

    void detach(ItemStack[] items,
                int heldSlot) {
        close();
        source = new Offline(items, heldSlot);
    }

    // stops watching the target
    void close() {
        if (source instanceof Online online) {
            online.watcher().stop();
        }
    }

    // Handles

    void add(InventoryHandle handle,
             Consumer<InventoryHandle.SlotChange> listener) {
        handles.put(handle, listener);
    }

    void remove(InventoryHandle handle) {
        handles.remove(handle);
    }

    void removeViewer(UUID viewer) {
        handles.keySet().removeIf(handle -> handle.viewer().equals(viewer));
    }

    // unused, with nothing left to hand over to the target
    boolean disposable() {
        return loaded.isDone()
                && handles.isEmpty()
                && !(source instanceof Offline offline && offline.edited());
    }

    // tells everyone but whoever made the change
    void notifyChange(int slot,
                      @Nullable ItemStack item,
                      @Nullable UUID changedBy) {
        InventoryHandle.SlotChange change = new InventoryHandle.SlotChange(slot, item, changedBy);

        handles.forEach((handle, listener) -> {
            if (!handle.viewer().equals(changedBy)) {
                listener.accept(change);
            }
        });
    }

    void notifyContents(ItemStack[] items) {
        for (int slot = 0; slot < items.length; slot++) {
            notifyChange(slot, items[slot], null);
        }
    }

    // Types

    record Key(UUID target,
               InventoryKind kind) {}

    // where the items are right now
    sealed interface Source {}

    record Online(Player player,
                  LiveInventoryWatcher watcher) implements Source {}

    // the stored copy of an offline player, and what was changed in it
    static final class Offline implements Source {

        private final ItemStack[] items;
        private final ItemStack[] baseline; // what the player still has
        private final int heldSlot;
        private final Set<Integer> edited = new HashSet<>();

        private Offline(ItemStack[] items,
                        int heldSlot) {
            this.items = ItemStacks.copyAll(items);
            this.baseline = ItemStacks.copyAll(items);
            this.heldSlot = heldSlot;
        }

        boolean contains(int slot) {
            return slot >= 0 && slot < items.length;
        }

        boolean edited() {
            return !edited.isEmpty();
        }

        int size() {
            return items.length;
        }

        int heldSlot() {
            return heldSlot;
        }

        @Nullable ItemStack get(int slot) {
            return contains(slot) ? ItemStacks.copy(items[slot]) : null;
        }

        ItemStack[] contents() {
            return ItemStacks.copyAll(items);
        }

        void set(int slot,
                 @Nullable ItemStack item) {
            items[slot] = ItemStacks.copy(item);
            edited.add(slot);
        }

        List<Edit> edits() {
            return edited.stream()
                    .map(slot -> new Edit(slot, ItemStacks.copy(baseline[slot]), ItemStacks.copy(items[slot])))
                    .toList();
        }
    }

    // one slot changed while offline: what it held before, and what it should hold now
    record Edit(int slot,
                @Nullable ItemStack expected,
                @Nullable ItemStack item) {}
}