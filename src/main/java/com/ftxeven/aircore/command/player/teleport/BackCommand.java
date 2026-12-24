package com.ftxeven.aircore.command.player.teleport;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.command.Screens.Screen;
import com.ftxeven.aircore.gui.GuiIds;
import com.ftxeven.aircore.gui.render.GuiFlags;
import com.ftxeven.aircore.model.Position;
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
        Position last = teleport.lastLocation(player.getUniqueId()).orElse(null);

        if (last == null) {
            services().notices().send(player, TeleportMessages.noBackLocation());
            return;
        }

        screens().confirm(player,
                new Screen(GuiIds.CONFIRM_BACK, Map.of(), TeleportMessages.details(last),
                        GuiFlags.forBack(player, teleport)),
                () -> services().notices().report(player,
                        teleport.back(player, () -> completeCooldown(invocation))));
    }
}