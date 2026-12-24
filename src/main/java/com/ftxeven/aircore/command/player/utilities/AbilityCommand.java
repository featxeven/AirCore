package com.ftxeven.aircore.command.player.utilities;

import com.ftxeven.aircore.command.StateCommand;
import com.ftxeven.aircore.config.MainConfig.RestrictedFeature;
import com.ftxeven.aircore.core.command.argument.Targets.Target;
import com.ftxeven.aircore.model.PlayerProfile;
import com.ftxeven.aircore.service.player.ProfileService;
import org.bukkit.command.CommandSender;

// "/fly" and "/god"
public final class AbilityCommand extends StateCommand {

    private final RestrictedFeature feature;

    private AbilityCommand(Context ctx,
                           String key,
                           RestrictedFeature feature) {
        super(ctx, key, "utilities." + key);
        this.feature = feature;
    }

    public static AbilityCommand fly(Context ctx) {
        return new AbilityCommand(ctx, "fly", RestrictedFeature.FLY);
    }

    public static AbilityCommand god(Context ctx) {
        return new AbilityCommand(ctx, "god", RestrictedFeature.GOD);
    }

    @Override
    protected boolean current(PlayerProfile profile) {
        return feature == RestrictedFeature.FLY ? profile.flight().allowed() : profile.godMode();
    }

    @Override
    protected void apply(CommandSender sender,
                         Target.Single target,
                         PlayerProfile profile,
                         boolean enabled,
                         Runnable done) {
        targets().runOnOwner(target, online -> {
            if (enabled && blockedByWorldRestriction(sender, online.orElse(null), target.self(), feature)) {
                return;
            }

            if (feature == RestrictedFeature.FLY) {
                services().profiles().set(target.uuid(), ProfileService.Setting.FLIGHT, new PlayerProfile.Flight(enabled, enabled));
                online.ifPresent(player -> {
                    player.setAllowFlight(enabled);
                    player.setFlying(enabled);
                });
            } else {
                services().profiles().set(target.uuid(), ProfileService.Setting.GOD_MODE, enabled);
                online.ifPresent(player -> player.setInvulnerable(enabled));
            }

            done.run();
        });
    }
}