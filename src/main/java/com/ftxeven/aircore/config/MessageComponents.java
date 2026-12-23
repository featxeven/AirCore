package com.ftxeven.aircore.config;

import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.UnaryOperator;

import static com.ftxeven.aircore.config.SectionValues.decimal;
import static com.ftxeven.aircore.config.SectionValues.integer;
import static com.ftxeven.aircore.config.SectionValues.stringOrList;

public final class MessageComponents {

    private MessageComponents() {}

    public record Timed(String text,
                        int fadeIn,
                        int stay,
                        int fadeOut) {}

    public record Sound(String key,
                        double volume,
                        double pitch) {}

    public sealed interface BossbarAction {

        record Show(String text,
                    int duration,
                    String color,
                    String overlay,
                    boolean countdown,
                    double progress,
                    boolean persist,
                    boolean syncOnJoin
        ) implements BossbarAction {}

        record Clear() implements BossbarAction {}
    }

    public record CommandRun(RunAs runAs,
                             String command) {

        public enum RunAs {
            CONSOLE,
            PLAYER
        }
    }

    public record Bundle(List<String> chat,
                         Timed title,
                         String subtitle,
                         String actionbar,
                         BossbarAction bossbar,
                         Sound sound
    ) {

        public boolean hasContent() {
            return !chat.isEmpty()
                    || title != null
                    || subtitle != null
                    || actionbar != null
                    || bossbar != null
                    || sound != null;
        }

        public Bundle mapText(UnaryOperator<String> mapper) {
            return new Bundle(
                    chat.stream().map(mapper).toList(),
                    title != null
                            ? new Timed(mapper.apply(title.text()), title.fadeIn(), title.stay(), title.fadeOut()
                    )
                            : null,
                    subtitle != null
                            ? mapper.apply(subtitle)
                            : null,
                    actionbar != null
                            ? mapper.apply(actionbar)
                            : null,
                    bossbar instanceof BossbarAction.Show show
                            ? new BossbarAction.Show(
                            mapper.apply(show.text()),
                            show.duration(),
                            show.color(),
                            show.overlay(),
                            show.countdown(),
                            show.progress(),
                            show.persist(),
                            show.syncOnJoin()
                    )
                            : bossbar,
                    sound
            );
        }
    }

    public static Bundle read(ConfigurationSection sec) {
        return new Bundle(
                stringOrList(sec, "chat"),
                readTitle(sec.getConfigurationSection("title")),
                sec.getString("subtitle", null),
                sec.getString("actionbar", null),
                readBossbar(sec.getConfigurationSection("bossbar")),
                readSound(sec.getConfigurationSection("sound"))
        );
    }

    public static Timed readTitle(ConfigurationSection sec) {
        if (sec == null) {
            return null;
        }

        return new Timed(
                sec.getString("text", ""),
                integer(sec, "fade-in", 10),
                integer(sec, "stay", 40),
                integer(sec, "fade-out", 10)
        );
    }

    public static Sound readSound(ConfigurationSection sec) {
        if (sec == null) {
            return null;
        }

        return new Sound(
                sec.getString("key", ""),
                decimal(sec, "volume", 1.0),
                decimal(sec, "pitch", 1.0)
        );
    }

    public static BossbarAction readBossbar(ConfigurationSection sec) {
        if (sec == null) {
            return null;
        }

        if (sec.getBoolean("clear", false)) {
            return new BossbarAction.Clear();
        }

        boolean persist = sec.getBoolean("persist", false);

        return new BossbarAction.Show(
                sec.getString("text", ""),
                integer(sec, "duration", 5),
                sec.getString("color", "WHITE"),
                sec.getString("overlay", "PROGRESS"),
                sec.getBoolean("countdown", false),
                decimal(sec, "progress", 1.0),
                persist,
                sec.getBoolean("on-join", persist)
        );
    }

    public static List<CommandRun> readCommands(ConfigurationSection sec,
                                                String path) {
        if (sec == null || !sec.isSet(path)) {
            return List.of();
        }

        if (sec.isList(path)) {
            List<CommandRun> commands = new ArrayList<>();

            for (Object item : sec.getList(path)) {
                CommandRun run = readCommandRun(MapLists.toSection(item));
                if (run != null) {
                    commands.add(run);
                }
            }

            return List.copyOf(commands);
        }

        CommandRun run = readCommandRun(sec.getConfigurationSection(path));
        return run != null ? List.of(run) : List.of();
    }

    private static CommandRun readCommandRun(ConfigurationSection sec) {
        if (sec == null || !sec.isSet("command")) {
            return null;
        }

        CommandRun.RunAs runAs;
        try {
            runAs = CommandRun.RunAs.valueOf(
                    sec.getString("run-as", "CONSOLE").trim().toUpperCase(Locale.ROOT)
            );
        } catch (IllegalArgumentException e) {
            runAs = CommandRun.RunAs.CONSOLE;
        }

        return new CommandRun(runAs, sec.getString("command", ""));
    }
}