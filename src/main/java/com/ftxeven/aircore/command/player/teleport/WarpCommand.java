package com.ftxeven.aircore.command.player.teleport;

import com.ftxeven.aircore.command.Screens.Screen;
import com.ftxeven.aircore.core.command.argument.Targets.LiveTarget;
import com.ftxeven.aircore.gui.GuiIds;
import com.ftxeven.aircore.gui.SessionKeys;
import com.ftxeven.aircore.gui.render.GuiFlags;
import com.ftxeven.aircore.model.NamedLocation;
import com.ftxeven.aircore.model.TeleportType;
import com.ftxeven.aircore.module.teleport.Teleport;
import com.ftxeven.aircore.module.teleport.TeleportMessages;
import com.ftxeven.aircore.permission.Permissions;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.Optional;

public final class WarpCommand extends TeleportCommand {

    private static final String LANG = "teleport.warps.";

    public WarpCommand(Context ctx) {
        super(ctx, "warp", othersAndAllAccess("warp"));
    }

    @Override
    public Arity arity(CommandSender sender) {
        return Arity.between(0, access().canTargetOthers(sender) ? 2 : 1);
    }

    @Override
    public void execute(Invocation invocation) {
        CommandSender sender = invocation.sender();
        String name = invocation.arg(0);

        if (name == null) {
            browse(sender);
            return;
        }

        NamedLocation warp = teleport().warps().find(name).orElse(null);

        if (warp == null) {
            services().notices().send(sender, TeleportMessages.warpNotFound(name));
            return;
        }

        String world = warp.position().world();

        if (configs().teleport().warpDisabledWorlds().contains(world)
                && !sender.hasPermission(Permissions.Bypass.teleportDisabledWorlds("warp"))) {
            feedback().send(sender, LANG + "errors.blocked-world", Map.of("world", world));
            return;
        }

        targets().resolveLive(sender, invocation.arg(1), access(), target -> {
            switch (target) {
                case LiveTarget.Single single -> {
                    if (single.self()) {
                        warpSelf(invocation, single.player(), warp);
                    } else {
                        travel(invocation, single.player(), warp);
                    }
                }
                case LiveTarget.Online online -> moveEveryone(invocation, online.players(),
                        mover -> Optional.of(Teleport.to(mover, warp.position(), TeleportType.WARP)),
                        TeleportMessages.Move.WARP, TeleportMessages.details(warp), LANG + "cancelled");
            }
        });
    }

    private void browse(CommandSender sender) {
        if (sender instanceof Player player && screens().open(player,
                new Screen(GuiIds.WARPS, Map.of(), Map.of(), GuiFlags.forWarp(player, teleport(), null)))) {
            return;
        }

        teleportMessages().warpList(sender, teleport().accessibleWarps(sender));
    }

    private void warpSelf(Invocation invocation, Player player, NamedLocation warp) {
        if (services().notices().report(player, teleport().checkWarp(player, warp))) {
            return;
        }

        screens().confirm(player,
                new Screen(GuiIds.CONFIRM_WARP, Map.of(SessionKeys.ID, warp.key()),
                        TeleportMessages.details(warp),
                        GuiFlags.forWarp(player, teleport(), warp)),
                () -> travel(invocation, player, warp));
    }

    private void travel(Invocation invocation, Player mover, NamedLocation warp) {
        move(invocation, mover, Teleport.to(mover, warp.position(), TeleportType.WARP),
                TeleportMessages.Move.WARP, TeleportMessages.details(warp),
                LANG + "teleported.self", LANG + "cancelled");
    }
}