package com.ftxeven.aircore.module.announcements;

import com.ftxeven.aircore.config.ConfigFolder;
import com.ftxeven.aircore.core.action.ActionList;
import com.ftxeven.aircore.core.config.SectionValues;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.Nullable;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.MonthDay;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static com.ftxeven.aircore.core.config.SectionValues.bool;
import static com.ftxeven.aircore.core.config.SectionValues.enumOr;
import static com.ftxeven.aircore.core.config.SectionValues.integer;
import static com.ftxeven.aircore.core.config.SectionValues.orEmpty;
import static com.ftxeven.aircore.core.config.SectionValues.stringList;

public final class AnnouncementsConfig {

    public static final String FOLDER = "modules/announcements";

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("H:mm");
    private static final int MAX_DAYS_AHEAD = 370;

    private final JavaPlugin plugin;
    private volatile Snapshot snapshot = new Snapshot(Map.of(), Set.of());

    private record Snapshot(Map<String, Announcement> announcements,
                            Set<String> disabledByFile) {}

    public AnnouncementsConfig(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    public void load() {
        ConfigFolder.Merged<Announcement> merged = ConfigFolder.load(plugin, FOLDER)
                .mergeTracked("announcements", this::readAnnouncement);

        snapshot = new Snapshot(merged.values(), merged.disabledByFile());
    }

    public Map<String, Announcement> announcements() {
        return snapshot.announcements();
    }

    public Set<String> disabledByFile() {
        return snapshot.disabledByFile();
    }

    public Set<String> keys() {
        Snapshot current = snapshot;
        Set<String> keys = new LinkedHashSet<>(current.announcements().keySet());
        keys.addAll(current.disabledByFile());

        return keys;
    }

    // Section readers

    private Announcement readAnnouncement(ConfigurationSection sec,
                                          String key) {
        sec = orEmpty(sec);

        return new Announcement(
                bool(sec, "enabled", true),
                bool(sec, "force", false),
                readSchedule(sec.getConfigurationSection("schedule"), key),
                stringList(sec, "conditions"),
                enumOr(sec, "sequence", Sequence.class, Sequence.ORDERED),
                sec.getMapList("entries").stream()
                        .map(SectionValues::toSection)
                        .map(entry -> readEntry(entry, key))
                        .toList());
    }

    private Schedule readSchedule(ConfigurationSection sec,
                                  String key) {
        sec = orEmpty(sec);

        return new Schedule(
                enumOr(sec, "type", ScheduleType.class, ScheduleType.MANUAL),
                integer(sec, "interval", 0),
                integer(sec, "delay", 0),
                parse(stringList(sec, "times"), text -> LocalTime.parse(text, TIME), key).stream()
                        .sorted()
                        .toList(),
                parse(stringList(sec, "dates"), Day::read, key));
    }

    private Entry readEntry(ConfigurationSection sec,
                            String key) {
        return new Entry(
                integer(sec, "weight", 1),
                integer(sec, "offset", 0),
                readActions(sec, "actions", key),
                readActions(sec, "once", key));
    }

    private ActionList readActions(ConfigurationSection sec,
                                   String path,
                                   String key) {
        return ActionList.read(sec.get(path), error ->
                plugin.getLogger().warning("Announcement '" + key + "' (" + path + "): " + error));
    }

    private <T> List<T> parse(List<String> raw,
                              Function<String, T> parser,
                              String key) {
        List<T> parsed = new ArrayList<>();

        for (String text : raw) {
            try {
                parsed.add(parser.apply(text.trim()));
            } catch (RuntimeException e) {
                plugin.getLogger().warning("Announcement '" + key + "': invalid schedule value '" + text + "', skipping");
            }
        }

        return parsed;
    }

    // Section types

    public enum ScheduleType {
        INTERVAL,
        CRON,
        STARTUP,
        MANUAL
    }

    public enum Sequence {
        ORDERED,
        RANDOM,
        CHAIN
    }

    public record Announcement(boolean enabled,
                               boolean force,
                               Schedule schedule,
                               List<String> conditions,
                               Sequence sequence,
                               List<Entry> entries) {}

    // 'actions' run for every player who gets it, 'once' a single time per firing, as the console
    public record Entry(int weight,
                        int offset,
                        ActionList actions,
                        ActionList once) {}

    public record Schedule(ScheduleType type,
                           int interval,
                           int delay,
                           List<LocalTime> times,
                           List<Day> days) {

        // the first CRON time after 'after', null when there is none within a year
        public @Nullable ZonedDateTime next(ZonedDateTime after) {
            for (int ahead = 0; ahead <= MAX_DAYS_AHEAD; ahead++) {
                LocalDate date = after.toLocalDate().plusDays(ahead);

                if (!days.isEmpty() && days.stream().noneMatch(day -> day.matches(date))) {
                    continue;
                }

                for (LocalTime time : times) {
                    ZonedDateTime candidate = ZonedDateTime.of(date, time, after.getZone());

                    if (candidate.isAfter(after)) {
                        return candidate;
                    }
                }
            }

            return null;
        }
    }

    // 'd/M', or 'd/M/yyyy' for a single year
    public record Day(MonthDay day,
                      @Nullable Integer year) {

        static Day read(String text) {
            String[] parts = text.split("/");

            if (parts.length < 2 || parts.length > 3) {
                throw new IllegalArgumentException(text);
            }

            Integer year = null;

            if (parts.length == 3) {
                int written = Integer.parseInt(parts[2].trim());
                year = written < 100 ? 2000 + written : written;
            }

            return new Day(MonthDay.of(Integer.parseInt(parts[1].trim()), Integer.parseInt(parts[0].trim())), year);
        }

        boolean matches(LocalDate date) {
            return MonthDay.from(date).equals(day) && (year == null || date.getYear() == year);
        }
    }
}