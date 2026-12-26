package com.ftxeven.aircore.config;

import com.ftxeven.aircore.core.config.SectionValues;
import com.ftxeven.aircore.service.text.TextRules;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

// one YAML file. 'get' helpers report a missing key, 'optional' ones take the fallback quietly
public abstract class BaseConfig {

    protected final JavaPlugin plugin;
    private final String fileName;

    protected BaseConfig(JavaPlugin plugin,
                         String fileName) {
        this.plugin = plugin;
        this.fileName = fileName;
    }

    public final void load() {
        File file = new File(plugin.getDataFolder(), fileName);

        if (!file.exists()) {
            plugin.saveResource(fileName, false);
        }

        YamlConfiguration yaml = new YamlConfiguration();

        try {
            yaml.load(file);
        } catch (IOException e) {
            throw new RuntimeException("I/O error: " + e.getMessage(), e);
        } catch (InvalidConfigurationException e) {
            throw new RuntimeException("Malformed YAML: " + e.getMessage(), e);
        }

        read(yaml);
    }

    public final String fileName() {
        return fileName;
    }

    protected abstract void read(ConfigurationSection yaml);

    // Sections and maps

    protected static ConfigurationSection orEmpty(ConfigurationSection section) {
        return SectionValues.orEmpty(section);
    }

    protected static Map<String, String> readLabelMap(ConfigurationSection section) {
        return mapKeys(section, key -> section.getString(key, key));
    }

    protected Map<String, String> readStringMap(ConfigurationSection section) {
        return mapKeys(section, key -> section.getString(key, ""));
    }

    protected Map<String, List<String>> readStringListMap(ConfigurationSection section) {
        return mapKeys(section, key -> readStringOrList(section, key));
    }

    private static <T> Map<String, T> mapKeys(@Nullable ConfigurationSection section,
                                              Function<String, T> value) {
        if (section == null) {
            return Map.of();
        }

        Map<String, T> map = new LinkedHashMap<>();
        section.getKeys(false).forEach(key -> map.put(key, value.apply(key)));

        return Collections.unmodifiableMap(map);
    }

    // Values

    protected String getString(ConfigurationSection section,
                               String path,
                               String fallback) {
        warnIfMissing(section, path, fallback);
        return section.getString(path, fallback);
    }

    protected int getInt(ConfigurationSection section,
                         String path,
                         int fallback) {
        return warnIfMissing(section, path, fallback) ? fallback : optionalInt(section, path, fallback);
    }

    protected int optionalInt(ConfigurationSection section,
                              String path,
                              int fallback) {
        return typed(section, path, Number.class, fallback).intValue();
    }

    protected double getDouble(ConfigurationSection section,
                               String path,
                               double fallback) {
        return warnIfMissing(section, path, fallback)
                ? fallback
                : typed(section, path, Number.class, fallback).doubleValue();
    }

    protected boolean getBoolean(ConfigurationSection section,
                                 String path,
                                 boolean fallback) {
        return warnIfMissing(section, path, fallback) ? fallback : optionalBoolean(section, path, fallback);
    }

    protected boolean optionalBoolean(ConfigurationSection section,
                                      String path,
                                      boolean fallback) {
        return typed(section, path, Boolean.class, fallback);
    }

    protected List<String> readStringOrList(ConfigurationSection section,
                                            String path) {
        return section != null ? SectionValues.stringOrList(section, path) : List.of();
    }

    protected List<String> getStringList(ConfigurationSection section,
                                         String path) {
        return getStringList(section, path, List.of());
    }

    protected List<String> getStringList(ConfigurationSection section,
                                         String path,
                                         List<String> fallback) {
        return warnIfMissing(section, path, fallback) ? fallback : stringList(section, path, fallback);
    }

    protected List<String> optionalStringList(ConfigurationSection section,
                                              String path) {
        return stringList(section, path, List.of());
    }

    protected <T extends Enum<T>> T enumOr(ConfigurationSection section,
                                           String path,
                                           Class<T> type,
                                           T fallback) {
        return warnIfMissing(section, path, fallback) ? fallback : optionalEnum(section, path, type, fallback);
    }

    protected <T extends Enum<T>> T optionalEnum(ConfigurationSection section,
                                                 String path,
                                                 Class<T> type,
                                                 T fallback) {
        String raw = section.getString(path, "");

        return raw.isBlank()
                ? fallback
                : parseEnum(type, path, raw, "using " + fallback).orElse(fallback);
    }

    protected <T extends Enum<T>> Set<T> enumSet(ConfigurationSection section,
                                                 String path,
                                                 Class<T> type) {
        Set<T> values = EnumSet.noneOf(type);

        getStringList(section, path)
                .forEach(raw -> parseEnum(type, path, raw, "skipping").ifPresent(values::add));

        return values;
    }

    protected Pattern regexOr(ConfigurationSection section,
                              String path,
                              String fallback) {
        String raw = getString(section, path, fallback);

        try {
            return Pattern.compile(raw);
        } catch (PatternSyntaxException e) {
            invalid(path, raw, "using " + fallback);
            return Pattern.compile(fallback);
        }
    }

    protected List<Pattern> readPatternList(ConfigurationSection section,
                                            String path) {
        return getStringList(section, path).stream()
                .map(BaseConfig::regexOrLiteral)
                .toList();
    }

    protected TextRules readTextRules(ConfigurationSection section,
                                      int defaultMaxLength,
                                      String defaultRegex) {
        return new TextRules(
                getInt(section, "max-length", defaultMaxLength),
                regexOr(section, "validation-regex", defaultRegex),
                readPatternList(section, "blacklist"),
                getBoolean(section, "extend-profanity-words", false));
    }

    // Internals

    private <R> R typed(ConfigurationSection section,
                        String path,
                        Class<R> type,
                        R fallback) {
        Object raw = section.get(path);

        if (type.isInstance(raw)) {
            return type.cast(raw);
        }

        if (raw != null) {
            invalid(path, raw, "using " + fallback);
        }

        return fallback;
    }

    private List<String> stringList(ConfigurationSection section,
                                    String path,
                                    List<String> fallback) {
        if (section.isList(path)) {
            return section.getStringList(path);
        }

        if (section.isSet(path)) {
            invalid(path, section.get(path), "using " + fallback);
        }

        return fallback;
    }

    private <T extends Enum<T>> Optional<T> parseEnum(Class<T> type,
                                                      String path,
                                                      String raw,
                                                      String outcome) {
        try {
            return Optional.of(Enum.valueOf(type, raw.trim().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            invalid(path, raw, outcome);
            return Optional.empty();
        }
    }

    private static Pattern regexOrLiteral(String raw) {
        try {
            return Pattern.compile(raw, Pattern.CASE_INSENSITIVE);
        } catch (PatternSyntaxException e) {
            return Pattern.compile(Pattern.quote(raw), Pattern.CASE_INSENSITIVE);
        }
    }

    private boolean warnIfMissing(ConfigurationSection section,
                                  String path,
                                  Object fallback) {
        if (section.isSet(path)) {
            return false;
        }

        plugin.getLogger().warning("Missing '" + path + "' in " + fileName + ", using default: " + fallback);
        return true;
    }

    private void invalid(String path,
                         Object raw,
                         String outcome) {
        plugin.getLogger().warning("Invalid value '" + raw + "' at '" + path + "' in " + fileName + ", " + outcome);
    }
}