package com.ftxeven.aircore.service.inventory;

import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

// one viewer's hold on an inventory, closed when they are done with it
public final class InventoryHandle {

    private final InventoryService service;
    private final UUID viewer;
    private final InventorySession.Key key;
    private final boolean canModify;
    private final AtomicBoolean closed = new AtomicBoolean();

    InventoryHandle(InventoryService service,
                    UUID viewer,
                    UUID target,
                    InventoryKind kind,
                    boolean canModify) {
        this.service = service;
        this.viewer = viewer;
        this.key = new InventorySession.Key(target, kind);
        this.canModify = canModify;
    }

    public UUID viewer() {
        return viewer;
    }

    public UUID target() {
        return key.target();
    }

    public InventoryKind kind() {
        return key.kind();
    }

    public boolean canModify() {
        return canModify;
    }

    public CompletableFuture<Boolean> isTargetOnline() {
        return service.isLive(key);
    }

    public CompletableFuture<Integer> size() {
        return service.size(key);
    }

    public CompletableFuture<ItemStack[]> snapshot() {
        return service.snapshot(key);
    }

    public CompletableFuture<ItemStack> get(int slot) {
        return service.get(key, slot);
    }

    public CompletableFuture<Boolean> set(int slot,
                                          @Nullable ItemStack item) {
        return canModify
                ? service.set(key, slot, item, viewer)
                : CompletableFuture.completedFuture(false);
    }

    public void close() {
        if (closed.compareAndSet(false, true)) {
            service.release(this);
        }
    }

    InventorySession.Key key() {
        return key;
    }

    // Types

    public record SlotChange(int slot,
                             @Nullable ItemStack item,
                             @Nullable UUID changedBy) {}

    public record Opened(InventoryHandle handle,
                         ItemStack[] initialContents) {}
}