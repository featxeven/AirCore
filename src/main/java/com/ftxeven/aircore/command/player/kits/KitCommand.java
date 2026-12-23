package com.ftxeven.aircore.command.player.kits;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.command.Screens.Screen;
import com.ftxeven.aircore.core.command.argument.Targets.LiveTarget;
import com.ftxeven.aircore.gui.GuiIds;
import com.ftxeven.aircore.gui.render.GuiFlags;
import com.ftxeven.aircore.model.Kit;
import com.ftxeven.aircore.module.kits.KitClaimHandler;
import com.ftxeven.aircore.module.kits.KitClaimMessages;
import com.ftxeven.aircore.module.kits.KitsModule;
import com.ftxeven.aircore.service.Eligibility;
import com.ftxeven.aircore.util.Scheduler;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Map;
import java.util.Optional;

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

        Optional<Kit> found = kits().find(name);

        if (found.isEmpty()) {
            feedback().send(sender, "kits.errors.not-found", Map.of("name", escapeUserInput(name)));
            return;
        }

        Kit kit = found.get();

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

        feedback().sendList(sender, "kits.list", "kits", visible, kit -> {
            boolean available = !(sender instanceof Player viewer) || kits().isAvailable(viewer, kit);

            return feedback().text("kits.list." + (available ? "entry-available" : "entry-unavailable"))
                    .replace("%name%", kit.name());
        });
    }

    private void claim(Invocation invocation,
                       Player player,
                       Kit kit) {
        boolean confirmable = screens().enabled(GuiIds.CONFIRM_KIT);

        switch (kits().checkSelfClaim(player, kit, confirmable)) {
            case KitsModule.SelfClaimAttempt.Eligible ignored -> {
                var verdict = kits().claim(player, kit);

                if (KitClaimMessages.applySelfVerdict(player, kit, verdict, configs(), messenger())) {
                    completeCooldown(invocation);
                }
            }
            case KitsModule.SelfClaimAttempt.Denied(var denial) -> denial.send(player, configs(), messenger());
            case KitsModule.SelfClaimAttempt.NeedsConfirmation ignored -> screens().open(player, new Screen(
                    GuiIds.CONFIRM_KIT,
                    Map.of("id", kit.name()),
                    KitClaimMessages.claimedPlaceholders(kit),
                    GuiFlags.forKit(player, kits(), kit)
            ));
        }
    }

    private void give(Invocation invocation,
                      Player recipient,
                      Kit kit) {
        CommandSender sender = invocation.sender();

        Scheduler.runEntity(recipient, () -> {
            KitClaimHandler.Verdict verdict = kits().give(recipient, kit);

            if (KitClaimMessages.target(recipient, kit, verdict, services().players())
                    instanceof Eligibility.Denied denial) {
                denial.send(sender, configs(), messenger());
                return;
            }

            completeCooldown(invocation);
            feedback().announce(sender, recipient.getUniqueId(), false, true,
                    "kits.claim.self", "kits.claim.other", "kits.claim.by",
                    KitClaimMessages.claimedPlaceholders(kit));
            noticeDropped(recipient, verdict);
        });
    }

    private void giveAll(Invocation invocation,
                         List<Player> players,
                         Kit kit) {
        CommandSender sender = invocation.sender();

        eachLive(players, player -> {
            KitClaimHandler.Verdict verdict = kits().give(player, kit);

            if (verdict instanceof KitClaimHandler.Verdict.Claimed
                    || verdict instanceof KitClaimHandler.Verdict.Dropped) {
                feedback().notifyTarget(sender, player.getUniqueId(), configs().lang().get("kits.claim.by"),
                        KitClaimMessages.claimedPlaceholders(kit));
                noticeDropped(player, verdict);
            }
        });

        completeCooldown(invocation);
        feedback().send(sender, "kits.claim.all", Map.of("name", kit.name()));
    }

    private void noticeDropped(Player player,
                               KitClaimHandler.Verdict verdict) {
        if (verdict instanceof KitClaimHandler.Verdict.Dropped) {
            feedback().send(player, "kits.dropped");
        }
    }

    private KitsModule kits() {
        return modules().kits();
    }
}