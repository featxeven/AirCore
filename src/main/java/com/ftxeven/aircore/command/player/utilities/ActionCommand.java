package com.ftxeven.aircore.command.player.utilities;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.command.Screens.Screen;
import com.ftxeven.aircore.core.command.argument.Targets.LiveTarget;
import com.ftxeven.aircore.core.gui.GuiSession;
import com.ftxeven.aircore.gui.render.GuiFlags;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class ActionCommand extends BaseCommand {

    private final PlayerAction action;

    public ActionCommand(Context ctx,
                         PlayerAction action) {
        super(ctx, action.commandKey(), othersAndAllAccess(action.commandKey()));
        this.action = action;
    }

    @Override
    public Arity arity(CommandSender sender) {
        return arityWithTarget(sender, 0);
    }

    @Override
    public void execute(Invocation invocation) {
        targets().resolveLive(invocation.sender(), invocation.arg(0), access(), target -> {
            switch (target) {
                case LiveTarget.Single single -> one(invocation, single.player(), single.self());
                case LiveTarget.Online online -> everyone(invocation, online.players());
            }
        });
    }

    private void one(Invocation invocation,
                     Player target,
                     boolean self) {
        CommandSender sender = invocation.sender();
        Runnable act = () -> action.run(feedback(), sender, target, self, () -> completeCooldown(invocation));
        PlayerAction.Confirmation confirmation = action.confirmation();

        if (confirmation == null || !(sender instanceof Player viewer) || !confirmation.needed().test(target)) {
            act.run();
            return;
        }

        UUID uuid = target.getUniqueId();
        screens().confirm(viewer,
                new Screen(
                        confirmation.one(),
                        Map.of(GuiSession.ATTR_TARGET, uuid),
                        feedback().targetPlaceholders(target),
                        GuiFlags.builder(viewer).online(uuid).self(uuid).build()
                ),
                act);
    }

    private void everyone(Invocation invocation,
                          List<Player> targets) {
        CommandSender sender = invocation.sender();
        Runnable act = () -> action.runAll(feedback(), sender, targets, () -> completeCooldown(invocation));
        PlayerAction.Confirmation confirmation = action.confirmation();

        if (confirmation != null && sender instanceof Player viewer) {
            screens().confirm(viewer,
                    new Screen(confirmation.all(), Map.of(), Map.of(), GuiFlags.builder(viewer).build()),
                    act);
        } else {
            act.run();
        }
    }
}