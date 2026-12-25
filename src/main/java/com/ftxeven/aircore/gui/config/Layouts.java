package com.ftxeven.aircore.gui.config;

import com.ftxeven.aircore.core.gui.GuiManager;
import com.ftxeven.aircore.core.gui.GuiSession;
import com.ftxeven.aircore.core.gui.config.GuiConfig;
import com.ftxeven.aircore.core.gui.config.Tiered;
import com.ftxeven.aircore.core.gui.load.ConfigReader;
import com.ftxeven.aircore.core.gui.load.Sections;
import org.bukkit.configuration.ConfigurationSection;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

// Every GUI's 'layout' section, read once per load
public final class Layouts {

    // contexts and pages can share a 'layout' section yet differ in how many slots they have
    private record LayoutKey(ConfigurationSection section, int size) {
    }

    private final GuiManager guis;
    private final Map<LayoutKey, LayoutConfig> cache = new ConcurrentHashMap<>();

    public Layouts(GuiManager guis) {
        this.guis = guis;
    }

    // Reads every layout up front, so that its warnings show at startup
    public void load() {
        for (String id : guis.ids()) {
            guis.definition(id).ifPresent(config -> {
                of(config);

                config.pages().values().forEach(page ->
                        read(page.layout(), id, page.settings().inventory().size()));

                config.contexts().values().forEach(context -> {
                    read(context.layout(), id, context.settings().inventory().size());

                    context.pages().values().forEach(page ->
                            read(page.layout(), id, page.settings().inventory().size()));
                });
            });
        }
    }

    public void reload() {
        cache.clear();
        load();
    }

    public LayoutConfig of(GuiSession session) {
        return of(session.definition());
    }

    public LayoutConfig of(GuiConfig config) {
        return read(config.layout(), config.id(), config.settings().inventory().size());
    }

    private LayoutConfig read(@Nullable ConfigurationSection section, String guiId, int size) {
        return section == null
                ? LayoutConfig.EMPTY
                : cache.computeIfAbsent(new LayoutKey(section, size),
                key -> parse(section, size, "GUI '" + guiId + "' layout"));
    }

    private LayoutConfig parse(ConfigurationSection sec, int size, String context) {
        ConfigReader reader = guis.reader();
        Map<LayoutConfig.Area, Set<Integer>> areas = new EnumMap<>(LayoutConfig.Area.class);
        Map<LayoutConfig.Template, Tiered> templates = new EnumMap<>(LayoutConfig.Template.class);

        new Sections(reader.logger()::warning).warnUnknown(sec, LayoutConfig.KEYS, context);

        for (LayoutConfig.Area area : LayoutConfig.Area.values()) {
            if (sec.isSet(area.key())) {
                areas.put(area, Collections.unmodifiableSet(
                        Sections.slots(sec.get(area.key()), size, context + " " + area.key(), reader.logger())));
            }
        }

        for (LayoutConfig.Template template : LayoutConfig.Template.values()) {
            ConfigurationSection block = sec.getConfigurationSection(template.key());

            if (block != null) {
                templates.put(template, reader.itemTemplate(block, context + " " + template.key()));
            }
        }

        return new LayoutConfig(
                cycler(sec.getConfigurationSection("filters"), reader, context + " filters"),
                cycler(sec.getConfigurationSection("sorts"), reader, context + " sorts"),
                areas,
                templates,
                sec.isSet("leaderboard")
                        ? reader.aliases().expand(sec.getString("leaderboard", ""), context + " leaderboard")
                        : null,
                available(sec.getConfigurationSection("available-slots"), reader, context + " available-slots"));
    }

    private static LayoutConfig.Cycler cycler(@Nullable ConfigurationSection sec,
                                              ConfigReader reader,
                                              String context) {
        if (sec == null) {
            return LayoutConfig.Cycler.EMPTY;
        }

        Map<String, LayoutConfig.Cycler.Format> formats = new LinkedHashMap<>();
        ConfigurationSection formatSec = sec.getConfigurationSection("format");

        if (formatSec != null) {
            for (String key : formatSec.getKeys(false)) {
                ConfigurationSection entry = formatSec.getConfigurationSection(key);

                if (entry != null) {
                    String label = context + " format." + key;

                    formats.put(key, new LayoutConfig.Cycler.Format(
                            reader.aliases().expand(entry.getString("selected", ""), label + " selected"),
                            reader.aliases().expand(entry.getString("unselected", ""), label + " unselected")));
                }
            }
        }

        return new LayoutConfig.Cycler(sec.getStringList("excluded"), formats);
    }

    private static LayoutConfig.AvailableSlots available(@Nullable ConfigurationSection sec,
                                                         ConfigReader reader,
                                                         String context) {
        return sec != null
                ? new LayoutConfig.AvailableSlots(sec.getBoolean("enabled", false), reader.itemTemplate(sec, context))
                : LayoutConfig.AvailableSlots.DISABLED;
    }
}