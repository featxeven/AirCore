package com.ftxeven.aircore.module.afk;

import com.ftxeven.aircore.config.BaseConfig;
import com.ftxeven.aircore.core.action.ActionList;
import com.ftxeven.aircore.core.config.SectionValues;
import com.ftxeven.aircore.module.ActivityRules;
import com.ftxeven.aircore.service.text.TextRules;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class AfkConfig extends BaseConfig {

    private volatile General general;
    private volatile ActivityRules activity;
    private volatile Reason reason;
    private volatile Notice notice;
    private volatile List<Step> steps;

    public AfkConfig(JavaPlugin plugin) {
        super(plugin, "modules/afk.yml");
    }

    @Override
    protected void read(ConfigurationSection yaml) {
        general = readGeneral(orEmpty(yaml.getConfigurationSection("general")));
        activity = ActivityRules.idle(yaml.getConfigurationSection("activity"));
        reason = readReason(orEmpty(yaml.getConfigurationSection("reason")));
        notice = readNotice(orEmpty(yaml.getConfigurationSection("notify")));
        steps = readSteps(yaml);
    }

    public General general() {
        return general;
    }

    public ActivityRules activity() {
        return activity;
    }

    public Reason reason() {
        return reason;
    }

    public Notice notice() {
        return notice;
    }

    public List<Step> steps() {
        return steps;
    }

    // Section readers

    private General readGeneral(ConfigurationSection sec) {
        return new General(
                getBoolean(sec, "broadcast", true),
                getInt(sec, "idle-timeout", -1));
    }

    private Reason readReason(ConfigurationSection sec) {
        return new Reason(
                getBoolean(sec, "enabled", true),
                new TextRules(
                        getInt(sec, "max-length", 100),
                        TextRules.ANY,
                        readPatternList(sec, "blacklist"),
                        getBoolean(sec, "extend-profanity-words", false)));
    }

    private Notice readNotice(ConfigurationSection sec) {
        ConfigurationSection toggles = orEmpty(sec.getConfigurationSection("actions"));
        Set<NotifyAction> enabled = EnumSet.noneOf(NotifyAction.class);

        for (NotifyAction action : NotifyAction.values()) {
            if (getBoolean(toggles, action.key(), true)) {
                enabled.add(action);
            }
        }

        return new Notice(
                getBoolean(sec, "enabled", true),
                getInt(sec, "cooldown", 30),
                Set.copyOf(enabled));
    }

    // earliest first
    private List<Step> readSteps(ConfigurationSection yaml) {
        List<Step> read = new ArrayList<>();

        for (Map<?, ?> raw : yaml.getMapList("actions-after")) {
            ConfigurationSection step = SectionValues.toSection(raw);
            int seconds = step.getInt("seconds", -1);
            ActionList actions = ActionList.read(step.get("actions"), error ->
                    plugin.getLogger().warning(fileName() + " actions-after: " + error));

            if (seconds < 0 || actions.isEmpty()) {
                plugin.getLogger().warning("An entry of actions-after in " + fileName()
                        + " needs 'seconds' (0 or more) and 'actions', skipping");
                continue;
            }

            read.add(new Step(seconds, actions));
        }

        read.sort(Comparator.comparingInt(Step::seconds));

        return List.copyOf(read);
    }

    // Section types

    // what an afk notice can be triggered by; the key is the entry under notify.actions
    public enum NotifyAction {
        PRIVATE_MESSAGES,
        MENTIONS,
        TELEPORT_REQUESTS,
        PAYMENTS;

        public String key() {
            return name().toLowerCase(Locale.ROOT).replace('_', '-');
        }
    }

    public record General(boolean broadcast,
                          int idleTimeout) {}

    public record Reason(boolean enabled,
                         TextRules rules) {}

    public record Notice(boolean enabled,
                         int cooldown,
                         Set<NotifyAction> actions) {

        public boolean applies(NotifyAction action) {
            return enabled && actions.contains(action);
        }
    }

    // runs once the player has been afk this long
    public record Step(int seconds,
                       ActionList actions) {}
}