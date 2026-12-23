package com.ftxeven.aircore.config;

import com.ftxeven.aircore.core.gui.config.GuiSettings;
import com.ftxeven.aircore.core.gui.config.Props;
import com.ftxeven.aircore.core.gui.config.Schemas.ItemFields;
import com.ftxeven.aircore.core.gui.config.SharedConfig;
import com.ftxeven.aircore.core.gui.load.ConfigReader;
import com.ftxeven.aircore.permission.Permissions;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.permissions.Permissible;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public final class FilterConfig extends BaseConfig {

    public static final String ALL_ID = "all";

    // filter.yml stands on its own, without the aliases and templates GUIs share
    private static final SharedConfig NO_SHARED = new SharedConfig(GuiSettings.DEFAULT, Map.of(), Map.of());

    private volatile Map<String, String> homeWorlds;
    private volatile Map<String, HomeIconFilter> homeIconFilters;
    private volatile Map<String, HomeIcon> homeIcons;
    private volatile Map<String, WorthCategory> worthCategories;

    public FilterConfig(JavaPlugin plugin) {
        super(plugin, "data/filter.yml");
    }

    @Override
    protected void read(ConfigurationSection yaml) {
        ConfigReader reader = new ConfigReader(plugin.getLogger(), NO_SHARED);

        ConfigurationSection homesSec = orEmpty(yaml.getConfigurationSection("homes"));
        homeWorlds = readLabelMap(homesSec.getConfigurationSection("worlds"));

        Map<String, HomeIconFilter> filters = new LinkedHashMap<>();
        Map<String, HomeIcon> icons = new LinkedHashMap<>();

        readHomeIcons(reader, homesSec.getConfigurationSection("icons"), filters, icons);

        homeIconFilters = Collections.unmodifiableMap(filters);
        homeIcons = Collections.unmodifiableMap(icons);

        ConfigurationSection worthSec = orEmpty(yaml.getConfigurationSection("worth"));
        worthCategories = readWorthCategories(worthSec.getConfigurationSection("categories"));
    }

    public Map<String, String> homeWorlds() {
        return homeWorlds;
    }

    public Map<String, HomeIconFilter> homeIconFilters() {
        return homeIconFilters;
    }

    public Map<String, HomeIcon> homeIcons() {
        return homeIcons;
    }

    public Optional<HomeIcon> homeIcon(String id) {
        return Optional.ofNullable(homeIcons.get(id));
    }

    public Map<String, WorthCategory> worthCategories() {
        return worthCategories;
    }

    public Optional<WorthCategory> worthCategory(String id) {
        return Optional.ofNullable(worthCategories.get(id));
    }

    public String homeIconLabel(@Nullable String iconId) {
        if (iconId == null) {
            return allIconLabel();
        }

        return homeIcon(iconId)
                .map(HomeIcon::label)
                .orElseGet(this::allIconLabel);
    }

    private String allIconLabel() {
        HomeIconFilter all = homeIconFilters.get(ALL_ID);

        return all != null
                ? all.label()
                : ALL_ID;
    }

    public String bundleLabel(String bundleId) {
        HomeIconFilter filter = homeIconFilters.get(bundleId);

        return filter != null
                ? filter.label()
                : bundleId;
    }

    // Section readers

    private void readHomeIcons(ConfigReader reader,
                               @Nullable ConfigurationSection sec,
                               Map<String, HomeIconFilter> filters,
                               Map<String, HomeIcon> icons) {
        if (sec == null) {
            return;
        }

        for (String key : sec.getKeys(false)) {
            ConfigurationSection entry = orEmpty(sec.getConfigurationSection(key));

            if (key.equals(ALL_ID)) {
                filters.put(key, new HomeIconFilter.All(entry.getString("label", "All")));
                continue;
            }

            ConfigurationSection bundleSec = entry.getConfigurationSection("bundle");
            if (bundleSec != null) {
                List<HomeIcon> members = new ArrayList<>();

                for (String iconKey : bundleSec.getKeys(false)) {
                    if (isReserved(iconKey, "bundle '" + key + "'")
                            || isDuplicate(iconKey, icons, "bundle '" + key + "'")) {
                        continue;
                    }

                    HomeIcon icon = readHomeIcon(
                            reader,
                            orEmpty(bundleSec.getConfigurationSection(iconKey)),
                            iconKey,
                            key
                    );

                    icons.put(iconKey, icon);
                    members.add(icon);
                }

                filters.put(
                        key,
                        new HomeIconFilter.Bundle(key, entry.getString("label", key), List.copyOf(members))
                );
                continue;
            }

            if (isDuplicate(key, icons, null)) {
                continue;
            }

            HomeIcon icon = readHomeIcon(reader, entry, key, null);
            icons.put(key, icon);
            filters.put(key, new HomeIconFilter.Standalone(key, icon.label(), icon));
        }
    }

    private boolean isReserved(String iconKey,
                               String where) {
        if (!iconKey.equals(ALL_ID)) {
            return false;
        }

        plugin.getLogger().warning(
                "Home icon '" + iconKey + "' in data/filter.yml (" + where
                        + ") uses the reserved id '" + ALL_ID + "', which isn't assignable - skipping it"
        );

        return true;
    }

    private boolean isDuplicate(String iconKey,
                                Map<String, HomeIcon> icons,
                                @Nullable String where) {
        if (!icons.containsKey(iconKey)) {
            return false;
        }

        plugin.getLogger().warning(
                "Home icon '" + iconKey + "' in data/filter.yml"
                        + (where != null ? " (" + where + ")" : "")
                        + " was already defined earlier - keeping the first definition"
        );

        return true;
    }

    private HomeIcon readHomeIcon(ConfigReader reader,
                                  ConfigurationSection sec,
                                  String id,
                                  @Nullable String bundleId) {
        return new HomeIcon(
                id,
                sec.getString("label", id),
                bundleId,
                readItem(reader, sec, "home", id),
                readItem(reader, sec, "icon", id)
        );
    }

    // the item fields written under 'key'
    private Props readItem(ConfigReader reader,
                           ConfigurationSection sec,
                           String key,
                           String iconId) {
        ConfigurationSection item = orEmpty(sec.getConfigurationSection(key));
        String label = fileName() + " home icon '" + iconId + "' " + key;

        reader.sections().warnUnknown(item, ItemFields.SCHEMA.keys(), label);

        return reader.props(item, ItemFields.SCHEMA, label);
    }

    private Map<String, WorthCategory> readWorthCategories(@Nullable ConfigurationSection sec) {
        if (sec == null) {
            return Map.of();
        }

        Map<String, WorthCategory> categories = new LinkedHashMap<>();

        for (String key : sec.getKeys(false)) {
            ConfigurationSection entry = orEmpty(sec.getConfigurationSection(key));
            String label = entry.getString("label", key);

            if (key.equals(ALL_ID)) {
                categories.put(key, new WorthCategory.All(label));
                continue;
            }

            categories.put(
                    key,
                    new WorthCategory.Group(
                            key,
                            label,
                            readKeyMatcher(entry, "materials"),
                            readKeyMatcher(entry, "exclude")
                    )
            );
        }

        return Collections.unmodifiableMap(categories);
    }

    // passes a key that any of the listed patterns covers, so none at all when nothing is listed
    private Predicate<String> readKeyMatcher(ConfigurationSection sec,
                                             String path) {
        return readStringOrList(sec, path).stream()
                .filter(raw -> !raw.isBlank())
                .map(FilterConfig::wildcard)
                .reduce(key -> false, Predicate::or);
    }

    // the whole key, ignoring case, with '*' standing for any run of characters
    private static Predicate<String> wildcard(String pattern) {
        String regex = Arrays.stream(pattern.trim().split("\\*", -1))
                .map(Pattern::quote)
                .collect(Collectors.joining(".*"));

        return Pattern.compile(regex, Pattern.CASE_INSENSITIVE).asMatchPredicate();
    }

    // Section types

    public sealed interface HomeIconFilter {

        String id();

        String label();

        Set<String> matchIds();

        record All(String label) implements HomeIconFilter {

            @Override
            public String id() {
                return ALL_ID;
            }

            @Override
            public Set<String> matchIds() {
                return Set.of();
            }
        }

        record Standalone(String id,
                          String label,
                          HomeIcon icon) implements HomeIconFilter {

            @Override
            public Set<String> matchIds() {
                return Set.of(id);
            }
        }

        record Bundle(String id,
                      String label,
                      List<HomeIcon> icons) implements HomeIconFilter {

            @Override
            public Set<String> matchIds() {
                return icons.stream()
                        .map(HomeIcon::id)
                        .collect(Collectors.toUnmodifiableSet());
            }
        }
    }

    // 'home' and 'icon' are Props.EMPTY when not written
    public record HomeIcon(String id,
                           String label,
                           @Nullable String bundleId,
                           Props home,
                           Props icon
    ) {

        public boolean hasBundle() {
            return bundleId != null;
        }

        public boolean isAccessibleTo(Permissible sender) {
            if (Permissions.Access.hasHomeIcon(sender, id)) {
                return true;
            }

            return bundleId != null && Permissions.Access.hasHomeBundle(sender, bundleId);
        }
    }

    public sealed interface WorthCategory {

        String id();

        String label();

        boolean matches(String key);

        record All(String label) implements WorthCategory {

            @Override
            public String id() {
                return ALL_ID;
            }

            @Override
            public boolean matches(String key) {
                return true;
            }
        }

        record Group(String id,
                     String label,
                     Predicate<String> include,
                     Predicate<String> exclude
        ) implements WorthCategory {

            @Override
            public boolean matches(String key) {
                return include.test(key) && !exclude.test(key);
            }
        }
    }
}