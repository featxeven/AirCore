package com.ftxeven.aircore.command.player.teleport;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.model.NamedLocation;
import com.ftxeven.aircore.module.Positions;
import com.ftxeven.aircore.module.teleport.TeleportMessages;
import com.ftxeven.aircore.module.teleport.TeleportModule;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.Optional;

// "/setwarp <name>" and "/deletewarp <name>"
public final class WarpEditCommand extends BaseCommand {

    private static final String LANG = "teleport.warps.";

    private final boolean deletes;

    private WarpEditCommand(Context ctx,
                            String key,
                            boolean deletes) {
        super(ctx, key);
        this.deletes = deletes;
    }

    public static WarpEditCommand set(Context ctx) {
        return new WarpEditCommand(ctx, "setwarp", false);
    }

    public static WarpEditCommand delete(Context ctx) {
        return new WarpEditCommand(ctx, "deletewarp", true);
    }

    @Override
    public boolean playerOnly() {
        return !deletes;
    }

    @Override
    public Arity arity(CommandSender sender) {
        return Arity.exactly(1);
    }

    @Override
    public void execute(Invocation invocation) {
        CommandSender sender = invocation.sender();
        TeleportModule teleport = modules().teleport();
        String name = invocation.args()[0];
        Optional<NamedLocation> existing = teleport.findWarp(name);

        if (deletes) {
            if (existing.isEmpty() || !teleport.deleteWarp(existing.get().key())) {
                feedback().send(sender, LANG + "errors.not-found", Map.of("name", escapeUserInput(name)));
                return;
            }

            completeCooldown(invocation);
            feedback().send(sender, LANG + "deleted", TeleportMessages.warpPlaceholders(existing.get()));
            return;
        }

        if (existing.isPresent()) {
            feedback().send(sender, LANG + "errors.already-exists",
                    TeleportMessages.warpPlaceholders(existing.get()));
            return;
        }

        Player player = invocation.player();
        teleport.saveWarp(name, Positions.of(player.getLocation()), player.getUniqueId());
        completeCooldown(invocation);
        feedback().send(player, LANG + "created", Map.of("name", escapeUserInput(name)));
    }
}