package com.ftxeven.aircore.command.player.utilities;

import com.ftxeven.aircore.command.BaseCommand;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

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
        return configs().afk().reason().enabled() ? Arity.ANY : Arity.NONE;
    }

    @Override
    public void execute(Invocation invocation) {
        Player player = invocation.player();
        String reason = joinArgs(invocation.args(), 0).strip();

        if (!services().notices().report(player, modules().afk().toggle(player, reason))) {
            completeCooldown(invocation);
        }
    }
}