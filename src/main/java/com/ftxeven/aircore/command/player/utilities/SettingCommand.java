package com.ftxeven.aircore.command.player.utilities;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.config.MainConfig.RestrictedFeature;
import com.ftxeven.aircore.core.command.argument.Targets.Target;
import com.ftxeven.aircore.model.PlayerProfile;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

// gives a value to one player, everyone online or everyone stored
abstract class SettingCommand extends BaseCommand {

    protected SettingCommand(Context ctx,
                             String key) {
        super(ctx, key, fullAccess(key));
    }

    // what was asked for, empty once the sender has been told what is wrong
    protected abstract Optional<Change> read(Invocation invocation);

    @Override
    public final void execute(Invocation invocation) {
        CommandSender sender = invocation.sender();

        read(invocation).ifPresent(change -> targets().resolve(sender, change.typed(), access(), target ->
                runTarget(
                        sender,
                        target,
                        () -> completeCooldown(invocation),
                        single -> withProfile(sender, single.uuid(),
                                profile -> toOne(invocation, change, single, profile)),
                        player -> toLive(sender, change, player),
                        change.offline(),
                        new BulkSummary(change.lang() + ".online", change.lang() + ".all", change.summary())
                )));
    }

    private void toOne(Invocation invocation,
                       Change change,
                       Target.Single target,
                       PlayerProfile profile) {
        CommandSender sender = invocation.sender();

        targets().runOnOwner(target, online -> {
            Player player = online.orElse(null);

            if (change.restriction() != null
                    && blockedByWorldRestriction(sender, player, target.self(), change.restriction())) {
                return;
            }

            Edit edit = change.editor().edit(target.uuid(), player, profile);

            if (!edit.changes() && change.sameKey() != null) {
                feedback().refuse(sender, target.uuid(), target.self(), change.sameKey(), edit.placeholders());
                return;
            }

            if (!edit.commit().getAsBoolean()) {
                return;
            }

            completeCooldown(invocation);
            feedback().announce(sender, target.uuid(), target.self(), edit.changes(),
                    change.lang() + ".self", change.lang() + ".other", change.lang() + ".by",
                    edit.placeholders());
        });
    }

    private void toLive(CommandSender sender,
                        Change change,
                        Player player) {
        if (change.restriction() != null && isWorldRestrictedFor(sender, player, change.restriction())) {
            return;
        }

        UUID uuid = player.getUniqueId();
        Edit edit = change.editor().edit(uuid, player, services().profiles().peek(uuid).orElse(null));

        if (!edit.changes() && change.sameKey() != null) {
            return;
        }

        if (edit.commit().getAsBoolean() && edit.changes()) {
            feedback().notifyTarget(sender, uuid, change.lang() + ".by", edit.placeholders());
        }
    }

    // Types

    // '<lang>' holds .self, .other, .by, .online and .all. A 'sameKey' makes "already has it" an error
    protected record Change(@Nullable String typed,
                            String lang,
                            @Nullable RestrictedFeature restriction,
                            @Nullable String sameKey,
                            Map<String, String> summary,
                            Editor editor,
                            Consumer<UUID> offline) {}

    @FunctionalInterface
    protected interface Editor {
        // 'online' is null for a player who isn't on, 'stored' when a live player has no cached profile
        Edit edit(UUID uuid,
                  @Nullable Player online,
                  @Nullable PlayerProfile stored);
    }

    // 'commit' shows and stores the value, false when something else cancelled it
    protected record Edit(boolean changes,
                          BooleanSupplier commit,
                          Map<String, String> placeholders) {}
}