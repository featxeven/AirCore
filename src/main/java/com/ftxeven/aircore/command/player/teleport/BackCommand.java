package com.ftxeven.aircore.command.player.teleport;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.command.Screens.Screen;
import com.ftxeven.aircore.gui.GuiIds;
import com.ftxeven.aircore.gui.render.GuiFlags;
import com.ftxeven.aircore.module.teleport.TeleportMessages;
import com.ftxeven.aircore.module.teleport.TeleportModule;
import org.bukkit.entity.Player;

import java.util.Map;

public final class BackCommand extends BaseCommand {

    public BackCommand(Context ctx) {
        super(ctx, "back");
    }

    @Override
    public boolean playerOnly() {
        return true;
    }

    @Override
    public void execute(Invocation invocation) {
        Player player = invocation.player();
        TeleportModule teleport = modules().teleport();

        teleport.back().peek(player.getUniqueId()).ifPresentOrElse(
                last -> screens().confirm(player,
                        new Screen(GuiIds.CONFIRM_BACK, Map.of(), TeleportMessages.backPlaceholders(last),
                                GuiFlags.forBack(player, teleport)),
                        () -> teleport.teleportBack(player, () -> completeCooldown(invocation))),
                () -> TeleportMessages.backNoLocation().send(player, configs(), messenger()));
    }
}