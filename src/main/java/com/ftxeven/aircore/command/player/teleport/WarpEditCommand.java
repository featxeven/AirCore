package com.ftxeven.aircore.command.player.teleport;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.model.NamedLocation;
import com.ftxeven.aircore.model.Position;
import com.ftxeven.aircore.module.teleport.TeleportMessages;
import com.ftxeven.aircore.module.teleport.TeleportModule;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Optional;

public final class WarpEditCommand extends BaseCommand {

    private final boolean deletes;

    private WarpEditCommand(Context ctx, String key, boolean deletes) {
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
        Optional<NamedLocation> existing = teleport.warps().find(name);

        if (deletes) {
            if (existing.isEmpty() || !teleport.warps().delete(existing.get().key())) {
                services().notices().send(sender, TeleportMessages.warpNotFound(name));
                return;
            }

            completeCooldown(invocation);
            teleport.messages().warpDeleted(sender, existing.get().key());
            return;
        }

        if (existing.isPresent()) {
            services().notices().send(sender, TeleportMessages.warpExists(existing.get().key()));
            return;
        }

        Player player = invocation.player();
        teleport.warps().save(name, Position.of(player.getLocation()), player.getUniqueId());
        completeCooldown(invocation);
        teleport.messages().warpCreated(player, name);
    }
}