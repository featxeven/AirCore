package com.ftxeven.aircore.gui.render;

import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.config.FilterConfig;
import com.ftxeven.aircore.core.gui.GuiSession;
import com.ftxeven.aircore.database.query.HomeSort;
import com.ftxeven.aircore.gui.SessionKeys;
import com.ftxeven.aircore.gui.config.LayoutConfig;
import com.ftxeven.aircore.module.economy.worth.WorthCalculator;
import com.ftxeven.aircore.core.message.Placeholders;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;
import java.util.function.Function;

// The filters and sorts a screen cycles through, and their %filter_<ID>% / %sort_<ID>% placeholders
public final class GuiCyclers {

    public enum Kind {
        FILTER(LayoutConfig.Cycler.Format.FILTER_DEFAULT),
        SORT(LayoutConfig.Cycler.Format.SORT_DEFAULT);

        private final LayoutConfig.Cycler.Format fallback;

        Kind(LayoutConfig.Cycler.Format fallback) {
            this.fallback = fallback;
        }

        // the leading part of this kind's placeholders and PlaceholderAPI keys: "filter_" / "sort_"
        public String keyPrefix() {
            return name().toLowerCase(Locale.ROOT) + "_";
        }

        private LayoutConfig.Cycler in(LayoutConfig layout) {
            return this == FILTER ? layout.filters() : layout.sorts();
        }
    }

    // 'id' is what '[filter] by:<id>' and '[sort] by:<id>' name, unique within its kind
    public record Dimension(Kind kind,
                            String id,
                            Function<ConfigManager, LinkedHashMap<String, String>> source) {

        // id -> display name, in the order they cycle
        public LinkedHashMap<String, String> options(ConfigManager configs) {
            return source.apply(configs);
        }

        // where a session keeps the option it is on
        public String attribute() {
            return kind == Kind.FILTER ? SessionKeys.filter(id) : SessionKeys.sort(id);
        }

        public boolean offeredBy(LayoutConfig layout) {
            return !kind.in(layout).isExcluded(id);
        }
    }

    public static final Dimension HOME_WORLD = new Dimension(Kind.FILTER, "world",
            configs -> new LinkedHashMap<>(configs.filter().homeWorlds()));

    public static final Dimension HOME_ICON = new Dimension(Kind.FILTER, "icon", configs -> {
        LinkedHashMap<String, String> options = new LinkedHashMap<>();
        configs.filter().homeIconFilters().forEach((id, filter) -> options.put(id, filter.label()));
        return options;
    });

    public static final Dimension HOME_SORT = new Dimension(Kind.SORT, "home",
            configs -> new LinkedHashMap<>(configs.homes().gui().sort()));

    public static final Dimension WORTH_CATEGORY = new Dimension(Kind.FILTER, "category", configs -> {
        LinkedHashMap<String, String> options = new LinkedHashMap<>();
        configs.filter().worthCategories().forEach((id, category) -> options.put(id, category.label()));
        return options;
    });

    public static final Dimension WORTH_SORT = new Dimension(Kind.SORT, "value",
            configs -> new LinkedHashMap<>(configs.economy().gui().sell().sort().worth()));

    private static final List<Dimension> DIMENSIONS =
            List.of(HOME_WORLD, HOME_ICON, HOME_SORT, WORTH_CATEGORY, WORTH_SORT);

    private static final Map<String, HomeSort> HOME_SORT_KEYS = Map.of(
            "newest", HomeSort.NEWEST,
            "oldest", HomeSort.OLDEST,
            "alphabetical", HomeSort.ALPHABETICAL,
            "favorite", HomeSort.FAVORITE
    );

    private static final Map<String, WorthCalculator.Sort> WORTH_SORT_KEYS = Map.of(
            "default", WorthCalculator.Sort.DEFAULT,
            "highest_value", WorthCalculator.Sort.HIGHEST_VALUE,
            "lowest_value", WorthCalculator.Sort.LOWEST_VALUE
    );

    private GuiCyclers() {
    }

    public static @Nullable Dimension find(Kind kind, String id) {
        for (Dimension dimension : DIMENSIONS) {
            if (dimension.kind() == kind && dimension.id().equalsIgnoreCase(id)) {
                return dimension;
            }
        }

        return null;
    }

    // Selection / placeholders

    // the option a session is on: the first one until it has cycled
    public static String selected(GuiSession session,
                                  ConfigManager configs,
                                  Dimension dimension) {
        return selected(session, dimension, dimension.options(configs));
    }

    private static String selected(GuiSession session,
                                   Dimension dimension,
                                   Map<String, String> options) {
        String value = session.attribute(dimension.attribute(), String.class);

        if (value != null && (value.equals(FilterConfig.ALL_ID) || options.containsKey(value))) {
            return value;
        }

        String first = options.isEmpty() ? FilterConfig.ALL_ID : options.keySet().iterator().next();
        session.attribute(dimension.attribute(), first);

        return first;
    }

    // Writes %<kind>_<ID>%, and the same with '_id' and '_list'
    public static void write(GuiSession session,
                             ConfigManager configs,
                             LayoutConfig layout,
                             Dimension dimension,
                             @Nullable Map<String, Long> counts) {
        Map<String, String> options = dimension.options(configs);
        String current = selected(session, dimension, options);

        if (options.isEmpty()) {
            return;
        }

        LayoutConfig.Cycler.Format format = dimension.kind().in(layout)
                .format(dimension.id(), dimension.kind().fallback);
        StringJoiner list = new StringJoiner("\n");

        options.forEach((id, name) -> {
            long count = counts != null ? counts.getOrDefault(id, 0L) : 0L;
            String line = id.equals(current) ? format.selected() : format.unselected();

            list.add(Placeholders.apply(null, line, Map.of("name", name, "count", String.valueOf(count))));
        });

        String key = dimension.kind().keyPrefix() + dimension.id().toUpperCase(Locale.ROOT);
        Map<String, String> placeholders = session.placeholders();

        placeholders.put(key, options.getOrDefault(current, current));
        placeholders.put(key + "_id", current);
        placeholders.put(key + "_list", list.toString());
    }

    // Sorts

    public static HomeSort homeSort(String key) {
        return HOME_SORT_KEYS.getOrDefault(key, HomeSort.ALPHABETICAL);
    }

    public static WorthCalculator.Sort worthSort(String key) {
        return WORTH_SORT_KEYS.getOrDefault(key, WorthCalculator.Sort.DEFAULT);
    }

    // Filter-bucket resolution

    public static String worldFilterKey(FilterConfig filter,
                                        String world) {
        return filter.homeWorlds().containsKey(world) ? world : FilterConfig.ALL_ID;
    }

    public static String iconFilterKey(FilterConfig filter,
                                       @Nullable String icon) {
        if (icon == null) {
            return FilterConfig.ALL_ID;
        }

        return filter.homeIcon(icon)
                .map(resolved -> resolved.bundleId() != null ? resolved.bundleId() : resolved.id())
                .orElse(FilterConfig.ALL_ID);
    }

    public static boolean iconResolvable(FilterConfig filter,
                                         @Nullable String icon) {
        return icon != null && filter.homeIcon(icon).isPresent();
    }
}