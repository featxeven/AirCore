package com.ftxeven.aircore.command.player.teleport;

import com.ftxeven.aircore.core.command.argument.Targets.Access;
import com.ftxeven.aircore.core.command.argument.Targets.LiveTarget;
import com.ftxeven.aircore.model.Position;
import com.ftxeven.aircore.model.TeleportType;
import com.ftxeven.aircore.module.teleport.Teleport;
import com.ftxeven.aircore.module.teleport.TeleportMessages;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;
import java.util.function.Consumer;

public final class TpCommand extends TeleportCommand {

    private enum Mode {
        TO,
        HERE,
        OFFLINE
    }

    private final Mode mode;

    private TpCommand(Context ctx, String key, Access access, Mode mode) {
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
        boolean named = args.length > 1;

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
                        moveEveryone(invocation, movers,
                                mover -> Optional.of(
                                        Teleport.toPlayer(mover, anchor.getUniqueId(), TeleportType.TPHERE)),
                                TeleportMessages.Move.HERE, teleportMessages().destination(anchor),
                                "teleport.tp.cancelled"));
            }
        });
    }

    private void goToOffline(Invocation invocation) {
        Player mover = invocation.player();

        withPlayer(mover, invocation.args()[0], access(), (target, profile) -> {
            Player online = Bukkit.getPlayer(target.uuid());

            if (online != null) {
                travel(invocation, TeleportType.TPOFFLINE, mover, online);
                return;
            }

            Position last = profile.lastLocation();

            if (last == null) {
                services().notices().send(mover, teleportMessages().noLastKnown(target.uuid()));
                return;
            }

            teleport().teleport(teleportMessages()
                    .toLastKnown(Teleport.to(mover, last, TeleportType.TPOFFLINE), target.uuid())
                    .then(() -> completeCooldown(invocation)));
        });
    }

    private void travel(Invocation invocation, TeleportType type, Player mover, Player destination) {
        boolean here = isSelf(invocation.sender(), destination.getUniqueId());

        move(invocation, mover, Teleport.toPlayer(mover, destination.getUniqueId(), type),
                here ? TeleportMessages.Move.HERE : TeleportMessages.Move.TO_PLAYER,
                teleportMessages().destination(destination),
                "teleport.tp.self", "teleport.tp.cancelled");
    }

    private void withOnline(CommandSender sender, @Nullable String typed, Access access, Consumer<Player> action) {
        targets().resolveLive(sender, typed, access, target -> {
            if (target instanceof LiveTarget.Single single) {
                action.accept(single.player());
            }
        });
    }
}