package com.ftxeven.aircore.command.player.teleport;

import com.ftxeven.aircore.core.command.argument.Targets.LiveTarget;
import com.ftxeven.aircore.model.Position;
import com.ftxeven.aircore.model.TeleportType;
import com.ftxeven.aircore.module.StoredLocations;
import com.ftxeven.aircore.module.teleport.TeleportModule;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.Optional;

public final class SpawnCommand extends TeleportCommand {

    private static final String LANG = "teleport.spawn.";
    private static final String TELEPORTED = LANG + "teleported.";

    public SpawnCommand(Context ctx) {
        super(ctx, "spawn", othersAndAllAccess("spawn"));
    }

    @Override
    public Arity arity(CommandSender sender) {
        return arityWithTarget(sender, 0);
    }

    @Override
    public void execute(Invocation invocation) {
        targets().resolveLive(invocation.sender(), invocation.arg(0), access(), target -> {
            switch (target) {
                case LiveTarget.Single single -> one(invocation, single.player());
                case LiveTarget.Online online -> moveEveryone(invocation, online.players(),
                        mover -> teleport().spawnPositionFor(mover).flatMap(spawn ->
                                StoredLocations.resolve(spawn.position())
                                        instanceof StoredLocations.Resolution.Ready(Location spot)
                                        ? Optional.of(trip(spot, Map.of()))
                                        : Optional.empty()),
                        TELEPORTED + "by", TELEPORTED + "all", Map.of());
            }
        });
    }

    private void one(Invocation invocation,
                     Player mover) {
        Optional<TeleportModule.SpawnResolution> found = teleport().spawnPositionFor(mover);

        if (found.isEmpty()) {
            feedback().send(invocation.sender(), LANG + "errors.not-set");
            return;
        }

        TeleportModule.SpawnResolution spawn = found.get();
        boolean grouped = spawn instanceof TeleportModule.SpawnResolution.Group;
        Map<String, String> placeholders =
                spawn instanceof TeleportModule.SpawnResolution.Group(String group, Position ignored)
                        ? Map.of("group", group)
                        : Map.of();

        locate(invocation.sender(), spawn.position()).ifPresent(spot -> move(invocation, mover,
                trip(spot, placeholders), TELEPORTED + (grouped ? "group" : "self"), TELEPORTED));
    }

    private static Trip trip(Location spot,
                             Map<String, String> placeholders) {
        return toSpot(TeleportType.SPAWN, spot, LANG + "cancelled", placeholders);
    }
}