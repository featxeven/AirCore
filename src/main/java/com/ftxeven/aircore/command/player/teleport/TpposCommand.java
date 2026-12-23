package com.ftxeven.aircore.command.player.teleport;

import com.ftxeven.aircore.core.command.argument.Targets.LiveTarget;
import com.ftxeven.aircore.model.TeleportType;
import com.ftxeven.aircore.util.Scheduler;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.*;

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
                case LiveTarget.Single single -> {
                    Player mover = single.player();
                    Scheduler.runEntity(mover, () -> read(invocation, mover.getLocation())
                            .ifPresent(trip -> move(invocation, mover, trip, LANG + "self", LANG)));
                }
                // relative coordinates are read from the sender, so this one needs a player
                case LiveTarget.Online online -> feedback().requirePlayer(sender)
                        .flatMap(player -> read(invocation, player.getLocation()))
                        .ifPresent(trip -> moveEveryone(invocation, online.players(), mover -> Optional.of(trip),
                                LANG + "by", LANG + "all", trip.placeholders()));
            }
        });
    }

    // the typed coordinates relative to 'from', empty once the sender has been told they are wrong
    private Optional<Trip> read(Invocation invocation,
                                Location from) {
        String[] args = invocation.args();
        OptionalDouble x = coordinate(args[0], from.getX());
        OptionalDouble y = coordinate(args[1], from.getY());
        OptionalDouble z = coordinate(args[2], from.getZ());

        if (x.isEmpty() || y.isEmpty() || z.isEmpty()) {
            feedback().send(invocation.sender(), LANG + "errors.invalid-coords");
            return Optional.empty();
        }

        Location spot = new Location(from.getWorld(), x.getAsDouble(), y.getAsDouble(), z.getAsDouble(),
                from.getYaw(), from.getPitch());

        return Optional.of(toSpot(TeleportType.TPPOS, spot, LANG + "cancelled", Map.of(
                "x", format(spot.getX()),
                "y", format(spot.getY()),
                "z", format(spot.getZ())
        )));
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

    private static String format(double value) {
        return String.format(Locale.ROOT, "%.2f", value);
    }
}