package com.ftxeven.aircore.command.player.teleport;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.command.Screens;
import com.ftxeven.aircore.core.command.argument.Targets.Access;
import com.ftxeven.aircore.core.command.argument.Targets.LiveTarget;
import com.ftxeven.aircore.gui.GuiIds;
import com.ftxeven.aircore.gui.render.GuiFlags;
import com.ftxeven.aircore.model.TeleportType;
import com.ftxeven.aircore.module.teleport.TeleportMessages;
import com.ftxeven.aircore.module.teleport.TeleportModule;
import com.ftxeven.aircore.util.TimeFormatter;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.*;

// "/tpa <player>" and "/tpahere <player|@a>"
public final class TpaCommand extends BaseCommand {

    private static final String LANG = "teleport.tpa.";

    private final boolean summons;

    private TpaCommand(Context ctx,
                       String key,
                       Access access,
                       boolean summons) {
        super(ctx, key, access);
        this.summons = summons;
    }

    public static TpaCommand to(Context ctx) {
        return new TpaCommand(ctx, "tpa", Access.ANY_PLAYER, false);
    }

    public static TpaCommand here(Context ctx) {
        return new TpaCommand(ctx, "tpahere", allAccess("tpahere"), true);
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
        targets().resolveLive(invocation.sender(), invocation.args()[0], access(), target -> {
            switch (target) {
                case LiveTarget.Single single -> ask(invocation, single.player());
                case LiveTarget.Online ignored -> askEveryone(invocation);
            }
        });
    }

    private void ask(Invocation invocation,
                     Player target) {
        Player sender = invocation.player();
        TeleportModule teleport = modules().teleport();
        UUID uuid = target.getUniqueId();

        // %player% for the chat confirmation, %target% for the GUI
        Map<String, String> placeholders = feedback().targetPlaceholders(uuid);
        services().players().formatDisplayName(placeholders, "player", uuid);

        String sent = LANG + (summons ? "here-sent-to" : "sent-to");
        String received = LANG + (summons ? "here-received-from" : "received-from");
        String confirmation = LANG + "confirmation." + (summons ? "here." : "to.");

        screens().confirm(sender,
                teleport.sendConfirmationRequired(sender),
                new Screens.Request(key(), uuid, timeout(),
                        confirmation + "request", confirmation + "expired"),
                new Screens.Screen(
                        summons ? GuiIds.CONFIRM_TPAHERE : GuiIds.CONFIRM_TPA,
                        Map.of("target", target.getName()),
                        placeholders,
                        GuiFlags.builder(sender).online(uuid).build()
                ),
                () -> teleport.previewRequest(sender, target).map(result ->
                        (Runnable) () -> TeleportMessages.notifySendResult(messenger(), configs(), services(),
                                teleport, sender, target, result, sent, received,
                                () -> completeCooldown(invocation))),
                () -> TeleportMessages.sendTeleportRequest(messenger(), configs(), services(), teleport,
                        sender, target, summons ? TeleportType.TPAHERE : TeleportType.TPA, sent, received,
                        () -> completeCooldown(invocation)));
    }

    private void askEveryone(Invocation invocation) {
        Player anchor = invocation.player();
        TeleportModule teleport = modules().teleport();
        OptionalDouble cooldown = teleport.previewRequestAll(anchor);

        if (cooldown.isPresent()) {
            feedback().send(anchor, LANG + "errors.cooldown-all", Map.of("timeout", TimeFormatter.duration(
                    cooldown.getAsDouble(), configs().main().formatting(), configs().lang())));
            return;
        }

        if (requireOtherPlayersOnline(anchor).isEmpty()) {
            return;
        }

        screens().confirm(anchor,
                teleport.sendConfirmationRequired(anchor),
                new Screens.Request(key() + "-all", Boolean.TRUE, timeout(),
                        LANG + "confirmation.here.request-all", LANG + "confirmation.here.expired-all"),
                new Screens.Screen(
                        GuiIds.CONFIRM_TPAHERE_ALL,
                        Map.of("target", invocation.args()[0]),
                        Map.of(),
                        GuiFlags.builder(anchor).online().build()
                ),
                Optional::empty,
                () -> requireOtherPlayersOnline(anchor).ifPresent(players -> {
                    completeCooldown(invocation);
                    TeleportMessages.sendTpahereToAll(messenger(), configs(), services(), teleport,
                            anchor, players, LANG + "here-received-from");
                }));
    }

    private int timeout() {
        return configs().teleport().requests().confirmationTimeout();
    }
}