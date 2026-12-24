package com.ftxeven.aircore.service.inventory;

import com.ftxeven.aircore.core.cache.WriteBehind;
import com.ftxeven.aircore.database.repository.PlayerInventoryRepository;
import com.ftxeven.aircore.model.PlayerInventory;
import com.ftxeven.aircore.util.ItemStacks;
import com.ftxeven.aircore.util.Scheduler;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.logging.Logger;

// other players' inventories and ender chests, online or not. Sessions belong to the global thread,
// an online player's items to their own
public final class InventoryService {

    private static final long EVICTION_DELAY_TICKS = 20L;
    private static final int WRITE_ATTEMPTS = 2;

    private final Logger logger;
    private final PlayerInventoryRepository repository;
    private final WriteBehind writes;
    private final Map<InventorySession.Key, InventorySession> sessions = new ConcurrentHashMap<>();

    public InventoryService(Logger logger,
                            PlayerInventoryRepository repository,
                            WriteBehind writes) {
        this.logger = logger;
        this.repository = repository;
        this.writes = writes;
    }

    // Opening

    // 'onRemoteChange' hears what anyone else changes, until the handle is closed
    public CompletableFuture<InventoryHandle.Opened> open(UUID viewer,
                                                          UUID target,
                                                          InventoryKind kind,
                                                          boolean canModify,
                                                          Consumer<InventoryHandle.SlotChange> onRemoteChange) {
        InventoryHandle handle = new InventoryHandle(this, viewer, target, kind, canModify);

        return onGlobal(() -> {
            InventorySession session = session(handle.key());
            session.add(handle, onRemoteChange);

            return session.loaded().thenCompose(ignored -> contents(session));
        })
                .whenComplete((contents, error) -> {
                    if (error != null) {
                        handle.close();
                    }
                })
                .thenApply(contents -> new InventoryHandle.Opened(handle, contents));
    }

    // Joining, quitting and shutting down

    public void join(Player player) {
        Scheduler.runGlobal(() -> {
            for (InventoryKind kind : InventoryKind.values()) {
                resume(player, new InventorySession.Key(player.getUniqueId(), kind));
            }
        });
    }

    // on the player's thread
    public void quit(Player player) {
        int heldSlot = player.getInventory().getHeldItemSlot();

        for (InventoryKind kind : InventoryKind.values()) {
            InventorySession.Key key = new InventorySession.Key(player.getUniqueId(), kind);
            ItemStack[] items = captureAndPersist(player, key, heldSlot);

            Scheduler.runGlobal(() -> {
                InventorySession session = sessions.get(key);

                if (session != null && session.source() != null) {
                    session.detach(items, heldSlot);
                    session.notifyContents(items);
                }
            });
        }
    }

    // stores what everyone online holds, without scheduling anything
    public void saveAll() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            int heldSlot = player.getInventory().getHeldItemSlot();

