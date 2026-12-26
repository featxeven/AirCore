package com.ftxeven.aircore.command.player.chat;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.core.command.argument.Targets.LiveTarget;
import com.ftxeven.aircore.module.chat.ChatMessages;
import com.ftxeven.aircore.core.util.Scheduler;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;

public final class ChannelCommand extends BaseCommand {

    private static final String KEY = "channel";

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
            modules().chat().messages().channels(sender);
        } else if (!configs().chat().channels().definitions().containsKey(channel)) {
            services().notices().send(sender, ChatMessages.channelNotFound(channel));
        } else {
            targets().resolveLive(sender, invocation.arg(1), access(), target -> {
                switch (target) {
                    case LiveTarget.Single single -> move(invocation, single.player(), channel);
                    case LiveTarget.Online online -> moveAll(invocation, online.players(), channel);
                }
            });
        }
    }

    private void move(Invocation invocation, Player player, String channel) {
        CommandSender sender = invocation.sender();

        Scheduler.runEntity(player, () -> {
            if (services().notices().report(sender,
                    modules().chat().channels().join(sender, player, channel))) {
                return;
            }

            completeCooldown(invocation);
            modules().chat().messages().switched(sender, player, channel);
        });
    }

    private void moveAll(Invocation invocation, List<Player> players, String channel) {
        CommandSender sender = invocation.sender();

        eachLive(players, player -> {
            if (modules().chat().channels().join(sender, player, channel).ok()) {
                modules().chat().messages().switchedBy(sender, player, channel);
            }
        });

        completeCooldown(invocation);
        modules().chat().messages().switchedAll(sender, channel);
    }
}