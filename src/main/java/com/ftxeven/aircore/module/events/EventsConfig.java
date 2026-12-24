package com.ftxeven.aircore.module.events;

import com.ftxeven.aircore.config.BaseConfig;
import com.ftxeven.aircore.core.action.ActionList;
import com.ftxeven.aircore.module.GroupResolver;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

public final class EventsConfig extends BaseConfig {

    private volatile boolean enabled;
    private volatile Join join;
    private volatile Leave leave;
    private volatile Death death;

    public EventsConfig(JavaPlugin plugin) {
        super(plugin, "modules/events.yml");
    }

    @Override
    protected void read(ConfigurationSection yaml) {
        enabled = getBoolean(yaml, "enabled", true);
        join = readJoin(orEmpty(yaml.getConfigurationSection("join")));
        leave = readLeave(orEmpty(yaml.getConfigurationSection("leave")));
        death = readDeath(orEmpty(yaml.getConfigurationSection("death")));
    }

    public boolean enabled() {
        return enabled;
    }

    public Join join() {
        return join;
    }

    public Leave leave() {
        return leave;
    }

    public Death death() {
        return death;
    }

    // every action list in the file
    Stream<ActionList> actions() {
        Stream<ActionList> greetings = Stream.concat(Stream.of(join.first()), join.returning().values().stream())
                .flatMap(greeting -> Stream.of(greeting.motd(), greeting.broadcast()))
                .filter(Objects::nonNull);

        return Stream.concat(greetings, leave.groups().values().stream());
    }

    // Section readers

    private Join readJoin(ConfigurationSection sec) {
        ConfigurationSection returning = orEmpty(sec.getConfigurationSection("returning"));
        Map<String, Greeting> byGroup = new LinkedHashMap<>();

        for (String group : returning.getKeys(false)) {
            byGroup.put(group, readGreeting(orEmpty(returning.getConfigurationSection(group))));
        }

        return new Join(
                getBoolean(sec, "enabled", true),
                readGreeting(orEmpty(sec.getConfigurationSection("first-join"))),
                Map.copyOf(byGroup));
    }

    private Greeting readGreeting(ConfigurationSection sec) {
        return new Greeting(
                sec.isSet("motd") ? readActions(sec, "motd") : null,
                sec.isSet("broadcast") ? readActions(sec, "broadcast") : null);
    }

    private Leave readLeave(ConfigurationSection sec) {
        ConfigurationSection groups = orEmpty(sec.getConfigurationSection("groups"));
        Map<String, ActionList> byGroup = new LinkedHashMap<>();

        for (String group : groups.getKeys(false)) {
            byGroup.put(group, readActions(groups, group));
        }

        return new Leave(getBoolean(sec, "enabled", true), Map.copyOf(byGroup));
    }

    private Death readDeath(ConfigurationSection sec) {
        return new Death(
                getBoolean(sec, "enabled", true),
                getStringList(sec, "disabled-worlds"));
    }

    private ActionList readActions(ConfigurationSection sec,
                                   String path) {
        return ActionList.read(sec.get(path), error -> plugin.getLogger().warning(
                fileName() + " " + sec.getCurrentPath() + "." + path + ": " + error));
    }

    // Section types

    // null = not written here
    public record Greeting(@Nullable ActionList motd,
                           @Nullable ActionList broadcast) {

        // 'fallback' fills in whatever this one leaves out
        Greeting over(@Nullable Greeting fallback) {
            if (fallback == null) {
                return this;
            }

            return new Greeting(
                    motd != null ? motd : fallback.motd,
                    broadcast != null ? broadcast : fallback.broadcast);
        }
    }

    public record Join(boolean enabled,
                       Greeting first,
                       Map<String, Greeting> returning) {

        // null when a returning player has neither a group entry nor a _DEFAULT_
        public @Nullable Greeting greeting(boolean firstJoin,
                                           @Nullable String group) {
            if (firstJoin) {
                return first;
            }

            Greeting fallback = returning.get(GroupResolver.DEFAULT_KEY);
            Greeting own = group != null ? returning.get(group) : null;

            return own != null ? own.over(fallback) : fallback;
        }
    }

    public record Leave(boolean enabled,
                        Map<String, ActionList> groups) {}

    public record Death(boolean enabled,
                        List<String> disabledWorlds) {}
}