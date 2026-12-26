package com.ftxeven.aircore.module.teleport;

import com.ftxeven.aircore.config.BaseConfig;
import com.ftxeven.aircore.core.config.SectionValues;
import com.ftxeven.aircore.model.TeleportType;
import com.ftxeven.aircore.module.ActivityRules;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

public final class TeleportConfig extends BaseConfig {

    private volatile General general;
    private volatile Countdown countdown;
    private volatile int immunitySeconds;
    private volatile Requests requests;
    private volatile SpawnSettings spawn;
    private volatile List<String> warpDisabledWorlds;
    private volatile Respawn respawn;
    private volatile Back back;

    public TeleportConfig(JavaPlugin plugin) {
        super(plugin, "modules/teleport.yml");
    }

    @Override
    protected void read(ConfigurationSection yaml) {
        general = readGeneral(orEmpty(yaml.getConfigurationSection("general")));
        countdown = readCountdown(orEmpty(yaml.getConfigurationSection("countdown")));
        immunitySeconds = getInt(orEmpty(yaml.getConfigurationSection("post-teleport")), "immunity-duration", 3);
        requests = readRequests(orEmpty(yaml.getConfigurationSection("requests")));
        spawn = readSpawn(orEmpty(yaml.getConfigurationSection("spawn")));
        warpDisabledWorlds = getStringList(orEmpty(yaml.getConfigurationSection("warps")), "disabled-worlds");
        respawn = readRespawn(orEmpty(yaml.getConfigurationSection("respawn")));
        back = readBack(orEmpty(yaml.getConfigurationSection("back")));
    }

    public General general() {
        return general;
    }

    public Countdown countdown() {
        return countdown;
    }

    public int immunitySeconds() {
        return immunitySeconds;
    }

    public Requests requests() {
        return requests;
    }

    public SpawnSettings spawn() {
        return spawn;
    }

    public List<String> warpDisabledWorlds() {
        return warpDisabledWorlds;
    }

    public Respawn respawn() {
        return respawn;
    }

    public Back back() {
        return back;
    }

    // Section readers

    private General readGeneral(ConfigurationSection sec) {
        return new General(
                getBoolean(sec, "teleport-to-center", true),
                getBoolean(sec, "safe-landing", false),
                Math.max(0, getInt(sec, "safe-landing-radius", 8)),
                getStringList(sec, "disabled-worlds"),
                enumSet(sec, "restriction-exempt-types", TeleportType.class));
    }

    private Countdown readCountdown(ConfigurationSection sec) {
        return new Countdown(
                getInt(sec, "duration", 5),
                getBoolean(sec, "repeat-message", true),
                ActivityRules.cancelOn(sec.getConfigurationSection("cancel-on")),
                readOverrides(sec));
    }

    private List<CountdownOverride> readOverrides(ConfigurationSection sec) {
        List<CountdownOverride> read = new ArrayList<>();

        for (Map<?, ?> raw : sec.getMapList("overrides")) {
            ConfigurationSection entry = SectionValues.toSection(raw);

            if (!(entry.get("duration") instanceof Number duration) || duration.intValue() < 0) {
                plugin.getLogger().warning("A countdown override in " + fileName()
                        + " needs a 'duration' of 0 or more, skipping");
                continue;
            }

            read.add(new CountdownOverride(
                    Set.copyOf(optionalStringList(entry, "worlds")),
                    optionalStringList(entry, "types").stream()
                            .map(type -> type.toUpperCase(Locale.ROOT))
                            .collect(Collectors.toSet()),
                    duration.intValue()));
        }

        return List.copyOf(read);
    }

    private Requests readRequests(ConfigurationSection sec) {
        return new Requests(
                getBoolean(sec, "require-confirmation", true),
                getInt(sec, "confirmation-timeout", 60),
                getInt(sec, "cooldown", 5),
                getInt(sec, "expire-after", 60),
                getBoolean(sec, "retain-on-logout", false),
                getInt(sec, "max-pending", 5));
    }

    private SpawnSettings readSpawn(ConfigurationSection sec) {
        return new SpawnSettings(
                getBoolean(sec, "on-join", false),
                getBoolean(sec, "on-death", true));
    }

    private Respawn readRespawn(ConfigurationSection sec) {
        return new Respawn(
                getBoolean(sec, "prefer-bed", false),
                getBoolean(sec, "prefer-anchor", true));
    }

    private Back readBack(ConfigurationSection sec) {
        ConfigurationSection saveOn = orEmpty(sec.getConfigurationSection("save-on"));

        return new Back(
                getInt(sec, "max-history", 3),
                getStringList(sec, "disabled-worlds"),
                getBoolean(saveOn, "death", true),
                getBoolean(saveOn, "teleport", true),
                getBoolean(sec, "notify-on-death", true));
    }

    // Section types

    public record General(boolean teleportToCenter,
                          boolean safeLanding,
                          int safeLandingRadius,
                          List<String> disabledWorlds,
                          Set<TeleportType> exemptTypes) {

        // exempt types ignore disabled worlds, countdowns and safe landing
        public boolean exempts(TeleportType type) {
            return exemptTypes.contains(type);
        }
    }

    // empty worlds or types match any
    public record CountdownOverride(Set<String> worlds,
                                    Set<String> types,
                                    int duration) {

        boolean matches(String world,
                        TeleportType type) {
            return (worlds.isEmpty() || worlds.contains(world))
                    && (types.isEmpty() || types.contains(type.name()));
        }
    }

    public record Countdown(int duration,
                            boolean repeatMessage,
                            ActivityRules cancelOn,
                            List<CountdownOverride> overrides) {

        public int seconds(String world,
                           TeleportType type) {
            return overrides.stream()
                    .filter(override -> override.matches(world, type))
                    .findFirst()
                    .map(CountdownOverride::duration)
                    .orElse(duration);
        }
    }

    public record Requests(boolean requireConfirmation,
                           int confirmationTimeout,
                           int cooldown,
                           int expireAfter,
                           boolean retainOnLogout,
                           int maxPending) {}

    public record SpawnSettings(boolean onJoin,
                                boolean onDeath) {}

    public record Respawn(boolean preferBed,
                          boolean preferAnchor) {}

    public record Back(int maxHistory,
                       List<String> disabledWorlds,
                       boolean saveOnDeath,
                       boolean saveOnTeleport,
                       boolean notifyOnDeath) {}
}