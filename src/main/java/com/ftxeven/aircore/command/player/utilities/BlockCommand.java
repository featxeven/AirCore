package com.ftxeven.aircore.command.player.utilities;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.core.command.argument.Targets.Target;
import com.ftxeven.aircore.permission.PermissionTiers;
import com.ftxeven.aircore.service.BlockService;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

// "/block <player>" and "/unblock <player>"
public final class BlockCommand extends BaseCommand {

    private final boolean unblocks;

    private BlockCommand(Context ctx,
                         String key,
                         boolean unblocks) {
        super(ctx, key);
        this.unblocks = unblocks;
    }

    public static BlockCommand block(Context ctx) {
        return new BlockCommand(ctx, "block", false);
    }

    public static BlockCommand unblock(Context ctx) {
        return new BlockCommand(ctx, "unblock", true);
    }

    @Override
    public boolean playerOnly() {
        return true;
    }

    @Override
    public Arity arity(CommandSender sender) {
        return Arity.exactly(1);
    }

    @Override
    public void execute(Invocation invocation) {
        Player player = invocation.player();
        UUID owner = player.getUniqueId();

        targets().resolve(player, invocation.args()[0], access(), target -> {
            if (!(target instanceof Target.Single single)) {
                return;
            }

            BlockService blocks = services().blocks();

            if (unblocks) {
                respond(invocation, single.uuid(), blocks.unblock(owner, single.uuid()));
            } else {
                blocks.block(owner, single.uuid(), player,
                        result -> respond(invocation, single.uuid(), result));
            }
        });
    }

    private void respond(Invocation invocation,
                         UUID target,
                         BlockService.Result result) {
        Player player = invocation.player();
        BlockService blocks = services().blocks();
        boolean changed = result == BlockService.Result.BLOCKED || result == BlockService.Result.UNBLOCKED;

        Map<String, String> placeholders = new LinkedHashMap<>();
        services().players().formatDisplayName(placeholders, "target", target);

        if (changed || result == BlockService.Result.LIMIT_REACHED) {
            placeholders.put("count", String.valueOf(blocks.countBlocked(player.getUniqueId())));
            placeholders.put("limit", PermissionTiers.display(blocks.maxBlocked(player), configs().lang()));
        }

        if (changed) {
            completeCooldown(invocation);
        }

        feedback().send(player, blocks.langKeyFor(result), placeholders);
    }
}