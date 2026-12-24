package com.ftxeven.aircore.gui.config;

import com.ftxeven.aircore.core.gui.config.Tiered;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

// A GUI's 'layout' section: where its screen draws, and what it draws there
public record LayoutConfig(Cycler filters,
                           Cycler sorts,
                           Map<Area, Set<Integer>> areas,
                           Map<Template, Tiered> templates,
                           @Nullable String leaderboard,
                           AvailableSlots availableSlots
) {
    // every '<name>-slots' key
    public enum Area {
        ITEM,
        STORAGE,
        HOTBAR,
        ARMOR,
        OFFHAND,
        ENDERCHEST,
        SHULKER,
        PREVIEW,
        HOME,
        ICON,
        ENTRY,
        DISPOSAL,
        SELL,
        WORTH;

        public String key() {
            return name().toLowerCase(Locale.ROOT) + "-slots";
        }
    }

    // every block that holds an item
    public enum Template {
        HOME, ICON, ENTRY, WORTH;

        public String key() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public static final LayoutConfig EMPTY = new LayoutConfig(
            Cycler.EMPTY, Cycler.EMPTY, Map.of(), Map.of(), null, AvailableSlots.DISABLED);

    // blocks that a context or page replaces as a whole instead of merging
    public static final Set<String> TEMPLATE_BLOCKS = Arrays.stream(Template.values())
            .map(Template::key)
            .collect(Collectors.toUnmodifiableSet());

    public static final Set<String> KEYS = Stream.of(
                    Stream.of("filters", "sorts", "leaderboard", "available-slots"),
                    Arrays.stream(Area.values()).map(Area::key),
                    TEMPLATE_BLOCKS.stream())
            .flatMap(Function.identity())
            .collect(Collectors.toUnmodifiableSet());

    public LayoutConfig {
        areas = Map.copyOf(areas);
        templates = Map.copyOf(templates);
    }

    public Set<Integer> slots(Area area) {
        return areas.getOrDefault(area, Set.of());
    }

    public @Nullable Tiered template(Template template) {
        return templates.get(template);
    }

    public record Cycler(List<String> excluded,
                         Map<String, Format> format) {

        public static final Cycler EMPTY = new Cycler(List.of(), Map.of());

        public Cycler {
            excluded = List.copyOf(excluded);
            format = Map.copyOf(format);
        }

        public boolean isExcluded(String key) {
            return excluded.stream().anyMatch(key::equalsIgnoreCase);
        }

        public Format format(String key, Format fallback) {
            return format.getOrDefault(key, fallback);
        }

        public record Format(String selected,
                             String unselected) {

            public static final Format FILTER_DEFAULT = new Format(
                    "<aqua>> <white>%name% <gray>(%count%)",
                    "<dark_gray>  %name% <gray>(%count%)");

            public static final Format SORT_DEFAULT = new Format(
                    "<aqua>> <white>%name%",
                    "<dark_gray>  %name%");
        }
    }

    public record AvailableSlots(boolean enabled,
                                 Tiered template) {

        public static final AvailableSlots DISABLED = new AvailableSlots(false, Tiered.EMPTY);
    }
}