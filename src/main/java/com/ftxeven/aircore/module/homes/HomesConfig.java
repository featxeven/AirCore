package com.ftxeven.aircore.module.homes;

import com.ftxeven.aircore.config.BaseConfig;
import com.ftxeven.aircore.service.text.TextRules;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;
import java.util.Map;

public final class HomesConfig extends BaseConfig {

    private volatile General general;
    private volatile Naming naming;
    private volatile Behaviour behaviour;
    private volatile Gui gui;

    public HomesConfig(JavaPlugin plugin) {
        super(plugin, "modules/homes.yml");
    }

    @Override
    protected void read(ConfigurationSection yaml) {
        general = readGeneral(orEmpty(yaml.getConfigurationSection("general")));
        naming = readNaming(orEmpty(yaml.getConfigurationSection("naming")));
        behaviour = readBehaviour(orEmpty(yaml.getConfigurationSection("behaviour")));
        gui = new Gui(readLabelMap(orEmpty(yaml.getConfigurationSection("gui")).getConfigurationSection("sort")));
    }

    public General general() {
        return general;
    }

    public Naming naming() {
        return naming;
    }

    public Behaviour behaviour() {
        return behaviour;
    }

    public Gui gui() {
        return gui;
    }

    // Section readers

    private General readGeneral(ConfigurationSection sec) {
        return new General(
                getInt(sec, "max-homes", 3),
                getStringList(sec, "disabled-worlds"));
    }

    private Naming readNaming(ConfigurationSection sec) {
        return new Naming(
                getBoolean(sec, "enabled", true),
                readTextRules(sec, 16, "^[a-zA-Z0-9_]+$"));
    }

    private Behaviour readBehaviour(ConfigurationSection sec) {
        return new Behaviour(
                getBoolean(sec, "overwrite-on-set", true),
                getBoolean(sec, "teleport-to-bed", false));
    }

    // Section types

    public record General(int maxHomes,
                          List<String> disabledWorlds) {}

    public record Naming(boolean enabled,
                         TextRules rules) {}

    public record Behaviour(boolean overwriteOnSet,
                            boolean teleportToBed) {}

    public record Gui(Map<String, String> sort) {}
}