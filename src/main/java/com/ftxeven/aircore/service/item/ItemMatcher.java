package com.ftxeven.aircore.service.item;

import com.ftxeven.aircore.core.hook.HookRegistry;
import com.ftxeven.aircore.util.ItemStacks;
import com.ftxeven.aircore.core.message.MiniText;
import net.kyori.adventure.text.Component;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

// whether an item looks like what a config describes: worth rules, command requirements
public final class ItemMatcher {

    private final HookRegistry hooks;

    public ItemMatcher(HookRegistry hooks) {
        this.hooks = hooks;
    }

    // any one key is enough
    public boolean matchesAny(ItemStack item,
                              Rules rules) {
        if (ItemStacks.isEmpty(item)) {
            return false;
        }

        Subject subject = new Subject(item, item.getItemMeta(), hooks);

        return rules.values().entrySet().stream()
                .anyMatch(entry -> entry.getKey().test.passes(subject, entry.getValue()));
    }

    // every key that is written has to match
    public boolean matchesAll(ItemStack item,
                              Rules rules) {
        if (ItemStacks.isEmpty(item) || rules.isEmpty()) {
            return false;
        }

        Subject subject = new Subject(item, item.getItemMeta(), hooks);

        return rules.values().entrySet().stream()
                .allMatch(entry -> entry.getKey().test.passes(subject, entry.getValue()));
    }

    // Internals

    private static boolean oneOf(List<String> rules,
                                 String... forms) {
        return rules.stream().anyMatch(rule -> Arrays.stream(forms).anyMatch(rule::equalsIgnoreCase));
    }

    private static boolean contains(Component text,
                                    List<String> rules) {
        String plain = MiniText.plain(text).toLowerCase(Locale.ROOT);

        return rules.stream().anyMatch(rule -> plain.contains(rule.toLowerCase(Locale.ROOT)));
    }

    // Types

    private record Subject(ItemStack item,
                           @Nullable ItemMeta meta,
                           HookRegistry hooks) {}

    @FunctionalInterface
    private interface Test {
        boolean passes(Subject subject,
                       List<String> rules);
    }

    // a new key is a single constant here: its YAML name and what it looks at
    public enum Criterion {
        MATERIALS("materials", (s, rules) -> oneOf(rules, s.item().getType().name())),

        NAMES("names", (s, rules) -> s.meta() != null && s.meta().hasDisplayName()
                && contains(s.meta().displayName(), rules)),

        LORES("lores", (s, rules) -> s.meta() != null && s.meta().hasLore()
                && s.meta().lore().stream().anyMatch(line -> contains(line, rules))),

        ENCHANTMENTS("enchantments", (s, rules) -> s.item().getEnchantments().entrySet().stream()
                .anyMatch(enchantment -> {
                    String key = enchantment.getKey().getKey().getKey();
                    return oneOf(rules, key, key + ":" + enchantment.getValue());
                })),

        NBT_KEYS("nbt-keys", (s, rules) -> s.meta() != null
                && s.meta().getPersistentDataContainer().getKeys().stream()
                .anyMatch(key -> oneOf(rules, key.getKey(), key.toString()))),

        CUSTOM_MODEL_DATA("custom-model-data", (s, rules) -> s.meta() != null && s.meta().hasCustomModelData()
                && oneOf(rules,
                String.valueOf(s.meta().getCustomModelData()),
                s.item().getType().name() + ":" + s.meta().getCustomModelData())),

        ITEM_MODELS("item-models", (s, rules) -> s.meta() != null && s.meta().getItemModel() != null
                && oneOf(rules, s.meta().getItemModel().asString())),

        PLUGIN_ITEMS("plugin-items", (s, rules) -> {
            String id = s.hooks().identify(s.item());
            return id != null && oneOf(rules, id);
        });

        private final String key;
        private final Test test;

        Criterion(String key,
                  Test test) {
            this.key = key;
            this.test = test;
        }
    }

    public record Rules(Map<Criterion, List<String>> values) {

        public Rules {
            values = Map.copyOf(values);
        }

        // 'source' gives what is written under a key: a list, a single value, or nothing
        public static Rules read(Function<String, ?> source) {
            Map<Criterion, List<String>> values = new EnumMap<>(Criterion.class);

            for (Criterion criterion : Criterion.values()) {
                Object raw = source.apply(criterion.key);
                List<?> written = raw instanceof List<?> list ? list : raw != null ? List.of(raw) : List.of();

                if (!written.isEmpty()) {
                    values.put(criterion, written.stream().map(String::valueOf).toList());
                }
            }

            return new Rules(values);
        }

        public static Rules material(String material) {
            return new Rules(Map.of(Criterion.MATERIALS, List.of(material)));
        }

        public List<String> get(Criterion criterion) {
            return values.getOrDefault(criterion, List.of());
        }

        public boolean isEmpty() {
            return values.isEmpty();
        }
    }
}