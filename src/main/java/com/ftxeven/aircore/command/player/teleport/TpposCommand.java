package com.ftxeven.aircore.command.player.teleport;

import com.ftxeven.aircore.core.command.argument.Targets.LiveTarget;
import com.ftxeven.aircore.model.Position;
import com.ftxeven.aircore.model.TeleportType;
import com.ftxeven.aircore.module.teleport.Teleport;
import com.ftxeven.aircore.module.teleport.TeleportMessages;
import com.ftxeven.aircore.core.util.Scheduler;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;

public final class TpposCommand extends TeleportCommand {

    private static final String LANG = "teleport.tppos.";

    public TpposCommand(Context ctx) {
        super(ctx, "tppos", othersAndAllAccess("tppos"));
    }

    @Override
    public Arity arity(CommandSender sender) {
        return arityWithTarget(sender, 3);
    }

    @Override
    public void execute(Invocation invocation) {
        CommandSender sender = invocation.sender();

        targets().resolveLive(sender, invocation.arg(3), access(), target -> {
            switch (target) {
                case LiveTarget.Single single -> one(invocation, single.player());
                // relative coordinates are read from the sender, so this one needs a player
                case LiveTarget.Online online -> feedback().requirePlayer(sender)
                        .flatMap(player -> read(invocation, player.getLocation()))
                        .ifPresent(spot -> moveEveryone(invocation, online.players(),
                                mover -> Optional.of(Teleport.to(mover, spot, TeleportType.TPPOS)),
                                TeleportMessages.Move.POSITION, details(spot), LANG + "cancelled"));
            }
        });
    }

    private void one(Invocation invocation,
                     Player mover) {
        Scheduler.runEntity(mover, () -> read(invocation, mover.getLocation())
                .ifPresent(spot -> move(invocation, mover, Teleport.to(mover, spot, TeleportType.TPPOS),
                        TeleportMessages.Move.POSITION, details(spot),
                        LANG + "self", LANG + "cancelled")));
    }

    // the typed coordinates relative to 'from', empty once the sender has been told they are wrong
    private Optional<Location> read(Invocation invocation,
                                    Location from) {
        String[] args = invocation.args();
        OptionalDouble x = coordinate(args[0], from.getX());
        OptionalDouble y = coordinate(args[1], from.getY());
        OptionalDouble z = coordinate(args[2], from.getZ());

        if (x.isEmpty() || y.isEmpty() || z.isEmpty()) {
            services().notices().send(invocation.sender(), TeleportMessages.invalidCoordinates());
            return Optional.empty();
        }

        return Optional.of(new Location(from.getWorld(), x.getAsDouble(), y.getAsDouble(), z.getAsDouble(),
                from.getYaw(), from.getPitch()));
    }

    private static Map<String, String> details(Location spot) {
        return TeleportMessages.details(Position.of(spot));
    }

    private static OptionalDouble coordinate(String token,
                                             double current) {
        if (token.equals("~")) {
            return OptionalDouble.of(current);
        }

        boolean relative = token.startsWith("~");

        try {
            double value = Double.parseDouble(relative ? token.substring(1) : token);

            return Double.isFinite(value)
                    ? OptionalDouble.of(relative ? current + value : value)
                    : OptionalDouble.empty();
        } catch (NumberFormatException e) {
            return OptionalDouble.empty();
        }
    }
}