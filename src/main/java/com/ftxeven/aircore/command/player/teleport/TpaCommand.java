package com.ftxeven.aircore.command.player.teleport;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.command.Screens;
import com.ftxeven.aircore.core.command.argument.Targets.Access;
import com.ftxeven.aircore.core.command.argument.Targets.LiveTarget;
import com.ftxeven.aircore.core.gui.GuiSession;
import com.ftxeven.aircore.gui.GuiIds;
import com.ftxeven.aircore.gui.render.GuiFlags;
import com.ftxeven.aircore.model.TeleportType;
import com.ftxeven.aircore.module.teleport.TeleportRequests;
import com.ftxeven.aircore.service.Outcome;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public final class TpaCommand extends BaseCommand {

    private static final String LANG = "teleport.tpa.confirmation.";

    private final boolean summons;

    private TpaCommand(Context ctx, String key, Access access, boolean summons) {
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

    private void ask(Invocation invocation, Player target) {
        Player sender = invocation.player();
        UUID uuid = target.getUniqueId();
        TeleportType type = summons ? TeleportType.TPAHERE : TeleportType.TPA;
        TeleportRequests requests = requests();
        String lang = LANG + (summons ? "here." : "to.");

        Map<String, String> placeholders = feedback().targetPlaceholders(uuid);
        services().names().cached(target).writeTo(placeholders, "player");

        screens().confirm(sender,
                requests.confirms(sender),
                new Screens.Request(key(), uuid, timeout(), lang + "request", lang + "expired"),
                new Screens.Screen(summons ? GuiIds.CONFIRM_TPAHERE : GuiIds.CONFIRM_TPA,
                        Map.of(GuiSession.ATTR_TARGET, uuid),
                        placeholders,
                        GuiFlags.builder(sender).online(uuid).build()),
                () -> refusal(sender, requests.check(sender, target)),
                () -> finish(invocation, requests.send(sender, target, type)));
    }

    private void askEveryone(Invocation invocation) {
        Player anchor = invocation.player();
        TeleportRequests requests = requests();

        if (services().notices().report(anchor, requests.checkHereToAll(anchor))) {
            return;
        }

        screens().confirm(anchor,
                requests.confirms(anchor),
                new Screens.Request(key() + "-all", Boolean.TRUE, timeout(),
                        LANG + "here.request-all", LANG + "here.expired-all"),
                new Screens.Screen(GuiIds.CONFIRM_TPAHERE_ALL, Map.of(), Map.of(),
                        GuiFlags.builder(anchor).online().build()),
                Optional::empty,
                () -> finish(invocation, requests.sendHereToAll(anchor)));
    }

    private Optional<Runnable> refusal(Player sender, Outcome<?> outcome) {
        return outcome.ok()
                ? Optional.empty()
                : Optional.of(() -> services().notices().report(sender, outcome));
    }

    private void finish(Invocation invocation, Outcome<?> outcome) {
        if (!services().notices().report(invocation.sender(), outcome)) {
            completeCooldown(invocation);
        }
    }

    private TeleportRequests requests() {
        return modules().teleport().requests();
    }

    private int timeout() {
        return configs().teleport().requests().confirmationTimeout();
    }
}