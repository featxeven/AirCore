package com.ftxeven.aircore.gui.action;

import com.ftxeven.aircore.command.player.PlayerLookup;
import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.core.gui.GuiSession;
import com.ftxeven.aircore.core.gui.action.ActionContext;
import com.ftxeven.aircore.core.gui.action.Actions;
import com.ftxeven.aircore.core.message.Messenger.Message;
import com.ftxeven.aircore.gui.GuiIds;
import com.ftxeven.aircore.gui.PluginGuiManager;
import com.ftxeven.aircore.gui.action.ConfirmGates.Check;
import com.ftxeven.aircore.gui.screen.HoldingScreen;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.service.Denial;
import com.ftxeven.aircore.service.ServiceManager;
import com.ftxeven.aircore.service.holding.HoldingKind;
import com.ftxeven.aircore.core.util.Scheduler;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

final class InventoryActions {

    private static final String DISPOSAL_COMMAND_KEY = "disposal";
    private static final String CLEAR_COMMAND_KEY = "clearinventory";
    private static final String CLEAR_OTHERS = Permissions.Command.others(CLEAR_COMMAND_KEY);
    private static final String CLEAR_ALL = Permissions.Command.all(CLEAR_COMMAND_KEY);
    private static final String CLEAR_LANG = "utilities.clear-inventory.";

    private final ConfigManager configs;
    private final ServiceManager services;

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
        gates.register(actions, "clear_inventory",
                (context, args) -> clear(context),
                (context, args) -> checkClear(context));
        gates.register(actions, "clear_inventory_all",
                (context, args) -> clearAll(context),
                (context, args) -> checkClearAll(context));
    }

    private void dispose(ActionContext context, boolean all) {
        Player player = context.viewer();
        int amount = disposable(player, all);

        if (amount <= 0) {
            services.notices().send(player, empty(all));
            return;
        }

        services.holding().clear(player.getUniqueId(), HoldingKind.DISPOSAL);

        if (all) {
            player.getInventory().setStorageContents(new ItemStack[HoldingScreen.ownedStorage(player).length]);
        }

        services.commandCooldowns().start(DISPOSAL_COMMAND_KEY, player, new String[0]);
        context.messenger().send(player, Message.of(
                configs.lang().get("utilities.disposal.success"),
                Map.of("amount", String.valueOf(amount))));
    }

    private Check checkDispose(ActionContext context, boolean all) {
        return disposable(context.viewer(), all) > 0
                ? Check.ask(all ? GuiIds.CONFIRM_DISPOSE_ALL : GuiIds.CONFIRM_DISPOSE)
                : Check.deny(empty(all));
    }

    private int disposable(Player player, boolean all) {
        int held = services.holding().count(player.getUniqueId(), HoldingKind.DISPOSAL);
        return all ? held + HoldingScreen.count(HoldingScreen.ownedStorage(player)) : held;
    }

    private static Denial empty(boolean all) {
        return new Denial(all ? "utilities.disposal.errors.empty-all" : "utilities.disposal.errors.empty");
    }

    private void clear(ActionContext context) {
        Player player = context.viewer();
        Denial refused = refusal(context);

        if (refused != null) {
            services.notices().send(player, refused);
            return;
        }

        UUID owner = GuiActions.owner(context);
        Player target = Bukkit.getPlayer(owner);
        boolean self = player.getUniqueId().equals(owner);

        Scheduler.runEntity(target, () -> {
            if (target.getInventory().isEmpty()) {
                services.notices().send(player, new Denial(
                        CLEAR_LANG + "errors.already-empty" + (self ? "" : "-for"), named("target", target)));
                return;
            }

            target.getInventory().clear();
            services.commandCooldowns().start(CLEAR_COMMAND_KEY, player, new String[0]);

            if (self) {
                send(context, player, "self", Map.of());
            } else {
                send(context, player, "other", named("target", target));
                send(context, target, "by", named("player", player));
            }
        });
    }

    private Check checkClear(ActionContext context) {
        Denial refused = refusal(context);

        return refused != null
                ? Check.deny(refused)
                : Check.ask(GuiIds.CONFIRM_CLEARINVENTORY,
                Map.of(GuiSession.ATTR_TARGET, GuiActions.owner(context)));
    }

    private void clearAll(ActionContext context) {
        Player player = context.viewer();

        if (!player.hasPermission(CLEAR_ALL)) {
            services.notices().send(player, noPermission(CLEAR_ALL));
            return;
        }

        for (Player target : Bukkit.getOnlinePlayers()) {
            Scheduler.runEntity(target, () -> {
                target.getInventory().clear();

                if (!target.equals(player)) {
                    send(context, target, "by", named("player", player));
                }
            });
        }

        services.commandCooldowns().start(CLEAR_COMMAND_KEY, player, new String[0]);
        send(context, player, "all", Map.of());
    }

    private Check checkClearAll(ActionContext context) {
        return context.viewer().hasPermission(CLEAR_ALL)
                ? Check.ask(GuiIds.CONFIRM_CLEARINVENTORY_ALL)
                : Check.deny(noPermission(CLEAR_ALL));
    }

    private @Nullable Denial refusal(ActionContext context) {
        if (GuiActions.isOwn(context)) {
            return null;
        }

        if (!context.viewer().hasPermission(CLEAR_OTHERS)) {
            return noPermission(CLEAR_OTHERS);
        }

        return Bukkit.getPlayer(GuiActions.owner(context)) != null
                ? null
                : new Denial("errors.access.player-not-found",
                Map.of("player", context.placeholders().getOrDefault("target_realname", "?")));
    }

    private void send(ActionContext context, Player to, String key, Map<String, String> placeholders) {
        context.messenger().send(to, Message.of(configs.lang().get(CLEAR_LANG + key), placeholders));
    }

    private Map<String, String> named(String key, Player who) {
        Map<String, String> placeholders = new LinkedHashMap<>();
        services.names().cached(who).writeTo(placeholders, key);
        return placeholders;
    }

    private static Denial noPermission(String permission) {
        return new Denial("errors.access.no-permission", Map.of("permission", permission));
    }
}