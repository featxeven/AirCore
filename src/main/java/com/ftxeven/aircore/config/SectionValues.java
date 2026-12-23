package com.ftxeven.aircore.config;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.util.List;
import java.util.Locale;

// silent readers: a missing or invalid value gives the fallback
public final class SectionValues {

    private SectionValues() {}

    public static ConfigurationSection orEmpty(ConfigurationSection section) {
        return section != null ? section : new YamlConfiguration();
    }

    public static String string(ConfigurationSection section, String path, String fallback) {
        return section.getString(path, fallback);
    }

    public static int integer(ConfigurationSection section, String path, int fallback) {
        return section.isInt(path) || section.isLong(path)
                ? section.getInt(path)
                : fallback;
    }

    public static double decimal(ConfigurationSection section, String path, double fallback) {
        return section.isDouble(path) || section.isInt(path)
                ? section.getDouble(path)
                : fallback;
    }

    public static boolean bool(ConfigurationSection section, String path, boolean fallback) {
        return section.isBoolean(path) ? section.getBoolean(path) : fallback;
    }

    public static List<String> stringList(ConfigurationSection section, String path) {
        return section.isList(path)
                ? List.copyOf(section.getStringList(path))
                : List.of();
    }

    public static List<String> stringOrList(ConfigurationSection section, String path) {
        if (section.isList(path)) {
            return List.copyOf(section.getStringList(path));
        }

        if (section.isString(path)) {
            return List.of(section.getString(path, ""));
        }

        return List.of();
    }

    public static <T extends Enum<T>> T enumOr(ConfigurationSection section,
                                               String path,
                                               Class<T> type,
                                               T fallback) {
        String raw = section.getString(path, "");
        if (raw.isBlank()) {
            return fallback;
        }

        try {
            return Enum.valueOf(type, raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }
}