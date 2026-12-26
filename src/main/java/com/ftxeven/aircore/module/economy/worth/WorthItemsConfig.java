package com.ftxeven.aircore.module.economy.worth;

import com.ftxeven.aircore.config.BaseConfig;
import com.ftxeven.aircore.core.config.SectionValues;
import com.ftxeven.aircore.service.item.ItemMatcher;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class WorthItemsConfig extends BaseConfig {

    // a price for items matching 'match', ahead of the material's own
    public record Rule(ItemMatcher.Rules match,
                       double worth,
                       Set<String> categories) {}

    private volatile Map<String, Double> materials = Map.of();
    private volatile List<Rule> rules = List.of();
    private volatile Map<String, Set<String>> categories = Map.of();

    public WorthItemsConfig(JavaPlugin plugin) {
        super(plugin, "data/worth/items.yml");
    }

    @Override
    protected void read(ConfigurationSection yaml) {
        materials = readMaterials(orEmpty(yaml.getConfigurationSection("materials")));
        rules = readRules(yaml.getMapList("custom"));
        categories = indexCategories(rules);
    }

    // in file order
    public Map<String, Double> materials() {
        return materials;
    }

    public List<Rule> rules() {
        return rules;
    }

    public Set<String> categoriesOf(String key) {
        return categories.getOrDefault(key.toLowerCase(Locale.ROOT), Set.of());
    }

    // Section readers

    private Map<String, Double> readMaterials(ConfigurationSection sec) {
        Map<String, Double> read = new LinkedHashMap<>();

        for (String key : sec.getKeys(false)) {
            if (sec.get(key) instanceof Number worth && worth.doubleValue() >= 0) {
                read.put(key.toLowerCase(Locale.ROOT), worth.doubleValue());
            } else {
                plugin.getLogger().warning("Worth of '" + key + "' in " + fileName()
                        + " must be a number of 0 or more, skipping");
            }
        }

        return Collections.unmodifiableMap(read);
    }

    private List<Rule> readRules(List<Map<?, ?>> raw) {
        List<Rule> read = new ArrayList<>();

        for (int i = 0; i < raw.size(); i++) {
            ConfigurationSection entry = SectionValues.toSection(raw.get(i));
            ItemMatcher.Rules match = ItemMatcher.Rules.read(entry::get);

            if (match.isEmpty() || !(entry.get("worth") instanceof Number worth) || worth.doubleValue() < 0) {
                plugin.getLogger().warning("Custom rule #" + (i + 1) + " in " + fileName()
                        + " needs a 'worth' of 0 or more and something to match, skipping");
                continue;
            }

            read.add(new Rule(match, worth.doubleValue(), Set.copyOf(optionalStringList(entry, "categories"))));
        }

        return List.copyOf(read);
    }

    private static Map<String, Set<String>> indexCategories(List<Rule> rules) {
        Map<String, Set<String>> index = new HashMap<>();

        for (Rule rule : rules) {
            if (rule.categories().isEmpty()) {
                continue;
            }

            for (String material : rule.match().get(ItemMatcher.Criterion.MATERIALS)) {
                index.computeIfAbsent(material.toLowerCase(Locale.ROOT), key -> new HashSet<>())
                        .addAll(rule.categories());
            }
        }

        return Map.copyOf(index);
    }
}