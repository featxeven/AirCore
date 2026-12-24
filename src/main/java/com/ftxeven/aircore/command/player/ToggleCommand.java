package com.ftxeven.aircore.command.player;

import com.ftxeven.aircore.command.StateCommand;
import com.ftxeven.aircore.core.command.argument.Targets.Target;
import com.ftxeven.aircore.model.PlayerProfile;
import com.ftxeven.aircore.service.player.ProfileService;
import org.bukkit.command.CommandSender;

public final class ToggleCommand extends StateCommand {

    private final ToggleKey toggle;

    public ToggleCommand(Context ctx,
                         ToggleKey toggle) {
        super(ctx, toggle.commandKey(), toggle.langBase());
        this.toggle = toggle;
    }

    @Override
    protected boolean current(PlayerProfile profile) {
        return toggle.get(profile.toggles());
    }

    @Override
    protected void apply(CommandSender sender,
                         Target.Single target,
                         PlayerProfile profile,
                         boolean enabled,
                         Runnable done) {
        services().profiles().set(
                target.uuid(),
                ProfileService.Setting.TOGGLES,
                toggle.with(profile.toggles(), enabled));
        done.run();
    }
}