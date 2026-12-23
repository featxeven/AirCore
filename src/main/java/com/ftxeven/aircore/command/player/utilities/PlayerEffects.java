package com.ftxeven.aircore.command.player.utilities;

import com.ftxeven.aircore.util.ItemDelivery;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.Nullable;

import java.util.*;

// what each action does, on the player's own thread. Empty when done, otherwise why they were skipped
final class PlayerEffects {

    private record Compaction(Material block,
                              int cost) {}

    private enum Repair {
        DONE(""),
        NOT_DAMAGED("not-damaged"),
        CANNOT_REPAIR("cannot-repair"),
        NO_ITEM("no-item");

        private final String reason;

        Repair(String reason) {
            this.reason = reason;
        }
    }

    private static final Map<Material, Compaction> COMPACTIONS = new EnumMap<>(Material.class);

    static {
        compact(9,
                Material.COAL, Material.COAL_BLOCK,
                Material.IRON_INGOT, Material.IRON_BLOCK,
                Material.GOLD_INGOT, Material.GOLD_BLOCK,
                Material.COPPER_INGOT, Material.COPPER_BLOCK,
                Material.NETHERITE_INGOT, Material.NETHERITE_BLOCK,
                Material.DIAMOND, Material.DIAMOND_BLOCK,
                Material.EMERALD, Material.EMERALD_BLOCK,
                Material.LAPIS_LAZULI, Material.LAPIS_BLOCK,
                Material.REDSTONE, Material.REDSTONE_BLOCK,
                Material.RAW_IRON, Material.RAW_IRON_BLOCK,
                Material.RAW_GOLD, Material.RAW_GOLD_BLOCK,
                Material.RAW_COPPER, Material.RAW_COPPER_BLOCK,
                Material.WHEAT, Material.HAY_BLOCK,
                Material.DRIED_KELP, Material.DRIED_KELP_BLOCK,
                Material.BONE_MEAL, Material.BONE_BLOCK,
                Material.SLIME_BALL, Material.SLIME_BLOCK,
                Material.NETHER_WART, Material.NETHER_WART_BLOCK,
                Material.BAMBOO, Material.BAMBOO_BLOCK,
                Material.MELON_SLICE, Material.MELON);
        compact(4,
                Material.SNOWBALL, Material.SNOW_BLOCK,
                Material.CLAY_BALL, Material.CLAY,
                Material.GLOWSTONE_DUST, Material.GLOWSTONE,
                Material.QUARTZ, Material.QUARTZ_BLOCK,
                Material.BRICK, Material.BRICKS,
                Material.NETHER_BRICK, Material.NETHER_BRICKS,
                Material.AMETHYST_SHARD, Material.AMETHYST_BLOCK,
                Material.HONEYCOMB, Material.HONEYCOMB_BLOCK,
                Material.MAGMA_CREAM, Material.MAGMA_BLOCK,
                Material.POINTED_DRIPSTONE, Material.DRIPSTONE_BLOCK);
    }

    private PlayerEffects() {
    }

    // Vitals

    static Optional<String> heal(Player player) {
        if (player.getHealth() >= player.getMaxHealth() && isFull(player)) {
            return Optional.of("same");
        }

        player.setHealth(player.getMaxHealth());
        fill(player);
        return Optional.empty();
    }

    static Optional<String> feed(Player player) {
        if (isFull(player)) {
            return Optional.of("same");
        }

        fill(player);
        return Optional.empty();
    }

    static Optional<String> kill(Player player) {
        player.setHealth(0.0);
        return Optional.empty();
    }

    private static boolean isFull(Player player) {
        return player.getFoodLevel() >= 20 && player.getSaturation() >= 20f;
    }

    private static void fill(Player player) {
        player.setFoodLevel(20);
        player.setSaturation(20f);
        player.setExhaustion(0f);
    }

    // Repairing

