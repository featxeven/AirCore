package com.ftxeven.aircore.service.item;

import com.ftxeven.aircore.module.economy.worth.ItemMatcher;
import com.ftxeven.aircore.module.economy.worth.MatchRules;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

// Takes items a player has, all or nothing: a Plan claims what is wanted from a snapshot of the player's storage
// (hotbar and main inventory), and only taking it changes the inventory
public final class ItemTaker {

    private final ItemMatcher matcher;

    public ItemTaker(ItemMatcher matcher) {
        this.matcher = matcher;
    }

    public static final class Plan {

        private final ItemStack[] stacks;
        private final int[] free;
        private final int[] claimed;

        private Plan(ItemStack[] stacks) {
            this.stacks = stacks;
            this.free = new int[stacks.length];
            this.claimed = new int[stacks.length];

            for (int slot = 0; slot < stacks.length; slot++) {
                free[slot] = stacks[slot] == null || stacks[slot].getType().isAir()
                        ? 0
                        : stacks[slot].getAmount();
            }
        }
    }

    public Plan plan(Player player) {
        return new Plan(player.getInventory().getStorageContents());
    }

    // Claims 'amount' items that match every key of 'rules', out of what earlier claims left. False when there aren't
    // enough, leaving the plan as it was
    public boolean reserve(Plan plan,
                           MatchRules rules,
                           int amount) {
        int[] claim = new int[plan.stacks.length];
        int needed = amount;

        for (int slot = 0; slot < plan.stacks.length && needed > 0; slot++) {
            if (plan.free[slot] > 0 && matcher.matchesAll(plan.stacks[slot], rules)) {
                claim[slot] = Math.min(needed, plan.free[slot]);
                needed -= claim[slot];
            }
        }

        if (needed > 0) {
            return false;
        }

        for (int slot = 0; slot < claim.length; slot++) {
            plan.free[slot] -= claim[slot];
            plan.claimed[slot] += claim[slot];
        }

        return true;
    }

    public void take(Player player,
                     Plan plan) {
        PlayerInventory inventory = player.getInventory();

        for (int slot = 0; slot < plan.claimed.length; slot++) {
            ItemStack stack = inventory.getItem(slot);

            if (plan.claimed[slot] <= 0 || stack == null) {
                continue;
            }

            int left = stack.getAmount() - plan.claimed[slot];

            if (left > 0) {
                ItemStack rest = stack.clone();

                rest.setAmount(left);
                inventory.setItem(slot, rest);
            } else {
                inventory.setItem(slot, null);
            }
        }
    }
}