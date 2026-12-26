package com.ftxeven.aircore.module.placeholders;

import com.ftxeven.aircore.config.ConfigFolder;
import com.ftxeven.aircore.core.config.SectionValues;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.Nullable;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.UnaryOperator;

import static com.ftxeven.aircore.core.config.SectionValues.integer;
import static com.ftxeven.aircore.core.config.SectionValues.orEmpty;
import static com.ftxeven.aircore.core.config.SectionValues.string;
import static com.ftxeven.aircore.core.config.SectionValues.stringList;

public final class PlaceholdersConfig {

    public static final String FOLDER = "modules/placeholders";

    private final JavaPlugin plugin;
    private volatile Map<String, Placeholder> placeholders = Map.of();

    public PlaceholdersConfig(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    public void load() {
        placeholders = ConfigFolder.load(plugin, FOLDER).merge("placeholders", this::readPlaceholder);
    }

    public Map<String, Placeholder> placeholders() {
        return placeholders;
    }

    // Section readers

    private Placeholder readPlaceholder(ConfigurationSection sec,
                                        String key) {
        sec = orEmpty(sec);

        return new Placeholder(
                sec.getMapList("args").stream()
                        .map(SectionValues::toSection)
                        .map(arg -> new Arg(string(arg, "name", ""), string(arg, "default", "")))
                        .toList(),
                integer(sec, "cache", 0),
                sec.getMapList("entries").stream()
                        .map(SectionValues::toSection)
                        .map(entry -> readEntry(entry, key))
                        .toList());
    }

    private Entry readEntry(ConfigurationSection sec,
                            String placeholder) {
        return new Entry(
                stringList(sec, "conditions"),
                readValue(sec),
                sec.getList("transform", List.of()).stream()
                        .map(raw -> readTransform(raw, placeholder))
                        .filter(Objects::nonNull)
                        .toList());
    }

    // one of 'output', 'math', 'bar' or 'random'
    private Value readValue(ConfigurationSection sec) {
        if (sec.isSet("output")) {
            return new Output(sec.getString("output", ""));
        }

        if (sec.isSet("math")) {
            return new Calc(sec.getString("math", ""));
        }

        ConfigurationSection bar = sec.getConfigurationSection("bar");

        if (bar != null) {
            return new Bar(
                    string(bar, "current", ""),
                    string(bar, "max", ""),
                    integer(bar, "segments", 10),
                    string(bar, "filled-char", "■"),
                    string(bar, "empty-char", "□"),
                    string(bar, "filled-color", ""),
                    string(bar, "empty-color", ""));
        }

        return new Choice(sec.getMapList("random").stream()
                .map(SectionValues::toSection)
                .map(option -> new Option(
                        integer(option, "weight", 1),
                        stringList(option, "conditions"),
                        string(option, "output", "")))
                .toList());
    }

    private @Nullable UnaryOperator<String> readTransform(Object raw,
                                                          String placeholder) {
        UnaryOperator<String> transform = null;

        if (raw instanceof String name) {
            transform = named(name);
        } else if (raw instanceof Map<?, ?> map && !map.isEmpty()) {
            Map.Entry<?, ?> entry = map.entrySet().iterator().next();
            transform = configured(String.valueOf(entry.getKey()), entry.getValue());
        }

        if (transform == null) {
            plugin.getLogger().warning("Placeholder '" + placeholder + "': unknown transform '" + raw + "'");
        }

        return transform;
    }

    private static @Nullable UnaryOperator<String> named(String name) {
        return switch (name.toLowerCase(Locale.ROOT)) {
            case "uppercase" -> text -> text.toUpperCase(Locale.ROOT);
            case "lowercase" -> text -> text.toLowerCase(Locale.ROOT);
            case "capitalize" -> text -> text.isEmpty()
                    ? text
                    : Character.toUpperCase(text.charAt(0)) + text.substring(1).toLowerCase(Locale.ROOT);
            case "trim" -> String::trim;
            default -> null;
        };
    }

    private static @Nullable UnaryOperator<String> configured(String name,
                                                              Object value) {
        return switch (name.toLowerCase(Locale.ROOT)) {
            case "truncate" -> truncate(value);
            case "replace" -> replace(value);
            case "number-format" -> numberFormat(String.valueOf(value));
            default -> null;
        };
    }

    // a length, or 'length' with a 'suffix'
    private static UnaryOperator<String> truncate(Object value) {
        int length;
        String suffix;

        if (value instanceof Number number) {
            length = number.intValue();
            suffix = "";
        } else {
            ConfigurationSection sec = SectionValues.toSection(value);
            length = integer(sec, "length", 32);
            suffix = string(sec, "suffix", "");
        }

        return text -> length < 0 || text.length() <= length ? text : text.substring(0, length) + suffix;
    }

    // [from, to], the first match only
    private static @Nullable UnaryOperator<String> replace(Object value) {
        if (!(value instanceof List<?> list) || list.size() < 2) {
            return null;
        }

        String from = String.valueOf(list.get(0));
        String to = String.valueOf(list.get(1));

        return text -> {
            int at = from.isEmpty() ? -1 : text.indexOf(from);

            return at < 0 ? text : text.substring(0, at) + to + text.substring(at + from.length());
        };
    }

    private static UnaryOperator<String> numberFormat(String pattern) {
        return text -> {
            try {
                return new DecimalFormat(pattern, DecimalFormatSymbols.getInstance(Locale.ROOT))
                        .format(Double.parseDouble(text.trim()));
            } catch (IllegalArgumentException e) {
                return text;
            }
        };
    }

    // Section types

    public record Arg(String name,
                      String fallback) {}

    public record Option(int weight,
                         List<String> conditions,
                         String output) {}

    public sealed interface Value {}

    public record Output(String text) implements Value {}

    public record Calc(String expression) implements Value {}

    public record Choice(List<Option> options) implements Value {}

    public record Bar(String current,
                      String max,
                      int segments,
                      String filledChar,
                      String emptyChar,
                      String filledColor,
                      String emptyColor) implements Value {

        String render(double value,
                      double limit) {
            int size = Math.max(1, segments);
            int filled = limit > 0 ? (int) Math.round(Math.clamp(value / limit, 0.0, 1.0) * size) : 0;

            return filledColor + filledChar.repeat(filled) + emptyColor + emptyChar.repeat(size - filled);
        }
    }

    public record Entry(List<String> conditions,
                        Value value,
                        List<UnaryOperator<String>> transforms) {}

    public record Placeholder(List<Arg> args,
                              int cache,
                              List<Entry> entries) {}
}