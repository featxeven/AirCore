package com.ftxeven.aircore.command.player.teleport;

import com.ftxeven.aircore.core.command.argument.Targets.Access;
import com.ftxeven.aircore.core.command.argument.Targets.LiveTarget;
import com.ftxeven.aircore.model.Position;
import com.ftxeven.aircore.model.TeleportType;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.Consumer;

// "/tp [player] <destination>", "/tphere <player>" and "/tpoffline <player>"
public final class TpCommand extends TeleportCommand {

    private enum Mode {
        TO,
        HERE,
        OFFLINE
    }

    private final Mode mode;

    private TpCommand(Context ctx,
                      String key,
                      Access access,
                      Mode mode) {
        super(ctx, key, access);
        this.mode = mode;
    }

    public static TpCommand to(Context ctx) {
        return new TpCommand(ctx, "tp", othersAccess("tp"), Mode.TO);
    }

    public static TpCommand here(Context ctx) {
        return new TpCommand(ctx, "tphere", allAccess("tphere"), Mode.HERE);
    }

    public static TpCommand offline(Context ctx) {
        return new TpCommand(ctx, "tpoffline", Access.ANY_PLAYER, Mode.OFFLINE);
    }

    @Override
    public boolean playerOnly() {
        return mode != Mode.TO;
    }

    @Override
    public Arity arity(CommandSender sender) {
        return mode == Mode.TO ? arityWithTarget(sender, 1) : Arity.exactly(1);
    }

    @Override
    public void execute(Invocation invocation) {
        switch (mode) {
            case TO -> goTo(invocation);
            case HERE -> bringHere(invocation);
            case OFFLINE -> goToOffline(invocation);
        }
    }

    private void goTo(Invocation invocation) {
        CommandSender sender = invocation.sender();
        String[] args = invocation.args();
        boolean named = args.length > 1; // the first argument is who moves

        withOnline(sender, named ? args[0] : null, access(), mover ->
                withOnline(sender, args[named ? 1 : 0], Access.ANY_PLAYER,
                        destination -> travel(invocation, TeleportType.TP, mover, destination)));
    }

    private void bringHere(Invocation invocation) {
        Player anchor = invocation.player();

        targets().resolveLive(anchor, invocation.args()[0], access(), target -> {
            switch (target) {
                case LiveTarget.Single single ->
                        travel(invocation, TeleportType.TPHERE, single.player(), anchor);
                case LiveTarget.Online ignored -> requireOtherPlayersOnline(anchor).ifPresent(movers ->
                        toPlayer(TeleportType.TPHERE, anchor, trip -> moveEveryone(invocation, movers,
                                mover -> Optional.of(trip),
                                "teleport.tp.by.to-self", "teleport.tp.all", Map.of())));
            }
        });
    }

    // to the player when they are on, to where they logged out otherwise
    private void goToOffline(Invocation invocation) {
        Player mover = invocation.player();

        withPlayer(mover, invocation.args()[0], access(), (target, profile) -> {
            Player online = Bukkit.getPlayer(target.uuid());

            if (online != null) {
                travel(invocation, TeleportType.TPOFFLINE, mover, online);
                return;
            }

            Map<String, String> placeholders = new LinkedHashMap<>();
            services().players().formatDisplayName(placeholders, "target", profile);
            Position last = profile.lastLocation();

            if (last == null) {
                feedback().send(mover, "teleport.tpoffline.errors.no-location", placeholders);
                return;
            }

            locate(mover, last).ifPresent(spot -> begin(mover, mover,
                    toSpot(TeleportType.TPOFFLINE, spot, "teleport.tpoffline.cancelled", placeholders),
                    () -> {
                        completeCooldown(invocation);
                        feedback().send(mover, "teleport.tpoffline.success", placeholders);
                    }));
        });
    }

    private void withOnline(CommandSender sender,
                            @Nullable String typed,
                            Access access,
                            Consumer<Player> action) {
        targets().resolveLive(sender, typed, access, target -> {
            if (target instanceof LiveTarget.Single single) {
                action.accept(single.player());
            }
        });
    }

    private void travel(Invocation invocation,
                        TeleportType type,
                        Player mover,
                        Player destination) {
        toPlayer(type, destination, trip -> begin(invocation.sender(), mover, trip, () -> {
            completeCooldown(invocation);
            arrived(invocation.sender(), mover.getUniqueId(), destination.getUniqueId());
        }));
    }

    private void arrived(CommandSender sender,
                         UUID mover,
                         UUID destination) {
        Map<String, String> placeholders = feedback().targetPlaceholders(destination);

        if (isSelf(sender, mover)) {
            feedback().send(sender, "teleport.tp.self", placeholders);
            return;
        }

        services().players().formatDisplayName(placeholders, "player", mover);
        String direction = isSelf(sender, destination) ? "to-self" : "to-player";

        feedback().send(sender, "teleport.tp.other." + direction, placeholders);
        feedback().notifyTarget(sender, mover, "teleport.tp.by." + direction, placeholders);
    }
}