package com.ftxeven.aircore.command.player.utilities;

import com.ftxeven.aircore.util.ItemDelivery;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class CondenseCommand extends LiveActionCommand {

    /** {@code cost} of the ingredient craft into one {@code block}. */
    private record Compaction(Material block, int cost) {}

    private static final Map<Material, Compaction> COMPACTIONS = compactions();

    public CondenseCommand(Context ctx) {
        super(ctx, "condense", new Keys(
                "utilities.condense.self",
                "utilities.condense.other",
                "utilities.condense.by",
                "utilities.condense.all",
                "utilities.condense.errors."
        ));
    }

    @Override
    protected Optional<String> apply(Player player) {
        // works on a copy: the live stacks are mirrors, so nothing may be touched until the result is known to fit
        ItemStack[] contents = cloneAll(player.getInventory().getStorageContents());

        List<ItemStack> crafted = new ArrayList<>();
        for (Map.Entry<Material, Integer> owned : countCondensable(contents).entrySet()) {
            Compaction compaction = COMPACTIONS.get(owned.getKey());
            int blocks = owned.getValue() / compaction.cost();
            if (blocks > 0) {
                take(contents, owned.getKey(), blocks * compaction.cost());
                crafted.add(new ItemStack(compaction.block(), blocks));
            }
        }
        if (crafted.isEmpty()) {
            return Optional.of("nothing");
        }

        ItemStack[] results = crafted.toArray(new ItemStack[0]);
        if (ItemDelivery.shortageSlots(contents, results) > 0) {
            return Optional.of("no-space");
        }

        player.getInventory().setStorageContents(contents);
        ItemDelivery.giveAll(player, results, false);
        return Optional.empty();
    }

    // Inventory handling

    // only plain stacks count, so renamed, enchanted or custom-model items are never consumed
    private static boolean isCondensable(ItemStack item) {
        return item != null && COMPACTIONS.containsKey(item.getType()) && !item.hasItemMeta();
    }

    private static Map<Material, Integer> countCondensable(ItemStack[] contents) {
        Map<Material, Integer> counts = new EnumMap<>(Material.class);
        for (ItemStack item : contents) {
            if (isCondensable(item)) {
                counts.merge(item.getType(), item.getAmount(), Integer::sum);
            }
        }
        return counts;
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

    private static ItemStack[] cloneAll(ItemStack[] items) {
        ItemStack[] copy = new ItemStack[items.length];
        for (int i = 0; i < items.length; i++) {
            copy[i] = items[i] == null ? null : items[i].clone();
        }
        return copy;
    }

    // Recipes

    private static Map<Material, Compaction> compactions() {
        Map<Material, Compaction> map = new EnumMap<>(Material.class);

        register(map, 9, Material.COAL, Material.COAL_BLOCK);
        register(map, 9, Material.IRON_INGOT, Material.IRON_BLOCK);
        register(map, 9, Material.GOLD_INGOT, Material.GOLD_BLOCK);
        register(map, 9, Material.COPPER_INGOT, Material.COPPER_BLOCK);
        register(map, 9, Material.NETHERITE_INGOT, Material.NETHERITE_BLOCK);
        register(map, 9, Material.DIAMOND, Material.DIAMOND_BLOCK);
        register(map, 9, Material.EMERALD, Material.EMERALD_BLOCK);
        register(map, 9, Material.LAPIS_LAZULI, Material.LAPIS_BLOCK);
        register(map, 9, Material.REDSTONE, Material.REDSTONE_BLOCK);
        register(map, 9, Material.RAW_IRON, Material.RAW_IRON_BLOCK);
        register(map, 9, Material.RAW_GOLD, Material.RAW_GOLD_BLOCK);
        register(map, 9, Material.RAW_COPPER, Material.RAW_COPPER_BLOCK);
        register(map, 9, Material.WHEAT, Material.HAY_BLOCK);
        register(map, 9, Material.DRIED_KELP, Material.DRIED_KELP_BLOCK);
        register(map, 9, Material.BONE_MEAL, Material.BONE_BLOCK);
        register(map, 9, Material.SLIME_BALL, Material.SLIME_BLOCK);

        register(map, 9, Material.NETHER_WART, Material.NETHER_WART_BLOCK);
        register(map, 9, Material.BAMBOO, Material.BAMBOO_BLOCK);
        register(map, 9, Material.MELON_SLICE, Material.MELON);

        register(map, 4, Material.SNOWBALL, Material.SNOW_BLOCK);
        register(map, 4, Material.CLAY_BALL, Material.CLAY);
        register(map, 4, Material.GLOWSTONE_DUST, Material.GLOWSTONE);
        register(map, 4, Material.QUARTZ, Material.QUARTZ_BLOCK);
        register(map, 4, Material.BRICK, Material.BRICKS);
        register(map, 4, Material.NETHER_BRICK, Material.NETHER_BRICKS);
        register(map, 4, Material.AMETHYST_SHARD, Material.AMETHYST_BLOCK);
        register(map, 4, Material.HONEYCOMB, Material.HONEYCOMB_BLOCK);
        register(map, 4, Material.MAGMA_CREAM, Material.MAGMA_BLOCK);
        register(map, 4, Material.POINTED_DRIPSTONE, Material.DRIPSTONE_BLOCK);

        return Collections.unmodifiableMap(map);
    }

    private static void register(Map<Material, Compaction> map,
                                 int cost,
                                 Material item,
                                 Material block) {
        map.put(item, new Compaction(block, cost));
    }
}