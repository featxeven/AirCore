package com.ftxeven.aircore.command.player.utilities;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.core.command.CommandExecution;
import com.ftxeven.aircore.core.command.argument.Targets.LiveTarget;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.logging.Level;

// "/sudo <player|@a> <command>"
public final class SudoCommand extends BaseCommand {

    private static final String LANG = "utilities.sudo.";

    public SudoCommand(Context ctx) {
        super(ctx, "sudo", allAccess("sudo"));
    }

    @Override
    public Arity arity(CommandSender sender) {
        return Arity.atLeast(2);
    }

    @Override
    public void execute(Invocation invocation) {
        String command = joinArgs(invocation.args(), 1);

        targets().resolveLive(invocation.sender(), invocation.args()[0], access(), target -> {
            switch (target) {
                case LiveTarget.Single single -> {
                    run(single.player(), command);
                    report(invocation, "executed", feedback().targetPlaceholders(single.player()), command);
                }
                case LiveTarget.Online online -> {
                    online.players().forEach(player -> run(player, command));
                    report(invocation, "executed-all", new LinkedHashMap<>(), command);
                }
            }
        });
    }

    private void run(Player player,
                     String command) {
        CommandExecution.asPlayer(player, command).exceptionally(failure -> {
            Bukkit.getLogger().log(Level.WARNING,
                    "/sudo failed running '" + command + "' as " + player.getName(), failure);
            return null;
        });
    }

    private void report(Invocation invocation,
                        String result,
                        Map<String, String> placeholders,
                        String command) {
        placeholders.put("command", escapeUserInput(command));
        completeCooldown(invocation);
        feedback().send(invocation.sender(), LANG + result, placeholders);
    }
}