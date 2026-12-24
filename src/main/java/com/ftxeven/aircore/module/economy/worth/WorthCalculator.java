package com.ftxeven.aircore.module.economy.worth;

import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.core.hook.HookRegistry;
import com.ftxeven.aircore.service.item.ItemMatcher;
import com.ftxeven.aircore.util.ItemStacks;
import org.bukkit.Material;
import org.bukkit.block.ShulkerBox;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.BundleMeta;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionType;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.Set;

// what items are worth
public final class WorthCalculator {

    // vanilla nests containers no deeper, this keeps a future item type in check
    private static final int MAX_CONTAINER_DEPTH = 2;

    public enum Sort {
        DEFAULT(null),
        HIGHEST_VALUE(Comparator.comparingDouble(Entry::worth).reversed()),
        LOWEST_VALUE(Comparator.comparingDouble(Entry::worth));

        private final @Nullable Comparator<Entry> order;

        Sort(@Nullable Comparator<Entry> order) {
            this.order = order;
        }

        // stable, so equal worths keep their items.yml order
        private void apply(List<Entry> entries) {
            if (order != null) {
                entries.sort(order);
            }
        }
    }

    // one priced material of the catalog
    public record Entry(String key,
                        double worth,
                        int stackSize,
                        Set<String> categories) {

        public double stackWorth() {
            return worth * stackSize;
        }

        public boolean matches(String query) {
            return readable(key).contains(readable(query));
        }

        private static String readable(String text) {
            return text.trim().replace('_', ' ').toLowerCase(Locale.ROOT);
        }
    }

    private final ConfigManager configs;
    private final ItemMatcher matcher;
    private final HookRegistry hooks;

    public WorthCalculator(ConfigManager configs,
                           ItemMatcher matcher,
                           HookRegistry hooks) {
        this.configs = configs;
        this.matcher = matcher;
        this.hooks = hooks;
    }

    // the whole stack with its contents, empty when any of it has no price
    public OptionalDouble of(ItemStack item) {
        return of(item, 0);
    }

    public List<Entry> catalog(Sort sort) {
        WorthItemsConfig items = configs.worthItems();
        List<Entry> entries = new ArrayList<>(items.materials().size());

        items.materials().forEach((key, worth) -> {
            Material material = Material.matchMaterial(key);
            int stackSize = material != null ? Math.max(1, material.getMaxStackSize()) : 1;

            entries.add(new Entry(key, worth, stackSize, items.categoriesOf(key)));
        });
        sort.apply(entries);

        return entries;
    }

    // Internals

    private OptionalDouble of(ItemStack item,
                              int depth) {
        if (ItemStacks.isEmpty(item)) {
            return OptionalDouble.of(0);
        }

        OptionalDouble base = base(item);

        if (base.isEmpty()) {
            return base;
        }

        double multiplier = 1 + enchantmentBonus(item) + potionBonus(item);
        double total = base.getAsDouble() * multiplier * durability(item) * item.getAmount();

        if (depth < MAX_CONTAINER_DEPTH) {
            for (ItemStack content : contents(item)) {
                OptionalDouble inner = of(content, depth + 1);

                if (inner.isEmpty()) {
                    return inner;
                }

                total += inner.getAsDouble();
            }
        }

        return OptionalDouble.of(total);
    }

    // the first custom rule that matches, else the price of its plugin id or material
    private OptionalDouble base(ItemStack item) {
        WorthItemsConfig items = configs.worthItems();

        for (WorthItemsConfig.Rule rule : items.rules()) {
            if (matcher.matchesAny(item, rule.match())) {
                return OptionalDouble.of(rule.worth());
            }
        }

        String id = hooks.identify(item);
        String key = id != null ? id : item.getType().getKey().getKey();
        Double price = items.materials().get(key.toLowerCase(Locale.ROOT));

        return price != null ? OptionalDouble.of(price) : OptionalDouble.empty();
    }

    private double enchantmentBonus(ItemStack item) {
        Map<Enchantment, Integer> enchantments = item.getItemMeta() instanceof EnchantmentStorageMeta stored
                ? stored.getStoredEnchants()
                : item.getEnchantments();
        WorthModifiersConfig modifiers = configs.worthModifiers();

        return enchantments.entrySet().stream()
                .mapToDouble(entry -> modifiers.enchantment(entry.getKey().getKey().getKey()) * entry.getValue())
                .sum();
    }

    private double potionBonus(ItemStack item) {
        WorthModifiersConfig.Potions potions = configs.worthModifiers().potions();

        if (!potions.enabled() || !(item.getItemMeta() instanceof PotionMeta meta)) {
            return 0;
        }

        List<PotionEffect> effects = new ArrayList<>(meta.getCustomEffects());
        PotionType type = meta.getBasePotionType();
        double bonus = 0;

        if (type != null) {
            String key = type.getKey().getKey();
            effects.addAll(type.getPotionEffects());
            bonus = key.startsWith("strong_") ? potions.upgradedMultiplier()
                    : key.startsWith("long_") ? potions.extendedMultiplier()
                      : 0;
        }

        for (PotionEffect effect : effects) {
            bonus += potions.effects().getOrDefault(effect.getType().getKey().getKey(), 0.0)
                    * (effect.getAmplifier() + 1);
        }

        return bonus;
    }

    private double durability(ItemStack item) {
        int max = item.getType().getMaxDurability();

        if (max <= 0 || !(item.getItemMeta() instanceof Damageable damageable)) {
            return 1;
        }

        double remaining = 1 - (double) damageable.getDamage() / max;
        double floor = configs.worthModifiers().minWorthPercent();

        return floor + (1 - floor) * remaining;
    }

    private static List<ItemStack> contents(ItemStack item) {
        ItemMeta meta = item.getItemMeta();

        if (meta instanceof BlockStateMeta state && state.getBlockState() instanceof ShulkerBox box) {
            return Arrays.asList(box.getInventory().getContents());
        }

        return meta instanceof BundleMeta bundle ? bundle.getItems() : List.of();
    }
}