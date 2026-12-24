package com.ftxeven.aircore.command.player.chat;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.core.command.argument.Targets.Access;
import com.ftxeven.aircore.core.command.argument.Targets.LiveTarget;
import com.ftxeven.aircore.core.message.Messenger;
import com.ftxeven.aircore.core.message.Messenger.Message;
import com.ftxeven.aircore.module.chat.DirectMessages;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.service.Outcome;
import com.ftxeven.aircore.service.text.PlayerText;
import net.kyori.adventure.text.Component;
import org.bukkit.command.CommandSender;

import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

// "/msg <player> <message>", "/reply <message>" and "/broadcast <message>"
public final class MessageCommand extends BaseCommand {

    private final int minArgs;
    private final boolean playerOnly;
    private final BiConsumer<MessageCommand, Invocation> delivery;

    private MessageCommand(Context ctx, String key, Access access, int minArgs, boolean playerOnly,
                           BiConsumer<MessageCommand, Invocation> delivery) {
        super(ctx, key, access);
        this.minArgs = minArgs;
        this.playerOnly = playerOnly;
        this.delivery = delivery;
    }

    public static MessageCommand msg(Context ctx) {
        Access access = new Access(null, Permissions.Command.all("msg"), null);
        return new MessageCommand(ctx, "msg", access, 2, false, MessageCommand::toPlayer);
    }

    public static MessageCommand reply(Context ctx) {
        return new MessageCommand(ctx, "reply", Access.ANY_PLAYER, 1, true, MessageCommand::toLast);
    }

    public static MessageCommand broadcast(Context ctx) {
        return new MessageCommand(ctx, "broadcast", Access.ANY_PLAYER, 1, false, MessageCommand::toServer);
    }

    @Override
    public boolean playerOnly() {
        return playerOnly;
    }

    @Override
    public Arity arity(CommandSender sender) {
        return Arity.atLeast(minArgs);
    }

    @Override
    public void execute(Invocation invocation) {
        delivery.accept(this, invocation);
    }

    private void toPlayer(Invocation invocation) {
        CommandSender sender = invocation.sender();
        String message = joinArgs(invocation.args(), 1);

        targets().resolveLive(sender, invocation.args()[0], access(), target -> {
            DirectMessages direct = modules().chat().direct();

            switch (target) {
                case LiveTarget.Single single ->
                        finish(invocation, direct.send(sender, single.player(), message));
                case LiveTarget.Online ignored -> {
                    if (requireOtherPlayersOnline(sender).isPresent()) {
                        finish(invocation, direct.sendToAll(sender, message));
                    }
                }
            }
        });
    }

    private void toLast(Invocation invocation) {
        finish(invocation, modules().chat().direct().reply(invocation.player(), joinArgs(invocation.args(), 0)));
    }

    private void toServer(Invocation invocation) {
        Component message = PlayerText.render(
                joinArgs(invocation.args(), 0),
                configs().main().formatting().messageFormat(),
                invocation.sender());
        List<String> template = configs().lang().get("chat.broadcast").stream()
                .map(line -> line.replace("%message%", "<message>"))
                .toList();

        messenger().broadcast(
                Message.of(template, Map.of()).inserting("message", message),
                Messenger.EVERYONE);
        completeCooldown(invocation);
    }

    private void finish(Invocation invocation, Outcome<?> outcome) {
        if (!services().notices().report(invocation.sender(), outcome)) {
            completeCooldown(invocation);
        }
    }
}