package com.ftxeven.aircore.command.player.teleport;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.core.command.argument.Targets.LiveTarget;
import com.ftxeven.aircore.module.teleport.TeleportMessages;
import com.ftxeven.aircore.module.teleport.TeleportModule.AcceptOutcome;
import com.ftxeven.aircore.module.teleport.request.TeleportRequestHandler;
import com.ftxeven.aircore.module.teleport.request.TeleportRequestHandler.PendingRequest;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.*;

// "/tpaccept", "/tpdeny" and "/tpcancel" [player|@a]: answering a request, or withdrawing one
public final class RequestCommand extends BaseCommand {

    private static final String LANG = "teleport.tpa.";

    private enum Reply {
        ACCEPT("tpaccept", "accepted", "player", "no-request-from"),
        DENY("tpdeny", "denied", "player", "no-request-from"),
        CANCEL("tpcancel", "cancelled", "target", "no-request-to");

        private final String commandKey;
        private final String lang;
        private final String placeholder;
        private final String missing;

        Reply(String commandKey,
              String lang,
              String placeholder,
              String missing) {
            this.commandKey = commandKey;
            this.lang = lang;
            this.placeholder = placeholder;
            this.missing = missing;
        }
    }

    private final Reply reply;

    private RequestCommand(Context ctx,
                           Reply reply) {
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
            Optional<UUID> latest = reply == Reply.CANCEL
                    ? requests().mostRecentOutgoing(self).map(PendingRequest::target)
                    : requests().mostRecentIncoming(self).map(PendingRequest::sender);

            latest.ifPresentOrElse(
                    other -> answerOne(invocation, other),
                    () -> feedback().send(player, LANG + "errors.no-requests"));
            return;
        }

        targets().resolveLive(player, typed, access(), target -> {
            switch (target) {
                case LiveTarget.Single single -> answerOne(invocation, single.player().getUniqueId());
                case LiveTarget.Online ignored -> answerAll(invocation);
            }
        });
    }

    private void answerOne(Invocation invocation,
                           UUID other) {
        Player player = invocation.player();

        if (answer(player, other)) {
            completeCooldown(invocation);
            feedback().send(player, LANG + reply.lang + ".by-you", named(other));
            tell(player, other);
        }
    }

    private void answerAll(Invocation invocation) {
        Player player = invocation.player();
        UUID self = player.getUniqueId();
        List<UUID> others = switch (reply) {
            case ACCEPT -> requests().incomingFor(self).stream().map(PendingRequest::sender).toList();
            case DENY -> requests().denyAll(self).stream().map(PendingRequest::sender).toList();
            case CANCEL -> requests().cancelAll(self).stream().map(PendingRequest::target).toList();
        };

        if (others.isEmpty()) {
            feedback().send(player, LANG + "errors.no-requests");
            return;
        }

        completeCooldown(invocation);

        for (UUID other : others) {
            // denying and cancelling are already done, accepting happens one by one
            if (reply != Reply.ACCEPT || accept(player, other)) {
                tell(player, other);
            }
        }

        feedback().send(player, LANG + reply.lang + ".all");
    }

    // false once the player has been told why it didn't go through
    private boolean answer(Player player,
                           UUID other) {
        UUID self = player.getUniqueId();

        return switch (reply) {
            case ACCEPT -> accept(player, other);
            case DENY -> requests().deny(self, other).isPresent() || missing(player, other);
            case CANCEL -> requests().cancel(self, other).isPresent() || missing(player, other);
        };
    }

    private boolean accept(Player player,
                           UUID from) {
        Optional<PendingRequest> pending = requests().get(player.getUniqueId(), from);

        if (pending.isEmpty()) {
            return missing(player, from);
        }

        var session = TeleportMessages.acceptSession(messenger(), configs(), services(),
                pending.get().travellerUuid(), pending.get().anchorUuid());

        return switch (modules().teleport().acceptRequest(player.getUniqueId(), from, session)) {
            case AcceptOutcome.NotFound() -> missing(player, from);
            case AcceptOutcome.MoverOffline(var request) -> {
                feedback().send(player, LANG + "errors.mover-offline", named(request.sender()));
                yield false;
            }
            case AcceptOutcome.Started ignored -> true;
        };
    }

    // always false, so a check can return it
    private boolean missing(Player player,
                            UUID other) {
        feedback().send(player, LANG + "errors." + reply.missing, named(other));
        return false;
    }

    private void tell(Player player,
                      UUID other) {
        feedback().notifyTarget(player, other, LANG + reply.lang + ".by-them", Map.of());
    }

    private Map<String, String> named(UUID other) {
        Map<String, String> placeholders = new LinkedHashMap<>();
        services().players().formatDisplayName(placeholders, reply.placeholder, other);
        return placeholders;
    }

    private TeleportRequestHandler requests() {
        return modules().teleport().requests();
    }
}