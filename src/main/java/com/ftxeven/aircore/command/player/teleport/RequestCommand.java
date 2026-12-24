package com.ftxeven.aircore.command.player.teleport;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.core.command.argument.Targets.LiveTarget;
import com.ftxeven.aircore.module.teleport.TeleportMessages;
import com.ftxeven.aircore.module.teleport.TeleportRequests;
import com.ftxeven.aircore.module.teleport.TeleportRequests.Request;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.UUID;

public final class RequestCommand extends BaseCommand {

    private enum Reply {
        ACCEPT("tpaccept", TeleportMessages.Answer.ACCEPTED),
        DENY("tpdeny", TeleportMessages.Answer.DENIED),
        CANCEL("tpcancel", TeleportMessages.Answer.CANCELLED);

        private final String commandKey;
        private final TeleportMessages.Answer answer;

        Reply(String commandKey, TeleportMessages.Answer answer) {
            this.commandKey = commandKey;
            this.answer = answer;
        }
    }

    private final Reply reply;

    private RequestCommand(Context ctx, Reply reply) {
        super(ctx, reply.commandKey, allAccess(reply.commandKey));
        this.reply = reply;
    }

    public static RequestCommand accept(Context ctx) {
        return new RequestCommand(ctx, Reply.ACCEPT);
    }

    public static RequestCommand deny(Context ctx) {
        return new RequestCommand(ctx, Reply.DENY);
    }

    public static RequestCommand cancel(Context ctx) {
        return new RequestCommand(ctx, Reply.CANCEL);
    }

    @Override
    public boolean playerOnly() {
        return true;
    }

    @Override
    public Arity arity(CommandSender sender) {
        return Arity.between(0, 1);
    }

    @Override
    public void execute(Invocation invocation) {
        Player player = invocation.player();
        String typed = invocation.arg(0);

        if (typed == null) {
            UUID self = player.getUniqueId();
            List<Request> pending = reply == Reply.CANCEL ? requests().outgoing(self) : requests().incoming(self);

            if (pending.isEmpty()) {
                services().notices().send(player, TeleportMessages.noRequests());
                return;
            }

            Request newest = pending.getFirst();
            answerOne(invocation, reply == Reply.CANCEL ? newest.target() : newest.sender());
            return;
        }

        targets().resolveLive(player, typed, access(), target -> {
            switch (target) {
                case LiveTarget.Single single -> answerOne(invocation, single.player().getUniqueId());
                case LiveTarget.Online ignored -> answerAll(invocation);
            }
        });
    }

    private void answerOne(Invocation invocation, UUID other) {
        Player player = invocation.player();
        UUID self = player.getUniqueId();
        Request request = (reply == Reply.CANCEL
                ? requests().take(other, self)
                : requests().take(self, other)).orElse(null);

        if (request == null) {
            TeleportMessages messages = modules().teleport().messages();
            services().notices().send(player,
                    reply == Reply.CANCEL ? messages.noRequestTo(other) : messages.noRequestFrom(other));
            return;
        }

        if (reply == Reply.ACCEPT && services().notices().report(player, requests().accept(request))) {
            return;
        }

        completeCooldown(invocation);
        modules().teleport().messages().answered(player, other, reply.answer);
    }

    private void answerAll(Invocation invocation) {
        Player player = invocation.player();
        UUID self = player.getUniqueId();
        List<Request> pending = reply == Reply.CANCEL
                ? requests().takeOutgoing(self)
                : requests().takeIncoming(self);

        if (pending.isEmpty()) {
            services().notices().send(player, TeleportMessages.noRequests());
            return;
        }

        completeCooldown(invocation);

        if (reply == Reply.ACCEPT) {
            pending = pending.stream()
                    .filter(request -> !services().notices().report(player, requests().accept(request)))
                    .toList();
        }

        modules().teleport().messages().answeredAll(player, pending, reply.answer);
    }

    private TeleportRequests requests() {
        return modules().teleport().requests();
    }
}