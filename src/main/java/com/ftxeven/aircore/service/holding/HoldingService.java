package com.ftxeven.aircore.service.holding;

import com.ftxeven.aircore.util.ItemDelivery;
import com.ftxeven.aircore.util.ItemStacks;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.inventory.ItemStack;

import java.util.Arrays;
import java.util.List;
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
        for (ItemStack item : take(player.getUniqueId(), kind)) {
            if (!ItemStacks.isEmpty(item)) {
                ItemDelivery.give(player, item, item.getAmount(), true);
            }
        }
    }

    // Lifecycle

    public void quit(Player player) {
        for (HoldingKind kind : HoldingKind.values()) {
            giveBack(player, kind);
        }
    }

    // what is held is still the player's, so a death treats it like the rest of their inventory
    public void death(PlayerDeathEvent event) {
        Player player = event.getEntity();

        for (HoldingKind kind : HoldingKind.values()) {
            if (event.getKeepInventory()) {
                giveBack(player, kind);
            } else {
                drop(player.getUniqueId(), kind, event.getDrops());
            }
        }
    }

    // Internals

    private void drop(UUID player,
                      HoldingKind kind,
                      List<ItemStack> drops) {
        for (ItemStack item : take(player, kind)) {
            // Curse of Vanishing destroys an item on death instead of dropping it
            if (!ItemStacks.isEmpty(item) && !item.containsEnchantment(Enchantment.VANISHING_CURSE)) {
                drops.add(item);
            }
        }
    }

    // removes what is held and hands it to the caller
    private ItemStack[] take(UUID player,
                             HoldingKind kind) {
        ItemStack[] items = held.remove(new Key(player, kind));
        return items != null ? items : NOTHING;
    }

    private ItemStack[] contents(UUID player,
                                 HoldingKind kind) {
        return held.getOrDefault(new Key(player, kind), NOTHING);
    }

    // Types

    private record Key(UUID player,
                       HoldingKind kind) {}
}