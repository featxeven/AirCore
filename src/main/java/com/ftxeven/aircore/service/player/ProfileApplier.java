package com.ftxeven.aircore.service.player;

import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.config.MainConfig.RestrictedFeature;
import com.ftxeven.aircore.model.PlayerProfile;
import com.ftxeven.aircore.permission.Permissions;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.permissions.Permissible;

import java.util.Locale;

// makes a player in the world match their profile, minus what their world restricts
public final class ProfileApplier {

    private static final float DEFAULT_WALK_SPEED = 0.2f;
    private static final float DEFAULT_FLY_SPEED = 0.1f;

    private final ProfileService profiles;
    private final ConfigManager configs;

    public ProfileApplier(ProfileService profiles,
                          ConfigManager configs) {
        this.profiles = profiles;
        this.configs = configs;
    }

    // Applying

    // game mode first, as it decides what flight is implied
    void apply(Player player,
               PlayerProfile profile) {
        player.setGameMode(profile.gameMode());
        applyRestrictable(player, profile);
    }

    public void refresh(Player player) {
        profiles.peek(player.getUniqueId()).ifPresent(profile -> applyRestrictable(player, profile));
    }

    public void refreshFlight(Player player) {
        profiles.peek(player.getUniqueId()).ifPresent(profile -> applyFlight(player, profile));
    }

    // false when a plugin cancelled the change
    public boolean changeGameMode(Player player,
                                  GameMode gameMode) {
        player.setGameMode(gameMode);

        return player.getGameMode() == gameMode;
    }

    // World restrictions

    // whether 'feature' is off for 'target' where they stand. Either side bypassing it lifts that
    public boolean restricts(Player target,
                             Permissible actor,
                             RestrictedFeature feature) {
        if (!configs.main().worldRestrictions().isRestricted(target.getWorld().getName(), feature)) {
            return false;
        }

        String bypass = Permissions.Bypass.restriction(feature.name().toLowerCase(Locale.ROOT).replace('_', '-'));

        return !actor.hasPermission(bypass) && !target.hasPermission(bypass);
    }

    // Internals

    private void applyRestrictable(Player player,
                                   PlayerProfile profile) {
        player.setInvulnerable(profile.godMode() && allows(player, RestrictedFeature.GOD));
        applyFlight(player, profile);

        boolean speed = allows(player, RestrictedFeature.SPEED);
        player.setWalkSpeed(speed ? profile.walkSpeed() : DEFAULT_WALK_SPEED);
        player.setFlySpeed(speed ? profile.flySpeed() : DEFAULT_FLY_SPEED);

        if (profile.playerTime() != null && allows(player, RestrictedFeature.CUSTOM_TIME)) {
            player.setPlayerTime(profile.playerTime(), false);
        } else {
            player.resetPlayerTime();
        }

        if (profile.playerWeather() != null && allows(player, RestrictedFeature.CUSTOM_WEATHER)) {
            player.setPlayerWeather(profile.playerWeather().toBukkit());
        } else {
            player.resetPlayerWeather();
        }
    }

    private void applyFlight(Player player,
                             PlayerProfile profile) {
        boolean granted = profile.flight().allowed() && allows(player, RestrictedFeature.FLY);
        boolean implied = profile.gameMode() == GameMode.CREATIVE || profile.gameMode() == GameMode.SPECTATOR;

        player.setAllowFlight(granted || implied);
        player.setFlying((granted || implied) && profile.flight().flying());
    }

    private boolean allows(Player player,
                           RestrictedFeature feature) {
        return !restricts(player, player, feature);
    }
}