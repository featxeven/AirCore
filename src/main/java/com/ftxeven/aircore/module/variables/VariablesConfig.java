package com.ftxeven.aircore.module.variables;

import com.ftxeven.aircore.config.ConfigFolder;
import com.ftxeven.aircore.core.action.ActionList;
import com.ftxeven.aircore.core.config.SectionValues;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Stream;

import static com.ftxeven.aircore.core.config.SectionValues.enumOr;
import static com.ftxeven.aircore.core.config.SectionValues.integer;
import static com.ftxeven.aircore.core.config.SectionValues.orEmpty;
import static com.ftxeven.aircore.core.config.SectionValues.string;
import static com.ftxeven.aircore.core.config.SectionValues.stringList;

public final class VariablesConfig {

    public static final String FOLDER = "modules/variables";

    private final JavaPlugin plugin;

    private volatile boolean orphanCheck;
    private volatile Map<String, CustomEvent> customEvents = Map.of();
    private volatile Map<String, VariableDefinition> variables = Map.of();

    public VariablesConfig(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    public void load() {
        ConfigFolder folder = ConfigFolder.load(plugin, FOLDER);

        orphanCheck = folder.firstBoolean("orphan-check", true);
        customEvents = folder.merge("custom-events", this::readCustomEvent);
        variables = folder.merge("variables", this::readVariable);
    }

    public boolean orphanCheck() {
        return orphanCheck;
    }

    public Map<String, CustomEvent> customEvents() {
        return customEvents;
    }

    public Map<String, VariableDefinition> variables() {
        return variables;
    }

    // Section readers

    private CustomEvent readCustomEvent(ConfigurationSection sec,
                                        String key) {
        sec = orEmpty(sec);
        Map<String, String> capture = new LinkedHashMap<>();

        for (Map<?, ?> raw : sec.getMapList("capture")) {
            ConfigurationSection field = SectionValues.toSection(raw);
            capture.put(string(field, "name", ""), string(field, "method", ""));
        }

        return new CustomEvent(string(sec, "class", ""), string(sec, "player-method", ""), capture);
    }

    private VariableDefinition readVariable(ConfigurationSection sec,
                                            String key) {
        sec = orEmpty(sec);
        VariableScope scope = enumOr(sec, "scope", VariableScope.class, VariableScope.PLAYER);
        Map<Hook, ActionList> hooks = new EnumMap<>(Hook.class);

        for (Hook hook : Hook.values()) {
            ActionList actions = readActions(sec.get(hook.key()), key, hook.key());

            if (!actions.isEmpty()) {
                hooks.put(hook, actions);
            }
        }

        if (hooks.containsKey(Hook.STARTUP) && scope == VariableScope.PLAYER) {
            warn(key, "'on-startup' only fires for global variables");
        }

        Map<String, ActionList> custom = readGroups(sec, "on-custom", key, Function.identity());

        custom.keySet().stream()
                .filter(event -> !customEvents.containsKey(event))
                .forEach(event -> warn(key, "listens to unknown custom event '" + event + "'"));

        return new VariableDefinition(
                key,
                scope,
                enumOr(sec, "type", VariableType.class, VariableType.STRING),
                sec.isSet("default") ? String.valueOf(sec.get("default")) : "",
                new Constraints(
                        stringList(sec, "allowed-values"),
                        number(sec, "min"),
                        number(sec, "max"),
                        integer(sec, "max-length", -1)),
                hooks,
                readGroups(sec, "on-interval", key, VariablesConfig::seconds),
                custom);
    }

    // 'on-interval' and 'on-custom': an action list per number of seconds, or per event
    private <K> Map<K, ActionList> readGroups(ConfigurationSection sec,
                                              String path,
                                              String variable,
                                              Function<String, K> parser) {
        ConfigurationSection groups = sec.getConfigurationSection(path);
        Map<K, ActionList> read = new LinkedHashMap<>();

        if (groups == null) {
            return read;
        }

        for (String group : groups.getKeys(false)) {
            try {
                read.put(parser.apply(group), readActions(groups.get(group), variable, path + "." + group));
            } catch (IllegalArgumentException e) {
                warn(variable, "'" + group + "' under " + path + " is not valid, skipping");
            }
        }

        return read;
    }

    private ActionList readActions(@Nullable Object raw,
                                   String variable,
                                   String path) {
        return ActionList.read(raw, error -> warn(variable, path + ": " + error));
    }

    private void warn(String variable,
                      String problem) {
        plugin.getLogger().warning("Variable '" + variable + "': " + problem);
    }

    private static int seconds(String text) {
        int seconds = Integer.parseInt(text);

        if (seconds < 1) {
            throw new IllegalArgumentException(text);
        }

        return seconds;
    }

    private static @Nullable Double number(ConfigurationSection sec,
                                           String path) {
        return sec.isSet(path) ? sec.getDouble(path) : null;
    }

    // Section types

    public enum VariableScope {
        GLOBAL,
        PLAYER
    }

    public enum VariableType {
        BOOLEAN,
        STRING,
        INTEGER,
        DOUBLE
    }

    public enum Hook {
        JOIN, QUIT, KILL, DEATH, STARTUP, ADD, SUBTRACT, SET, RESET, TOGGLE;

        public String key() {
            return "on-" + name().toLowerCase(Locale.ROOT);
        }
    }

    // 'capture' is placeholder name -> getter chain on the event
    public record CustomEvent(String eventClass,
                              String playerMethod,
                              Map<String, String> capture) {}

    public record Constraints(List<String> allowedValues,
                              @Nullable Double min,
                              @Nullable Double max,
                              int maxLength) {}

    public record VariableDefinition(String key,
                                     VariableScope scope,
                                     VariableType type,
                                     String defaultValue,
                                     Constraints constraints,
                                     Map<Hook, ActionList> hooks,
                                     Map<Integer, ActionList> intervals,
                                     Map<String, ActionList> custom) {

        public boolean isPlayer() {
            return scope == VariableScope.PLAYER;
        }

        public boolean isNumeric() {
            return type == VariableType.INTEGER || type == VariableType.DOUBLE;
        }

        // every hook's list
        Stream<ActionList> actions() {
            return Stream.of(hooks.values(), intervals.values(), custom.values()).flatMap(Collection::stream);
        }
    }
}