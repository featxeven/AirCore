package com.ftxeven.aircore.module.kits;

import com.ftxeven.aircore.config.BaseConfig;
import com.ftxeven.aircore.model.Kit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;

public final class KitsConfig extends BaseConfig {

    private volatile General general;
    private volatile Resets cooldownResets;
    private volatile Resets oneTimeResets;
    private volatile Defaults defaults;

    public KitsConfig(JavaPlugin plugin) {
        super(plugin, "modules/kits.yml");
    }

    @Override
    protected void read(ConfigurationSection yaml) {
        general = readGeneral(orEmpty(yaml.getConfigurationSection("general")));
        cooldownResets = readResets(orEmpty(yaml.getConfigurationSection("cooldowns")));
        oneTimeResets = readResets(orEmpty(yaml.getConfigurationSection("one-time")));
        defaults = readDefaults(orEmpty(yaml.getConfigurationSection("defaults")));
    }

    public General general() {
        return general;
    }

    public Resets cooldownResets() {
        return cooldownResets;
    }

    public Resets oneTimeResets() {
        return oneTimeResets;
    }

    public Defaults defaults() {
        return defaults;
    }

    // the wait between claims: the kit's own, else the default
    public int cooldownSeconds(Kit kit) {
        return kit.cooldownSeconds() != null ? kit.cooldownSeconds() : defaults.cooldown();
    }

    // Section readers

    private General readGeneral(ConfigurationSection sec) {
        return new General(
                getString(sec, "first-join", ""),
                getStringList(sec, "disabled-worlds"));
    }

    private Resets readResets(ConfigurationSection sec) {
        return new Resets(
                getBoolean(sec, "reset-on-logout", false),
                getBoolean(sec, "reset-on-death", false));
    }

    private Defaults readDefaults(ConfigurationSection sec) {
        return new Defaults(
                getInt(sec, "cooldown", 86400),
                getBoolean(sec, "one-time", false),
                getBoolean(sec, "drop-on-full-inventory", false),
                getBoolean(sec, "exact-slots", false),
                getBoolean(sec, "requires-permission", true));
    }

    // Section types

    public record General(String firstJoin,
                          List<String> disabledWorlds) {}

    public record Resets(boolean onLogout,
                         boolean onDeath) {}

    public record Defaults(int cooldown,
                           boolean oneTime,
                           boolean dropOnFullInventory,
                           boolean exactSlots,
                           boolean requiresPermission) {}
}