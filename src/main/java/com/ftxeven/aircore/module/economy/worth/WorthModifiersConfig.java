package com.ftxeven.aircore.module.economy.worth;

import com.ftxeven.aircore.config.BaseConfig;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

public final class WorthModifiersConfig extends BaseConfig {

    public record Potions(boolean enabled,
                          double upgradedMultiplier,
                          double extendedMultiplier,
                          Map<String, Double> effects) {}

    private volatile Map<String, Double> enchantments = Map.of();
    private volatile double minWorthPercent;
    private volatile Potions potions;

    public WorthModifiersConfig(JavaPlugin plugin) {
        super(plugin, "data/worth/modifiers.yml");
    }

    @Override
    protected void read(ConfigurationSection yaml) {
        ConfigurationSection durability = orEmpty(yaml.getConfigurationSection("durability"));

        enchantments = readBonuses(orEmpty(yaml.getConfigurationSection("enchantments")));
        minWorthPercent = Math.clamp(getDouble(durability, "min-worth-percent", 0.10), 0.0, 1.0);
        potions = readPotions(orEmpty(yaml.getConfigurationSection("potions")));
    }

    public double enchantment(String key) {
        return enchantments.getOrDefault(key.toLowerCase(Locale.ROOT), 0.0);
    }

    public double minWorthPercent() {
        return minWorthPercent;
    }

    public Potions potions() {
        return potions;
    }

    // Section readers

    private Potions readPotions(ConfigurationSection sec) {
        return new Potions(
                getBoolean(sec, "enabled", true),
                getDouble(sec, "upgraded-multiplier", 0.5),
                getDouble(sec, "extended-multiplier", 0.25),
                readBonuses(orEmpty(sec.getConfigurationSection("effects"))));
    }

    private Map<String, Double> readBonuses(ConfigurationSection sec) {
        Map<String, Double> read = new HashMap<>();

        for (String key : sec.getKeys(false)) {
            if (sec.get(key) instanceof Number bonus) {
                read.put(key.toLowerCase(Locale.ROOT), bonus.doubleValue());
            } else {
                plugin.getLogger().warning("Modifier of '" + key + "' in " + fileName()
                        + " must be a number, skipping");
            }
        }

        return Map.copyOf(read);
    }
}