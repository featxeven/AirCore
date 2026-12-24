package com.ftxeven.aircore.service.holding;

import com.ftxeven.aircore.util.ItemDelivery;
import com.ftxeven.aircore.util.ItemStacks;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

// items players have put aside to sell or dispose of. They stay the player's until something takes them
public final class HoldingService {

    private static final ItemStack[] NOTHING = new ItemStack[0];

    private final Map<Key, ItemStack[]> held = new ConcurrentHashMap<>();

    public ItemStack[] snapshot(UUID player,
                                HoldingKind kind,
                                int size) {
        return ItemStacks.copyAll(Arrays.copyOf(contents(player, kind), size));
    }

    public int count(UUID player,
                     HoldingKind kind) {
        return ItemStacks.count(contents(player, kind));
    }

    public void store(UUID player,
                      HoldingKind kind,
                      ItemStack[] items) {
        if (ItemStacks.count(items) == 0) {
            clear(player, kind);
            return;
        }

        held.put(new Key(player, kind), ItemStacks.copyAll(items));
    }

    public void clear(UUID player,
                      HoldingKind kind) {
        held.remove(new Key(player, kind));
    }

    public void giveBack(Player player,
                         HoldingKind kind) {
        ItemStack[] items = held.remove(new Key(player.getUniqueId(), kind));

        if (items == null) {
            return;
        }

        for (ItemStack item : items) {
            if (!ItemStacks.isEmpty(item)) {
                ItemDelivery.give(player, item, item.getAmount(), true);
            }
        }
    }

    public void quit(Player player) {
        for (HoldingKind kind : HoldingKind.values()) {
            giveBack(player, kind);
        }
    }

    // Internals

    private ItemStack[] contents(UUID player,
                                 HoldingKind kind) {
        return held.getOrDefault(new Key(player, kind), NOTHING);
    }

    // Types

    private record Key(UUID player,
                       HoldingKind kind) {}
}