            for (InventoryKind kind : InventoryKind.values()) {
                captureAndPersist(player, new InventorySession.Key(player.getUniqueId(), kind), heldSlot);
            }
        }
    }

    public void closeViewer(UUID viewer) {
        Scheduler.runGlobal(() -> sessions.values().forEach(session -> {
            session.removeViewer(viewer);
            evictLater(session);
        }));
    }

    // Reached through InventoryHandle

    CompletableFuture<Boolean> isLive(InventorySession.Key key) {
        return onGlobal(() -> {
            InventorySession session = sessions.get(key);

            return CompletableFuture.completedFuture(
                    session != null && session.source() instanceof InventorySession.Online);
        });
    }

    CompletableFuture<Integer> size(InventorySession.Key key) {
        return onGlobal(() -> read(require(key),
                player -> key.kind().of(player).getSize(),
                InventorySession.Offline::size));
    }

    CompletableFuture<ItemStack> get(InventorySession.Key key,
                                     int slot) {
        return onGlobal(() -> read(require(key),
                player -> ItemStacks.copy(key.kind().of(player).getItem(slot)),
                offline -> offline.get(slot)));
    }

    CompletableFuture<ItemStack[]> snapshot(InventorySession.Key key) {
        return onGlobal(() -> contents(require(key)));
    }

    CompletableFuture<Boolean> set(InventorySession.Key key,
                                   int slot,
                                   @Nullable ItemStack item,
                                   UUID editor) {
        ItemStack sanitized = sanitize(item);

        return onGlobal(() -> write(key, slot, sanitized, editor, WRITE_ATTEMPTS));
    }

    void release(InventoryHandle handle) {
        Scheduler.runGlobal(() -> {
            InventorySession session = sessions.get(handle.key());

            if (session != null) {
                session.remove(handle);
                evictLater(session);
            }
        });
    }

    // Sessions

    private InventorySession session(InventorySession.Key key) {
        InventorySession session = sessions.get(key);

        if (session == null) {
            session = new InventorySession(key);
            sessions.put(key, session);
            load(session);
        }

        return session;
    }

    private InventorySession require(InventorySession.Key key) {
        InventorySession session = sessions.get(key);

        if (session == null || session.source() == null) {
            throw new IllegalStateException("No open session for " + key);
        }

        return session;
    }

    // straight from the player when online, from storage otherwise
    private void load(InventorySession session) {
        InventorySession.Key key = session.key();
        Player online = Bukkit.getPlayer(key.target());

        if (online != null) {
            session.attach(online);
            session.loaded().complete(null);
            return;
        }

        Scheduler.runAsync(() -> {
            try {
                writes.flush(); // a save may still be queued, as when the target only just left

                Optional<PlayerInventory> found = repository.find(key.target());
                ItemStack[] items = stored(found, key.kind());
                int heldSlot = found.map(PlayerInventory::heldSlot).orElse(0);

                Scheduler.runGlobal(() -> {
                    Player joined = Bukkit.getPlayer(key.target());

                    if (joined != null) {
                        session.attach(joined);
                    } else {
                        session.detach(items, heldSlot);
                    }

                    session.loaded().complete(null);
                    evictLater(session); // everyone may have left while it loaded
                });
            } catch (RuntimeException e) {
                Scheduler.runGlobal(() -> {
                    sessions.remove(key, session); // so the next open tries again
                    session.loaded().completeExceptionally(e);
                });
            }
        });
    }

    // the edits are queued on the player before the session goes live, so every later write lands after them
    private void resume(Player player,
                        InventorySession.Key key) {
        InventorySession session = sessions.get(key);

        if (session == null || !(session.source() instanceof InventorySession.Offline offline)) {
            return;
        }

        List<InventorySession.Edit> edits = offline.edits();
        int heldSlot = offline.heldSlot();

        Scheduler.runEntity(player, () -> {
            applyEdits(player, key.kind(), edits, heldSlot);
            ItemStack[] actual = key.kind().capture(player);

            Scheduler.runGlobal(() -> session.notifyContents(actual));
        });

        session.attach(player);
        evictLater(session);
    }

    private void evictLater(InventorySession session) {
        if (!session.disposable()) {
            return;
        }

        Scheduler.runGlobalLater(() -> {
            if (session.disposable() && sessions.remove(session.key(), session)) {
                session.close();
            }
        }, EVICTION_DELAY_TICKS);
    }

    // Reading and writing

    private CompletableFuture<ItemStack[]> contents(InventorySession session) {
        InventoryKind kind = session.key().kind();

        return read(session, kind::capture, InventorySession.Offline::contents);
    }

    // 'online' runs on the player's thread, 'offline' right here
    private <T> CompletableFuture<T> read(InventorySession session,
                                          Function<Player, T> online,
                                          Function<InventorySession.Offline, T> offline) {
        return switch (session.source()) {
            case InventorySession.Offline copy -> CompletableFuture.completedFuture(offline.apply(copy));
            case InventorySession.Online live -> {
                CompletableFuture<T> result = new CompletableFuture<>();
                Runnable gone = () -> result.completeExceptionally(new IllegalStateException("Target went offline"));

                if (Scheduler.runEntity(live.player(), () -> result.complete(online.apply(live.player())), gone)
                        .isEmpty()) {
                    gone.run();
                }

                yield result;
            }
        };
    }

    private CompletableFuture<Boolean> write(InventorySession.Key key,
                                             int slot,
                                             @Nullable ItemStack item,
                                             UUID editor,
                                             int attempts) {
        InventorySession session = sessions.get(key);

        if (session == null) {
            return CompletableFuture.completedFuture(false);
        }

        return switch (session.source()) {
            case null -> CompletableFuture.completedFuture(false);
            case InventorySession.Online live -> writeLive(session, live, slot, item, editor, attempts);
            case InventorySession.Offline offline ->
                    CompletableFuture.completedFuture(writeStored(session, offline, slot, item, editor));
        };
    }

    private boolean writeStored(InventorySession session,
                                InventorySession.Offline offline,
                                int slot,
                                @Nullable ItemStack item,
                                UUID editor) {
        if (!offline.contains(slot)) {
            return false;
        }

        offline.set(slot, item);
        session.notifyChange(slot, item, editor);
        persist(session.key(), offline.contents(), offline.heldSlot());

        return true;
    }

    private CompletableFuture<Boolean> writeLive(InventorySession session,
                                                 InventorySession.Online live,
                                                 int slot,
                                                 @Nullable ItemStack item,
                                                 UUID editor,
                                                 int attempts) {
        CompletableFuture<Boolean> result = new CompletableFuture<>();

        Runnable task = () -> {
            Inventory inventory = session.key().kind().of(live.player());

            if (slot < 0 || slot >= inventory.getSize()) {
                result.complete(false);
                return;
            }

            inventory.setItem(slot, item);
            live.watcher().acknowledge(slot, item);

            Scheduler.runGlobal(() -> {
                session.notifyChange(slot, item, editor);
                result.complete(true);
            });
        };

        // the player left before the write ran. A tick later the session holds their stored inventory
        Runnable retry = () -> {
            if (attempts <= 1) {
                result.complete(false);
                return;
            }

            Scheduler.runGlobalLater(
                    () -> relay(write(session.key(), slot, item, editor, attempts - 1), result),
                    1L);
        };

        if (Scheduler.runEntity(live.player(), task, retry).isEmpty()) {
            retry.run();
        }

        return result;
    }

    // Storage

    // on the player's thread
    private ItemStack[] captureAndPersist(Player player,
                                          InventorySession.Key key,
                                          int heldSlot) {
        ItemStack[] items = key.kind().capture(player);
        persist(key, items, heldSlot);

        return items;
    }

    // 'items' must not change afterwards, as the write happens later
    private void persist(InventorySession.Key key,
                         ItemStack[] items,
                         int heldSlot) {
        writes.submit(key, () -> {
            if (key.kind() == InventoryKind.MAIN) {
                repository.saveContents(key.target(), items, heldSlot);
            } else {
                repository.saveEnderChest(key.target(), items);
            }
        });
    }

    private static ItemStack[] stored(Optional<PlayerInventory> found,
                                      InventoryKind kind) {
        return found
                .map(inventory -> kind == InventoryKind.MAIN ? inventory.contents() : inventory.enderChest())
                .map(items -> Arrays.copyOf(items, kind.size()))
                .orElseGet(() -> new ItemStack[kind.size()]);
    }

    // Internals

    // slots that changed since the edit was made are left alone
    private void applyEdits(Player player,
                            InventoryKind kind,
                            List<InventorySession.Edit> edits,
                            int heldSlot) {
        if (edits.isEmpty()) {
            return;
        }

        Inventory inventory = kind.of(player);

        for (InventorySession.Edit edit : edits) {
            if (edit.slot() >= inventory.getSize()) {
                continue;
            }

            ItemStack current = inventory.getItem(edit.slot());

            if (!ItemStacks.matches(current, edit.expected())) {
                logger.warning("Skipping offline inventory edit on slot " + edit.slot() + " for " + player.getUniqueId()
                        + " (" + kind + "): expected " + describe(edit.expected()) + ", found " + describe(current));
                continue;
            }

            inventory.setItem(edit.slot(), edit.item());
        }

        if (kind == InventoryKind.MAIN && heldSlot >= 0 && heldSlot < 9) {
            player.getInventory().setHeldItemSlot(heldSlot);
        }
    }

    // runs 'action' where sessions live
    private static <T> CompletableFuture<T> onGlobal(Supplier<CompletableFuture<T>> action) {
        return CompletableFuture.supplyAsync(action, Scheduler::runGlobal)
                .thenCompose(future -> future);
    }

    private static <T> void relay(CompletableFuture<T> from,
                                  CompletableFuture<T> to) {
        from.whenComplete((value, error) -> {
            if (error != null) {
                to.completeExceptionally(error);
            } else {
                to.complete(value);
            }
        });
    }

    private static @Nullable ItemStack sanitize(@Nullable ItemStack item) {
        if (ItemStacks.isEmpty(item)) {
            return null;
        }

        ItemStack copy = item.clone();
        copy.setAmount(Math.clamp(copy.getAmount(), 1, copy.getMaxStackSize()));

        return copy;
    }

    private static String describe(@Nullable ItemStack item) {
        return ItemStacks.isEmpty(item)
                ? "empty"
                : item.getType() + " x" + item.getAmount();
    }
}