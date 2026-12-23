package com.ftxeven.aircore.command.player.teleport;

import com.ftxeven.aircore.command.Screens.Screen;
import com.ftxeven.aircore.core.command.argument.Targets.LiveTarget;
import com.ftxeven.aircore.gui.GuiIds;
import com.ftxeven.aircore.gui.render.GuiFlags;
import com.ftxeven.aircore.model.NamedLocation;
import com.ftxeven.aircore.model.TeleportType;
import com.ftxeven.aircore.module.teleport.TeleportMessages;
import com.ftxeven.aircore.permission.Permissions;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class WarpCommand extends TeleportCommand {

    private static final String LANG = "teleport.warps.";
    private static final String TELEPORTED = LANG + "teleported.";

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

        Optional<NamedLocation> found = teleport().findWarp(name);

        if (found.isEmpty()) {
            feedback().send(sender, LANG + "errors.not-found", Map.of("name", escapeUserInput(name)));
            return;
        }

        NamedLocation warp = found.get();

        if (teleport().isWarpingDisabled(sender, warp.position().world())) {
            TeleportMessages.warpBlockedWorld(warp).send(sender, configs(), messenger());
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
                case LiveTarget.Online online -> locate(sender, warp.position()).ifPresent(spot -> {
                    Trip trip = trip(spot, warp);
                    moveEveryone(invocation, online.players(), mover -> Optional.of(trip),
                            TELEPORTED + "by", TELEPORTED + "all", trip.placeholders());
                });
            }
        });
    }

    private void browse(CommandSender sender) {
        if (sender instanceof Player player && screens().open(player,
                new Screen(GuiIds.WARPS, Map.of(), Map.of(), GuiFlags.forWarp(player, teleport(), null)))) {
            return;
        }

        List<NamedLocation> visible = teleport().findAllWarps().stream()
                .filter(warp -> Permissions.Access.hasWarp(sender, warp.key()))
                .toList();

        feedback().sendList(sender, LANG + "list", "warps", visible, warp ->
                feedback().text(LANG + "list.entry").replace("%name%", escapeUserInput(warp.key())));
    }

    // only warping yourself checks the warp's permission and asks first
    private void warpSelf(Invocation invocation,
                          Player player,
                          NamedLocation warp) {
        if (!Permissions.Access.hasWarp(player, warp.key())) {
            TeleportMessages.warpNoPermission(warp).send(player, configs(), messenger());
            return;
        }

        screens().confirm(player,
                new Screen(GuiIds.CONFIRM_WARP, Map.of("id", warp.key()),
                        TeleportMessages.warpPlaceholders(warp),
                        GuiFlags.forWarp(player, teleport(), warp)),
                () -> travel(invocation, player, warp));
    }

    private void travel(Invocation invocation,
                        Player mover,
                        NamedLocation warp) {
        locate(invocation.sender(), warp.position()).ifPresent(spot ->
                move(invocation, mover, trip(spot, warp), TELEPORTED + "self", TELEPORTED));
    }

    private static Trip trip(Location spot,
                             NamedLocation warp) {
        return toSpot(TeleportType.WARP, spot, LANG + "cancelled",
                Map.of("name", escapeUserInput(warp.key())));
    }
}