    static Optional<String> repairHeld(Player player) {
        PlayerInventory inventory = player.getInventory();
        ItemStack item = inventory.getItemInMainHand();
        Repair result = repair(item);

        if (result != Repair.DONE) {
            return Optional.of(result.reason);
        }

        inventory.setItemInMainHand(item);
        return Optional.empty();
    }

    static Optional<String> repairAll(Player player) {
        PlayerInventory inventory = player.getInventory();
        ItemStack[] items = inventory.getContents(); // storage, armor and off hand
        boolean repaired = false;

        for (ItemStack item : items) {
            repaired |= repair(item) == Repair.DONE;
        }

        if (!repaired) {
            return Optional.of("none-damaged");
        }

        inventory.setContents(items);
        return Optional.empty();
    }

    private static Repair repair(@Nullable ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return Repair.NO_ITEM;
        }

        ItemMeta meta = item.getItemMeta();

        if (!(meta instanceof Damageable damageable) || item.getType().getMaxDurability() <= 0) {
            return Repair.CANNOT_REPAIR;
        }

        if (damageable.getDamage() <= 0) {
            return Repair.NOT_DAMAGED;
        }

        damageable.setDamage(0);
        item.setItemMeta(meta);
        return Repair.DONE;
    }

    // Clearing

    static boolean hasItems(Player player) {
        return Arrays.stream(player.getInventory().getContents())
                .anyMatch(item -> item != null && !item.getType().isAir());
    }

    static Optional<String> clear(Player player) {
        if (!hasItems(player)) {
            return Optional.of("already-empty");
        }

        player.getInventory().clear();
        return Optional.empty();
    }

    // Condensing

    static Optional<String> condense(Player player) {
        PlayerInventory inventory = player.getInventory();
        // works on a copy: nothing may be touched until the result is known to fit
        ItemStack[] contents = Arrays.stream(inventory.getStorageContents())
                .map(item -> item == null ? null : item.clone())
                .toArray(ItemStack[]::new);
        Map<Material, Integer> owned = new EnumMap<>(Material.class);

        for (ItemStack item : contents) {
            if (isCondensable(item)) {
                owned.merge(item.getType(), item.getAmount(), Integer::sum);
            }
        }

        List<ItemStack> crafted = new ArrayList<>();
        owned.forEach((material, amount) -> {
            Compaction compaction = COMPACTIONS.get(material);
            int blocks = amount / compaction.cost();

            if (blocks > 0) {
                take(contents, material, blocks * compaction.cost());
                crafted.add(new ItemStack(compaction.block(), blocks));
            }
        });

        if (crafted.isEmpty()) {
            return Optional.of("nothing");
        }

        ItemStack[] results = crafted.toArray(ItemStack[]::new);

        if (ItemDelivery.shortageSlots(contents, results) > 0) {
            return Optional.of("no-space");
        }

        inventory.setStorageContents(contents);
        ItemDelivery.giveAll(player, results, false);
        return Optional.empty();
    }

    // only plain stacks count, so renamed, enchanted or custom-model items are never consumed
    private static boolean isCondensable(@Nullable ItemStack item) {
        return item != null && COMPACTIONS.containsKey(item.getType()) && !item.hasItemMeta();
    }

    private static void take(ItemStack[] contents,
                             Material material,
                             int amount) {
        int remaining = amount;

        for (int slot = 0; slot < contents.length && remaining > 0; slot++) {
            ItemStack item = contents[slot];

            if (!isCondensable(item) || item.getType() != material) {
                continue;
            }

            int taken = Math.min(remaining, item.getAmount());
            remaining -= taken;

            if (taken == item.getAmount()) {
                contents[slot] = null;
            } else {
                item.setAmount(item.getAmount() - taken);
            }
        }
    }

    private static void compact(int cost,
                                Material... pairs) {
        for (int i = 0; i < pairs.length; i += 2) {
            COMPACTIONS.put(pairs[i], new Compaction(pairs[i + 1], cost));
        }
    }
}