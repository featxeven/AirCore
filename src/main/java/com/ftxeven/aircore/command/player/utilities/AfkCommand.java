package com.ftxeven.aircore.command.player.utilities;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.module.afk.AfkModule;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Map;

public final class AfkCommand extends BaseCommand {

    public AfkCommand(Context ctx) {
        super(ctx, "afk");
    }

    @Override
    public boolean playerOnly() {
        return true;
    }

    @Override
    public Arity arity(CommandSender sender) {
        return reasonEnabled() ? Arity.ANY : Arity.NONE;
    }

    @Override
    public void execute(Invocation invocation) {
        Player player = invocation.player();
        AfkModule afk = modules().afk();
        String typed = joinArgs(invocation.args(), 0).strip();
        String reason = !reasonEnabled() || typed.isEmpty() || afk.isAfk(player.getUniqueId()) ? null : typed;

        if (reason != null && !accepts(afk, player, reason)) {
            return;
        }

        if (afk.toggle(player, reason) instanceof AfkModule.ToggleResult.Restricted(String world)) {
            feedback().send(player, "errors.general.world-restricted", Map.of("world", world));
            return;
        }

        completeCooldown(invocation);
    }

    private boolean reasonEnabled() {
        return configs().afk().reason().enabled();
    }

    // tells the player why when the reason is rejected
    private boolean accepts(AfkModule afk,
                            Player player,
                            String reason) {
        return switch (afk.validateReason(player, reason)) {
            case AfkModule.ReasonVerdict.Accepted ignored -> true;
            case AfkModule.ReasonVerdict.TooLong(int length, int max) -> {
                feedback().send(player, "afk.errors.too-long",
                        Map.of("length", String.valueOf(length), "max", String.valueOf(max)));
                yield false;
            }
            case AfkModule.ReasonVerdict.Disallowed ignored -> {
                feedback().send(player, "afk.errors.profanity");
                yield false;
            }
        };
    }
}