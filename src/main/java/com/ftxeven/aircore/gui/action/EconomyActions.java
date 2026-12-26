package com.ftxeven.aircore.gui.action;

import com.ftxeven.aircore.command.player.PlayerLookup;
import com.ftxeven.aircore.core.gui.GuiSession;
import com.ftxeven.aircore.core.gui.action.ActionContext;
import com.ftxeven.aircore.core.gui.action.Actions;
import com.ftxeven.aircore.gui.GuiIds;
import com.ftxeven.aircore.gui.PluginGuiManager;
import com.ftxeven.aircore.gui.SessionKeys;
import com.ftxeven.aircore.gui.action.ConfirmGates.Check;
import com.ftxeven.aircore.gui.screen.HoldingScreen;
import com.ftxeven.aircore.module.ModuleManager;
import com.ftxeven.aircore.module.economy.EconomyModule;
import com.ftxeven.aircore.module.economy.Payments;
import com.ftxeven.aircore.module.economy.Sales;
import com.ftxeven.aircore.service.Denial;
import com.ftxeven.aircore.service.Outcome;
import com.ftxeven.aircore.service.ServiceManager;
import com.ftxeven.aircore.service.holding.HoldingKind;
import com.ftxeven.aircore.core.util.Scheduler;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.OptionalDouble;
import java.util.UUID;

final class EconomyActions {

    private static final String SELL_COMMAND_KEY = "sell";
    private static final String PAY_COMMAND_KEY = "pay";

    private final ServiceManager services;
    private final ModuleManager modules;
    private final PlayerLookup players;

    EconomyActions(PluginGuiManager guis, PlayerLookup players) {
        this.services = guis.services();
        this.modules = guis.modules();
        this.players = players;
    }

    void register(Actions actions, ConfirmGates gates) {
        gates.register(actions, "pay", this::pay, this::checkPay);
        gates.register(actions, "sell",
                (context, args) -> sell(context, false),
                (context, args) -> checkSell(context, false));
        gates.register(actions, "sell_all",
                (context, args) -> sell(context, true),
                (context, args) -> checkSell(context, true));
    }

    private void pay(ActionContext context, String raw) {
        Map<String, String> args = GuiActions.args(context, raw);
        Player sender = context.viewer();
        UUID target = payee(context, args);

        if (target == null) {
            String name = args.get("target");

            if (name != null) {
                services.notices().send(sender,
                        new Denial("errors.access.player-not-found", Map.of("player", name)));
            } else {
                GuiActions.missing(context, "'target:<player>'");
            }
            return;
        }

        OptionalDouble amount = amount(context, args);

        if (amount.isEmpty()) {
            services.notices().send(sender, Denial.INVALID_AMOUNT);
            return;
        }

        EconomyModule economy = modules.economy();
        double value = amount.getAsDouble();
        String[] typed = {GuiActions.targetName(context, args), args.getOrDefault("amount", String.valueOf(value))};

        Scheduler.continueOn(sender, economy.balances().prepare(sender.getUniqueId(), target), (ignored, error) -> {
            if (error != null) {
                services.notices().send(sender, new Denial("errors.database"));
                return;
            }

            if (!services.notices().report(sender, economy.payments().pay(sender, target, value))) {
                services.commandCooldowns().start(PAY_COMMAND_KEY, sender, typed);
            }
        });
    }

    private Check checkPay(ActionContext context, Map<String, String> args) {
        OptionalDouble amount = amount(context, args);

        if (amount.isEmpty()) {
            return Check.deny(Denial.INVALID_AMOUNT);
        }

        UUID target = payee(context, args);

        if (target == null) {
            return Check.SKIP;
        }

        Player sender = context.viewer();
        Payments payments = modules.economy().payments();
        double value = amount.getAsDouble();

        if (!payments.check(sender, target, value).ok() || !payments.confirms(sender)) {
            return Check.SKIP;
        }

        return Check.ask(GuiIds.CONFIRM_PAY,
                Map.of(GuiSession.ATTR_TARGET, target, SessionKeys.PAY_AMOUNT, value));
    }

    private @Nullable UUID payee(ActionContext context, Map<String, String> args) {
        String name = args.get("target");

        return name == null
                ? context.session().target()
                : players.online(name).map(Player::getUniqueId).orElse(null);
    }

    private OptionalDouble amount(ActionContext context, Map<String, String> args) {
        String written = args.get("amount");

        if (written != null) {
            return modules.economy().formatter().parse(written);
        }

        Double amount = context.session().attribute(SessionKeys.PAY_AMOUNT, Double.class);
        return amount != null ? OptionalDouble.of(amount) : OptionalDouble.empty();
    }

    private void sell(ActionContext context, boolean all) {
        Player player = context.viewer();
        ItemStack[] held = HoldingScreen.held(services.holding(), player, HoldingKind.SELL);
        ItemStack[] items = offered(player, held, all);
        Outcome<Sales.Sale> outcome = modules.economy().sales().sell(player, items);

        if (!(outcome instanceof Outcome.Ok<Sales.Sale>(Sales.Sale sale))) {
            services.notices().report(player, outcome);
            return;
        }

        boolean[] gone = sale.sold();
        ItemStack[] kept = new ItemStack[held.length];

        for (int i = 0; i < held.length; i++) {
            kept[i] = gone[i] ? null : items[i];
        }

        services.holding().store(player.getUniqueId(), HoldingKind.SELL, kept);

        // whatever follows the held items came from the viewer's own storage
        for (int i = held.length; i < items.length; i++) {
            if (gone[i]) {
                player.getInventory().setItem(i - held.length, null);
            }
        }

        services.commandCooldowns().start(SELL_COMMAND_KEY, player, new String[0]);
    }

    private Check checkSell(ActionContext context, boolean all) {
        Player player = context.viewer();
        ItemStack[] held = HoldingScreen.held(services.holding(), player, HoldingKind.SELL);
        Outcome<Sales.Sale> sale = modules.economy().sales().preview(player, offered(player, held, all));

        return sale instanceof Outcome.Denied<Sales.Sale> denied
                ? Check.deny(denied.denial())
                : Check.ask(all ? GuiIds.CONFIRM_SELL_ALL : GuiIds.CONFIRM_SELL);
    }

    private static ItemStack[] offered(Player player, ItemStack[] held, boolean all) {
        return all ? HoldingScreen.combined(held, HoldingScreen.ownedStorage(player)) : held;
    }
}