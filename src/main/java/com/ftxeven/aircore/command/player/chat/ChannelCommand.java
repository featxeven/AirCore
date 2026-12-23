package com.ftxeven.aircore.command.player.chat;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.core.command.argument.Targets.LiveTarget;
import com.ftxeven.aircore.module.chat.channel.ChannelMembership;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.util.Scheduler;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Map;

public final class ChannelCommand extends BaseCommand {

    private static final String KEY = "channel";
    private static final String LANG = "chat.channel.";

    public ChannelCommand(Context ctx) {
        super(ctx, KEY, othersAndAllAccess(KEY));
    }

    @Override
    public boolean enabled() {
        return super.enabled() && configs().chat().channels().enabled();
    }

    @Override
    public Arity arity(CommandSender sender) {
        return Arity.between(0, access().canTargetOthers(sender) ? 2 : 1);
    }

    @Override
    public void execute(Invocation invocation) {
        CommandSender sender = invocation.sender();
        String channel = invocation.arg(0);

        if (channel == null) {
            list(sender);
        } else if (!configs().chat().channels().definitions().containsKey(channel)) {
            feedback().send(sender, LANG + "errors.not-found", Map.of("channel", escapeUserInput(channel)));
        } else {
            targets().resolveLive(sender, invocation.arg(1), access(), target -> {
                switch (target) {
                    case LiveTarget.Single single -> move(invocation, single.player(), single.self(), channel);
                    case LiveTarget.Online online -> moveAll(invocation, online.players(), channel);
                }
            });
        }
    }

    private void list(CommandSender sender) {
        var channels = configs().chat().channels();

        feedback().sendList(sender, LANG + "list", "channels", channels.joinableBy(sender), key -> {
            String description = channels.definitions().get(key).description();

            return feedback().render(sender, LANG + "list.entry", Map.of(
                    "channel", key,
                    "description", description.isEmpty()
                            ? feedback().text(LANG + "list.no-description")
                            : description
            ));
        });
    }

    private void move(Invocation invocation,
                      Player player,
                      boolean self,
                      String channel) {
        CommandSender sender = invocation.sender();
        Map<String, String> placeholders = Map.of("channel", channel);

        if (self && !Permissions.Access.hasChannel(player, channel)) {
            feedback().send(sender, LANG + "errors.no-permission", placeholders);
            return;
        }

        Scheduler.runEntity(player, () -> {
            ChannelMembership membership = modules().chat().channelMembership();

            if (membership.current(player).equals(channel)) {
                feedback().refuse(sender, player.getUniqueId(), self, LANG + "errors.already-in", placeholders);
                return;
            }

            membership.switchTo(player, channel);
            completeCooldown(invocation);
            feedback().announce(sender, player.getUniqueId(), self, true,
                    LANG + "switched", LANG + "switched-for", LANG + "switched-by", placeholders);
        });
    }

    private void moveAll(Invocation invocation,
                         List<Player> players,
                         String channel) {
        CommandSender sender = invocation.sender();
        ChannelMembership membership = modules().chat().channelMembership();
        Map<String, String> placeholders = Map.of("channel", channel);

        eachLive(players, player -> {
            if (!membership.current(player).equals(channel)) {
                membership.switchTo(player, channel);
                feedback().notifyTarget(sender, player.getUniqueId(),
                        configs().lang().get(LANG + "switched-by"), placeholders);
            }
        });

        completeCooldown(invocation);
        feedback().send(sender, LANG + "switched-all", placeholders);
    }
}