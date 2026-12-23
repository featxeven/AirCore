package com.ftxeven.aircore.config;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.nio.file.FileVisitOption;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.logging.Logger;
import java.util.stream.Stream;

// every .yml under one folder of the data folder, read as a single config
public final class ConfigFolder {

    private final Logger logger;
    private final List<Source> sources;

    private ConfigFolder(Logger logger,
                         List<Source> sources) {
        this.logger = logger;
        this.sources = sources;
    }

    public static ConfigFolder load(JavaPlugin plugin,
                                    String folder) {
        Logger logger = plugin.getLogger();
        Path dir = plugin.getDataFolder().toPath().resolve(folder);

        List<Source> sources = new ArrayList<>();
        List<String> failed = new ArrayList<>();

        for (Path file : ymlFiles(dir)) {
            String relative = folder + "/" + dir.relativize(file).toString().replace(File.separatorChar, '/');
            YamlConfiguration yaml = new YamlConfiguration();

            try {
                yaml.load(file.toFile());
                sources.add(new Source(relative, yaml));
            } catch (IOException | InvalidConfigurationException e) {
                logger.severe("Failed to load " + relative + ": " + e.getMessage());
                failed.add(relative);
            }
        }

        if (!failed.isEmpty()) {
            throw new RuntimeException(
                    "Malformed YAML in " + failed.size() + " file(s): " + String.join(", ", failed)
            );
        }

        return new ConfigFolder(logger, List.copyOf(sources));
    }

    public <T> Map<String, T> merge(String sectionKey,
                                    BiFunction<ConfigurationSection, String, T> reader) {
        Map<String, T> merged = new LinkedHashMap<>();

        for (Source source : sources) {
            if (!source.enabled()) {
                continue;
            }

            ConfigurationSection section = source.section(sectionKey);
            if (section == null) {
                continue;
            }

            for (String key : section.getKeys(false)) {
                if (merged.containsKey(key)) {
                    logger.warning(
                            "Duplicate " + sectionKey + " entry '" + key
                                    + "' in " + source.path()
                                    + ", overriding the previous definition"
                    );
                }

                merged.put(key, reader.apply(section.getConfigurationSection(key), key));
            }
        }

        return merged;
    }

    public <T> Merged<T> mergeTracked(String sectionKey,
                                      BiFunction<ConfigurationSection, String, T> reader) {
        Map<String, T> merged = merge(sectionKey, reader);

        Set<String> disabledByFile = new LinkedHashSet<>();

        for (Source source : sources) {
            if (source.enabled()) {
                continue;
            }

            ConfigurationSection section = source.section(sectionKey);
            if (section != null) {
                disabledByFile.addAll(section.getKeys(false));
            }
        }

        disabledByFile.removeAll(merged.keySet());

        return new Merged<>(merged, Set.copyOf(disabledByFile));
    }

    public boolean firstBoolean(String path,
                                boolean fallback) {
        for (Source source : sources) {
            if (source.enabled() && source.root().isSet(path)) {
                return source.root().getBoolean(path, fallback);
            }
        }

        return fallback;
    }

    private static List<Path> ymlFiles(Path dir) {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }

        try (Stream<Path> walk = Files.walk(dir, FileVisitOption.FOLLOW_LINKS)) {
            return walk
                    .filter(Files::isRegularFile)
                    .filter(path -> path.toString().toLowerCase(Locale.ROOT).endsWith(".yml"))
                    .sorted(Comparator.comparing(Path::toString))
                    .toList();
        } catch (IOException e) {
            throw new RuntimeException("Could not walk " + dir + ": " + e.getMessage(), e);
        }
    }

    public record Merged<T>(Map<String, T> values,
                            Set<String> disabledByFile) {}

    private record Source(String path,
                          ConfigurationSection root) {

        boolean enabled() {
            return root.getBoolean("enabled", true);
        }

        ConfigurationSection section(String key) {
            return root.getConfigurationSection(key);
        }
    }
}