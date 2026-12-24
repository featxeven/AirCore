package com.ftxeven.aircore.command.player.teleport;

import com.ftxeven.aircore.core.command.argument.Targets.LiveTarget;
import com.ftxeven.aircore.model.TeleportType;
import com.ftxeven.aircore.module.teleport.Teleport;
import com.ftxeven.aircore.module.teleport.TeleportMessages;
import com.ftxeven.aircore.module.teleport.TeleportModule;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Map;

public final class SpawnCommand extends TeleportCommand {

    private static final String LANG = "teleport.spawn.";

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
                        mover -> teleport().spawnFor(mover)
                                .map(spawn -> Teleport.to(mover, spawn.position(), TeleportType.SPAWN)),
                        TeleportMessages.Move.SPAWN, Map.of(), LANG + "cancelled");
            }
        });
    }

    private void one(Invocation invocation, Player mover) {
        TeleportModule.Spawn spawn = teleport().spawnFor(mover).orElse(null);

        if (spawn == null) {
            services().notices().send(invocation.sender(), TeleportMessages.spawnNotSet());
            return;
        }

        boolean grouped = spawn.group() != null;
        Map<String, String> details = grouped ? Map.of("group", spawn.group()) : Map.of();

        move(invocation, mover, Teleport.to(mover, spawn.position(), TeleportType.SPAWN),
                TeleportMessages.Move.SPAWN, details,
                LANG + (grouped ? "teleported.group" : "teleported.self"), LANG + "cancelled");
    }
}