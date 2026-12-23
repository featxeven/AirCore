package com.ftxeven.aircore.gui.action;

import com.ftxeven.aircore.command.player.PlayerLookup;
import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.core.gui.action.ActionContext;
import com.ftxeven.aircore.core.gui.action.Actions;
import com.ftxeven.aircore.gui.GuiIds;
import com.ftxeven.aircore.gui.PluginGuiManager;
import com.ftxeven.aircore.gui.action.ConfirmGates.Check;
import com.ftxeven.aircore.gui.screen.HoldingScreen;
import com.ftxeven.aircore.service.Eligibility;
import com.ftxeven.aircore.service.ServiceManager;
import com.ftxeven.aircore.service.item.HoldingKind;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.Map;

final class InventoryActions {

    private static final String DISPOSAL_COMMAND_KEY = "disposal";

    private final ConfigManager configs;
    private final ServiceManager services;

    // 'players' is unused until the clear actions are added
    InventoryActions(PluginGuiManager guis, PlayerLookup players) {
        this.configs = guis.configs();
        this.services = guis.services();
    }

    void register(Actions actions, ConfirmGates gates) {
        gates.register(actions, "dispose",
                (context, args) -> dispose(context, false),
                (context, args) -> checkDispose(context, false));
        gates.register(actions, "dispose_all",
                (context, args) -> dispose(context, true),
                (context, args) -> checkDispose(context, true));
    }

    private void dispose(ActionContext context, boolean all) {
        Player player = context.viewer();
        int amount = disposable(player, all);

        if (amount <= 0) {
            context.messenger().send(player, configs.lang().get(emptyKey(all)));
            return;
        }

        services.holding().clear(player.getUniqueId(), HoldingKind.DISPOSAL);

        if (all) {
            player.getInventory().setStorageContents(new ItemStack[HoldingScreen.ownedStorage(player).length]);
        }

        services.commandCooldowns().complete(DISPOSAL_COMMAND_KEY, player, new String[0]);
        context.messenger().send(player, configs.lang().get("utilities.disposal.success"),
                Map.of("amount", String.valueOf(amount)));
    }

    private Check checkDispose(ActionContext context, boolean all) {
        return disposable(context.viewer(), all) > 0
                ? Check.ask(all ? GuiIds.CONFIRM_DISPOSE_ALL : GuiIds.CONFIRM_DISPOSE)
                : Check.deny(new Eligibility.Denied(emptyKey(all)));
    }

    private int disposable(Player player, boolean all) {
        int held = services.holding().count(player.getUniqueId(), HoldingKind.DISPOSAL);
        return all ? held + HoldingScreen.count(HoldingScreen.ownedStorage(player)) : held;
    }

    private static String emptyKey(boolean all) {
        return all ? "utilities.disposal.errors.empty-all" : "utilities.disposal.errors.empty";
    }
}