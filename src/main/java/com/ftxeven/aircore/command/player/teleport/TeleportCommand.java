package com.ftxeven.aircore.command.player.teleport;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.core.command.argument.Targets.Access;
import com.ftxeven.aircore.model.Position;
import com.ftxeven.aircore.model.TeleportType;
import com.ftxeven.aircore.module.StoredLocations;
import com.ftxeven.aircore.module.teleport.DestinationSource;
import com.ftxeven.aircore.module.teleport.TeleportMessages;
import com.ftxeven.aircore.module.teleport.TeleportModule;
import com.ftxeven.aircore.util.Scheduler;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

// the shared half of every command that moves players: countdown, cancellation and what is said on arrival
abstract class TeleportCommand extends BaseCommand {

    protected TeleportCommand(Context ctx,
                              String key,
                              Access access) {
        super(ctx, key, access);
    }

    protected final TeleportModule teleport() {
        return modules().teleport();
    }

    // Trips

    protected static Trip toSpot(TeleportType type,
                                 Location spot,
                                 String cancelledKey,
                                 Map<String, String> placeholders) {
        return new Trip(type, () -> DestinationSource.fixed(spot.clone()), spot.getWorld(), null,
                cancelledKey, placeholders);
    }

    // the anchor's world is read on its own thread
    protected final void toPlayer(TeleportType type,
                                  Player anchor,
                                  Consumer<Trip> action) {
        UUID uuid = anchor.getUniqueId();
        Map<String, String> placeholders = feedback().targetPlaceholders(uuid);

        Scheduler.runEntity(anchor, () -> action.accept(new Trip(type, () -> DestinationSource.ofPlayer(uuid),
                anchor.getWorld(), uuid, "teleport.tp.cancelled", placeholders)));
    }

    // the stored position as a location, after telling the sender when its world is gone
    protected final Optional<Location> locate(CommandSender sender,
                                              Position position) {
        return switch (StoredLocations.resolve(position)) {
            case StoredLocations.Resolution.Ready(Location location) -> Optional.of(location);
            case StoredLocations.Resolution.WorldMissing(String world) -> {
                feedback().send(sender, "errors.general.world-not-found", Map.of("world", world));
                yield Optional.empty();
            }
        };
    }

    // Moving

    // one mover, whose countdown talks to the sender
    protected final void begin(CommandSender sender,
                               Player mover,
                               Trip trip,
                               Runnable onArrive) {
        start(sender, mover, sender, trip, onArrive);
    }

    // one mover to a spot. '<lang>other' goes to the sender and '<lang>by' to the mover when they differ
    protected final void move(Invocation invocation,
                              Player mover,
                              Trip trip,
                              String selfKey,
                              String lang) {
        CommandSender sender = invocation.sender();
        UUID uuid = mover.getUniqueId();

        begin(sender, mover, trip, () -> {
            completeCooldown(invocation);
            Map<String, String> placeholders = new LinkedHashMap<>(trip.placeholders());
            services().players().formatDisplayName(placeholders, "player", uuid);
            feedback().announce(sender, uuid, isSelf(sender, uuid), true,
                    selfKey, lang + "other", lang + "by", placeholders);
        });
    }

    // each sees their own countdown and learns on arrival who moved them. A mover without a trip stays put
    protected final void moveEveryone(Invocation invocation,
                                      Collection<Player> movers,
                                      Function<Player, Optional<Trip>> trips,
                                      String byKey,
                                      String allKey,
                                      Map<String, String> placeholders) {
        CommandSender sender = invocation.sender();
        completeCooldown(invocation);

        movers.forEach(mover -> trips.apply(mover).ifPresent(trip -> start(sender, mover, mover, trip,
                () -> feedback().notifyTarget(sender, mover.getUniqueId(), byKey, trip.placeholders()))));
        feedback().send(sender, allKey, placeholders);
    }

    private void start(CommandSender sender,
                       Player mover,
                       CommandSender watcher,
                       Trip trip,
                       Runnable onArrive) {
        Scheduler.runEntity(mover, () -> teleport().teleportWithCountdown(mover, sender,
                trip.destination().get(), trip.type(),
                TeleportMessages.session(messenger(), configs(), services(), mover, watcher,
                        trip.world(), trip.anchor(), trip.cancelledKey(), trip.placeholders(), onArrive)));
    }

    // Types

    protected record Trip(TeleportType type,
                          Supplier<DestinationSource> destination,
                          World world,
                          @Nullable UUID anchor,
                          String cancelledKey,
                          Map<String, String> placeholders) {}
}