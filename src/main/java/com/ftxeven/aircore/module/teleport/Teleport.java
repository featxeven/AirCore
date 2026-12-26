package com.ftxeven.aircore.module.teleport;

import com.ftxeven.aircore.model.Position;
import com.ftxeven.aircore.model.TeleportType;
import com.ftxeven.aircore.service.Outcome;
import com.ftxeven.aircore.core.util.Scheduler;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

// one teleport being asked for: who, where to, and what is said about it. Hand it to TeleportModule
public final class Teleport {

    final Player mover;
    final TeleportType type;
    final Supplier<CompletableFuture<Outcome<Location>>> destination; // asked again after the countdown
    final Map<String, String> placeholders = new LinkedHashMap<>();
    CommandSender initiator;
    @Nullable String successKey;
    @Nullable String cancelledKey;
    Runnable onSuccess = () -> {};
    Runnable onQuit = () -> {};

    private Teleport(Player mover,
                     TeleportType type,
                     Supplier<CompletableFuture<Outcome<Location>>> destination) {
        this.mover = mover;
        this.initiator = mover;
        this.type = type;
        this.destination = destination;
    }

    // Destinations

    public static Teleport to(Player mover,
                              Location location,
                              TeleportType type) {
        Location fixed = location.clone();

        return new Teleport(mover, type, () -> CompletableFuture.completedFuture(Outcome.success(fixed.clone())));
    }

    // a stored position, whose world may not be loaded
    public static Teleport to(Player mover,
                              Position position,
                              TeleportType type) {
        return new Teleport(mover, type, () -> {
            Location location = position.toLocation();
            Outcome<Location> found = location != null
                    ? Outcome.success(location)
                    : Outcome.denied(TeleportMessages.worldNotFound(position.world()));

            return CompletableFuture.completedFuture(found);
        });
    }

    // wherever another player is by then
    public static Teleport toPlayer(Player mover,
                                    UUID anchor,
                                    TeleportType type) {
        return new Teleport(mover, type, () -> locate(anchor));
    }

    // Options

    // whoever asked, when it isn't the mover. They hear why it can't happen
    public Teleport by(CommandSender initiator) {
        this.initiator = initiator;
        return this;
    }

    public Teleport with(String key,
                         String value) {
        placeholders.put(key, value);
        return this;
    }

    public Teleport with(Map<String, String> values) {
        placeholders.putAll(values);
        return this;
    }

    // lang keys sent to the mover, either can be null
    public Teleport messages(@Nullable String success,
                             @Nullable String cancelled) {
        this.successKey = success;
        this.cancelledKey = cancelled;
        return this;
    }

    public Teleport then(Runnable onSuccess) {
        this.onSuccess = onSuccess;
        return this;
    }

    // the mover left during the countdown
    public Teleport onQuit(Runnable onQuit) {
        this.onQuit = onQuit;
        return this;
    }

    // Internals

    private static CompletableFuture<Outcome<Location>> locate(UUID uuid) {
        CompletableFuture<Outcome<Location>> found = new CompletableFuture<>();
        Runnable gone = () -> found.complete(Outcome.denied(TeleportMessages.destinationOffline()));
        Player player = Bukkit.getPlayer(uuid);

        if (player == null || Scheduler.runEntity(
                player, () -> found.complete(Outcome.success(player.getLocation())), gone) == null) {
            gone.run();
        }

        return found;
    }
}