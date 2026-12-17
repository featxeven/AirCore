package com.ftxeven.aircore.module.events;

import com.ftxeven.aircore.config.BaseConfig;
import com.ftxeven.aircore.config.MessageComponents;
import com.ftxeven.aircore.module.GroupResolver;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
        join = readJoin(yaml.getConfigurationSection("join"));
        leave = readLeave(yaml.getConfigurationSection("leave"));
        death = readDeath(yaml.getConfigurationSection("death"));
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

    // Section readers

    private Join readJoin(ConfigurationSection sec) {
        sec = orEmpty(sec);
        ConfigurationSection returning = orEmpty(sec.getConfigurationSection("returning"));

        Map<String, JoinActions> byGroup = new LinkedHashMap<>();

        for (String group : returning.getKeys(false)) {
            byGroup.put(group, readJoinActions(returning.getConfigurationSection(group)));
        }

        return new Join(
                getBoolean(sec, "enabled", true),
                readJoinActions(sec.getConfigurationSection("first-join")),
                Collections.unmodifiableMap(byGroup));
    }

    private JoinActions readJoinActions(ConfigurationSection sec) {
        sec = orEmpty(sec);

        return new JoinActions(
                readReaction(sec, "motd"),
                readReaction(sec, "broadcast"));
    }

    // Null when the key is left out, so a group entry can fall back to _DEFAULT_ for just that part

    private Reaction readReaction(ConfigurationSection parent,
                                  String key) {
        if (!parent.isSet(key)) {
            return null;
        }

        ConfigurationSection section = parent.getConfigurationSection(key);

        if (section == null) {
            return new Reaction(
                    new MessageComponents.Bundle(readStringOrList(parent, key), null, null, null, null, null),
                    List.of());
        }

        return new Reaction(
                MessageComponents.read(section),
                MessageComponents.readCommands(section, "commands"));
    }

    private Leave readLeave(ConfigurationSection sec) {
        sec = orEmpty(sec);

        return new Leave(
                getBoolean(sec, "enabled", true),
                readStringMap(sec.getConfigurationSection("broadcast")));
    }

    private Death readDeath(ConfigurationSection sec) {
        sec = orEmpty(sec);

        return new Death(
                getBoolean(sec, "enabled", true),
                getStringList(sec, "disabled-worlds"));
    }

    // Section types

    /**
     * What one part of a join delivers: the components, and the commands that run with them.
     */
    public record Reaction(MessageComponents.Bundle components,
                           List<MessageComponents.CommandRun> commands) {}

    /**
     * Everything that happens on one kind of join. A null part means "not defined here".
     */
    public record JoinActions(Reaction motd,
                              Reaction broadcast) {

        /**
         * This entry's own parts, with _DEFAULT_'s filling in whichever part it leaves out.
         */
        public JoinActions orElse(JoinActions fallback) {
            if (fallback == null) {
                return this;
            }

            return new JoinActions(
                    motd != null
                            ? motd
                            : fallback.motd,
                    broadcast != null
                            ? broadcast
                            : fallback.broadcast);
        }
    }

    public record Join(boolean enabled,
                       JoinActions firstJoin,
                       Map<String, JoinActions> returning) {

        /**
         * Null when a returning join has neither a matching group nor a _DEFAULT_.
         */
        public JoinActions resolve(boolean first,
                                   String group) {
            if (first) {
                return firstJoin;
            }

            JoinActions fallback = returning.get(GroupResolver.DEFAULT_KEY);
            JoinActions own = group != null
                    ? returning.get(group)
                    : null;

            return own != null
                    ? own.orElse(fallback)
                    : fallback;
        }
    }

    public record Leave(boolean enabled,
                        Map<String, String> broadcast) {}

    public record Death(boolean enabled,
                        List<String> disabledWorlds) {}
}