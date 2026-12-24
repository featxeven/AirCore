package com.ftxeven.aircore.service.inventory;

import com.ftxeven.aircore.model.PlayerInventory;
import com.ftxeven.aircore.util.ItemStacks;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.Arrays;

public enum InventoryKind {
    MAIN(PlayerInventory.MAIN_SIZE),
    ENDER(PlayerInventory.ENDERCHEST_SIZE);

    private final int size;

    InventoryKind(int size) {
        this.size = size;
    }

    public int size() {
        return size;
    }

    Inventory of(Player player) {
        return this == MAIN ? player.getInventory() : player.getEnderChest();
    }

    // a detached copy of what 'player' holds, on their thread
    ItemStack[] capture(Player player) {
        return ItemStacks.copyAll(Arrays.copyOf(of(player).getContents(), size));
    }
}