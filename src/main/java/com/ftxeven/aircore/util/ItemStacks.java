package com.ftxeven.aircore.util;

import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

public final class ItemStacks {

    private ItemStacks() {
    }

    public static boolean isEmpty(@Nullable ItemStack item) {
        return item == null || item.getType().isAir();
    }

    public static @Nullable ItemStack copy(@Nullable ItemStack item) {
        return isEmpty(item) ? null : item.clone();
    }

    public static ItemStack[] copyAll(ItemStack[] items) {
        ItemStack[] copies = new ItemStack[items.length];

        for (int i = 0; i < items.length; i++) {
            copies[i] = copy(items[i]);
        }

        return copies;
    }

    public static int count(ItemStack[] items) {
        int total = 0;

        for (ItemStack item : items) {
            if (!isEmpty(item)) {
                total += item.getAmount();
            }
        }

        return total;
    }

    public static boolean matches(@Nullable ItemStack first,
                                  @Nullable ItemStack second) {
        if (isEmpty(first) || isEmpty(second)) {
            return isEmpty(first) == isEmpty(second);
        }

        return first.isSimilar(second) && first.getAmount() == second.getAmount();
    }
}