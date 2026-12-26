package com.ftxeven.aircore.command.player.teleport;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.core.command.argument.Targets.Access;
import com.ftxeven.aircore.module.teleport.Teleport;
import com.ftxeven.aircore.module.teleport.TeleportMessages;
import com.ftxeven.aircore.module.teleport.TeleportModule;
import com.ftxeven.aircore.core.util.Scheduler;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

abstract class TeleportCommand extends BaseCommand {

    protected TeleportCommand(Context ctx, String key, Access access) {
        super(ctx, key, access);
    }

    protected final TeleportModule teleport() {
        return modules().teleport();
    }

    protected final TeleportMessages teleportMessages() {
        return teleport().messages();
    }

    protected final void move(Invocation invocation, Player mover, Teleport trip, TeleportMessages.Move kind,
                              Map<String, String> details, String selfKey, String cancelledKey) {
        CommandSender sender = invocation.sender();
        boolean self = isSelf(sender, mover.getUniqueId());

        teleport().teleport(trip
                .by(sender)
                .with(details)
                .messages(self ? selfKey : null, cancelledKey)
                .then(() -> {
                    completeCooldown(invocation);

                    if (!self) {
                        teleportMessages().moved(sender, mover, kind, details);
                    }
                }));
    }

    protected final void moveEveryone(Invocation invocation, Collection<Player> movers,
                                      Function<Player, Optional<Teleport>> trips, TeleportMessages.Move kind,
                                      Map<String, String> details, String cancelledKey) {
        CommandSender sender = invocation.sender();
        completeCooldown(invocation);

        movers.forEach(mover -> Scheduler.runEntity(mover, () -> trips.apply(mover).ifPresent(trip ->
                teleport().teleport(trip
                        .by(sender)
                        .with(details)
                        .messages(null, cancelledKey)
                        .then(() -> teleportMessages().movedBy(sender, mover, kind, details))))));

        teleportMessages().movedAll(sender, kind, details);
    }
}