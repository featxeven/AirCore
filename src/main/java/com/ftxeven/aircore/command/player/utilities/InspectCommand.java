package com.ftxeven.aircore.command.player.utilities;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.core.command.argument.Targets.Target;
import com.ftxeven.aircore.gui.GuiIds;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.service.inventory.InventoryKind;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

// "/invsee <player>" and "/endersee <player>"
public final class InspectCommand extends BaseCommand {

    private final InventoryKind kind;
    private final String guiId;

    private InspectCommand(Context ctx,
                           String key,
                           InventoryKind kind,
                           String guiId) {
        super(ctx, key);
        this.kind = kind;
        this.guiId = guiId;
    }

    public static InspectCommand invsee(Context ctx) {
        return new InspectCommand(ctx, "invsee", InventoryKind.MAIN, GuiIds.INVSEE_INVENTORY);
    }

    public static InspectCommand endersee(Context ctx) {
        return new InspectCommand(ctx, "endersee", InventoryKind.ENDER, GuiIds.INVSEE_ENDERCHEST);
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
        Player viewer = invocation.player();

        targets().resolve(viewer, invocation.args()[0], access(), target -> {
            if (!(target instanceof Target.Single single)) {
                return;
            }

            if (single.self()) {
                feedback().send(viewer, "utilities.inventory-view." + key() + ".errors.self");
                return;
            }

            String layout = screens().idIfEnabled(guiId);

            if (layout != null) {
                completeCooldown(invocation);
            }

            guis().openLiveInventory(viewer, single.uuid(), kind,
                    viewer.hasPermission(Permissions.Command.modify(key())), layout);
        });
    }
}