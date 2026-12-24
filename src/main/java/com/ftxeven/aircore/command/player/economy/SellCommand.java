package com.ftxeven.aircore.command.player.economy;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.command.Screens.Screen;
import com.ftxeven.aircore.gui.GuiIds;
import com.ftxeven.aircore.gui.render.GuiFlags;
import org.bukkit.entity.Player;

import java.util.Map;

public final class SellCommand extends BaseCommand {

    public SellCommand(Context ctx) {
        super(ctx, "sell");
    }

    @Override
    public boolean playerOnly() {
        return true;
    }

    @Override
    public void execute(Invocation invocation) {
        Player player = invocation.player();
        Screen menu = new Screen(GuiIds.SELL, Map.of(), Map.of(), GuiFlags.builder(player).build());

        if (screens().open(player, menu)) {
            return;
        }

        if (!services().notices().report(player, modules().economy().sales().sellHand(player))) {
            completeCooldown(invocation);
        }
    }
}