package com.ftxeven.aircore.command.player.kits;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.command.Screens.Screen;
import com.ftxeven.aircore.core.command.argument.Targets.LiveTarget;
import com.ftxeven.aircore.gui.GuiIds;
import com.ftxeven.aircore.gui.SessionKeys;
import com.ftxeven.aircore.gui.render.GuiFlags;
import com.ftxeven.aircore.model.Kit;
import com.ftxeven.aircore.module.kits.KitMessages;
import com.ftxeven.aircore.module.kits.KitsModule;
import com.ftxeven.aircore.service.Outcome;
import com.ftxeven.aircore.core.util.Scheduler;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Map;

public final class KitCommand extends BaseCommand {

    private static final String KEY = "kit";

    public KitCommand(Context ctx) {
        super(ctx, KEY, othersAndAllAccess(KEY));
    }

    @Override
    public Arity arity(CommandSender sender) {
        return Arity.between(0, access().canTargetOthers(sender) ? 2 : 1);
    }

    @Override
    public void execute(Invocation invocation) {
        CommandSender sender = invocation.sender();
        String name = invocation.arg(0);

        if (name == null) {
            browse(sender);
            return;
        }

        Kit kit = kits().find(name).orElse(null);

        if (kit == null) {
            services().notices().send(sender, KitMessages.notFound(name));
            return;
        }

        targets().resolveLive(sender, invocation.arg(1), access(), target -> {
            switch (target) {
                case LiveTarget.Single single -> {
                    if (single.self()) {
                        claim(invocation, single.player(), kit);
                    } else {
                        give(invocation, single.player(), kit);
                    }
                }
                case LiveTarget.Online online -> giveAll(invocation, online.players(), kit);
            }
        });
    }

    private void browse(CommandSender sender) {
        if (sender instanceof Player player && screens().open(player,
                new Screen(GuiIds.KITS, Map.of(), Map.of(), GuiFlags.forKit(player, kits(), null)))) {
            return;
        }

        List<Kit> visible = kits().findAll().stream()
                .filter(kit -> kits().canAccess(sender, kit))
                .toList();

        kits().messages().list(sender, visible,
                kit -> !(sender instanceof Player viewer) || kits().claimedUntil(viewer, kit).isEmpty());
    }

    private void claim(Invocation invocation, Player player, Kit kit) {
        if (services().notices().report(player, kits().check(player, kit))) {
            return;
        }

        if (screens().enabled(GuiIds.CONFIRM_KIT)) {
            screens().open(player, new Screen(GuiIds.CONFIRM_KIT,
                    Map.of(SessionKeys.ID, kit.name()),
                    KitMessages.placeholders(kit),
                    GuiFlags.forKit(player, kits(), kit)));
            return;
        }

        switch (kits().claim(player, kit)) {
            case Outcome.Ok<Boolean>(Boolean dropped) -> {
                completeCooldown(invocation);
                kits().messages().claimed(player, kit, dropped);
            }
            case Outcome.Denied<Boolean> denied -> services().notices().report(player, denied);
        }
    }

    private void give(Invocation invocation, Player recipient, Kit kit) {
        CommandSender sender = invocation.sender();

        Scheduler.runEntity(recipient, () -> {
            switch (kits().give(recipient, kit)) {
                case Outcome.Ok<Boolean>(Boolean dropped) -> {
                    completeCooldown(invocation);
                    kits().messages().given(sender, recipient, kit, dropped);
                }
                case Outcome.Denied<Boolean> denied -> services().notices().report(sender, denied);
            }
        });
    }

    private void giveAll(Invocation invocation, List<Player> players, Kit kit) {
        CommandSender sender = invocation.sender();

        eachLive(players, player -> {
            if (kits().give(player, kit) instanceof Outcome.Ok<Boolean>(Boolean dropped)) {
                kits().messages().received(sender, player, kit, dropped);
            }
        });

        completeCooldown(invocation);
        kits().messages().givenToAll(sender, kit);
    }

    private KitsModule kits() {
        return modules().kits();
    }
}