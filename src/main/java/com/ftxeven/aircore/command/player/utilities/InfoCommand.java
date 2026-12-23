package com.ftxeven.aircore.command.player.utilities;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.core.command.argument.Targets.Access;
import com.ftxeven.aircore.core.command.argument.Targets.LiveTarget;
import com.ftxeven.aircore.util.TimeFormatter;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

// "/ping [player]" and "/seen <player>"
public final class InfoCommand extends BaseCommand {

    private final boolean lastSeen;

    private InfoCommand(Context ctx,
                        String key,
                        Access access,
                        boolean lastSeen) {
        super(ctx, key, access);
        this.lastSeen = lastSeen;
    }

    public static InfoCommand ping(Context ctx) {
        return new InfoCommand(ctx, "ping", othersAccess("ping"), false);
    }

    public static InfoCommand seen(Context ctx) {
        return new InfoCommand(ctx, "seen", Access.ANY_PLAYER, true);
    }

    @Override
    public Arity arity(CommandSender sender) {
        return lastSeen ? Arity.exactly(1) : arityWithTarget(sender, 0);
    }

    @Override
    public void execute(Invocation invocation) {
        if (lastSeen) {
            showSeen(invocation);
        } else {
            showPing(invocation);
        }
    }

    private void showPing(Invocation invocation) {
        CommandSender sender = invocation.sender();

        targets().resolveLive(sender, invocation.arg(0), access(), target -> {
            if (target instanceof LiveTarget.Single single) {
                completeCooldown(invocation);

                Map<String, String> placeholders = single.self()
                        ? new LinkedHashMap<>()
                        : feedback().targetPlaceholders(single.player());
                placeholders.put("ping", String.valueOf(single.player().getPing()));
                feedback().send(sender, "utilities.ping." + (single.self() ? "self" : "other"), placeholders);
            }
        });
    }

    private void showSeen(Invocation invocation) {
        CommandSender sender = invocation.sender();

        withPlayer(sender, invocation.args()[0], access(), (target, profile) -> {
            completeCooldown(invocation);

            Map<String, String> placeholders = new LinkedHashMap<>();
            services().players().formatDisplayName(placeholders, "target", profile);

            if (Bukkit.getPlayer(target.uuid()) != null) {
                feedback().send(sender, "utilities.seen.online", placeholders);
                return;
            }

            Instant last = profile.lastSeenAt();
            placeholders.put("date", TimeFormatter.date(last, configs().main().formatting()));
            placeholders.put("time", TimeFormatter.time(last, configs().main().formatting()));
            placeholders.put("ago", TimeFormatter.duration(
                    Duration.between(last, Instant.now()), configs().main().formatting(), configs().lang()));
            feedback().send(sender, "utilities.seen.offline", placeholders);
        });
    }
}