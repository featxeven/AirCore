package com.ftxeven.aircore.gui.action;

import com.ftxeven.aircore.command.player.PlayerLookup;
import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.core.gui.GuiSession;
import com.ftxeven.aircore.core.gui.action.ActionContext;
import com.ftxeven.aircore.core.gui.action.Actions;
import com.ftxeven.aircore.gui.GuiIds;
import com.ftxeven.aircore.gui.PluginGuiManager;
import com.ftxeven.aircore.gui.SessionKeys;
import com.ftxeven.aircore.gui.action.ConfirmGates.Check;
import com.ftxeven.aircore.gui.render.GuiPlaceholders;
import com.ftxeven.aircore.gui.screen.HoldingScreen;
import com.ftxeven.aircore.module.ModuleManager;
import com.ftxeven.aircore.module.economy.EconomyModule;
import com.ftxeven.aircore.module.economy.pay.PayHandler;
import com.ftxeven.aircore.module.economy.sell.SellHandler;
import com.ftxeven.aircore.service.Eligibility;
import com.ftxeven.aircore.service.ServiceManager;
import com.ftxeven.aircore.service.item.HoldingKind;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.UUID;

final class EconomyActions {

    private static final String SELL_COMMAND_KEY = "sell";

    private final ConfigManager configs;
    private final ServiceManager services;
    private final ModuleManager modules;
    private final PlayerLookup players;

    EconomyActions(PluginGuiManager guis, PlayerLookup players) {
        this.configs = guis.configs();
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

    // Pay

    private void pay(ActionContext context, String raw) {
        Map<String, String> args = GuiActions.args(context, raw);
        Player sender = context.viewer();
        UUID target = payee(context, args);

        if (target == null) {
            String name = args.get("target");

            if (name != null) {
                context.messenger().send(sender,
                        configs.lang().get("errors.access.player-not-found"), Map.of("player", name));
            } else {
                GuiActions.missing(context, "'target:<player>'");
            }

            return;
        }

        OptionalDouble amount = amount(context, args);

        if (amount.isEmpty()) {
            context.messenger().send(sender, configs.lang().get("errors.general.invalid-amount"));
            return;
        }

        EconomyModule economy = modules.economy();
        PayHandler pay = economy.pay();
        PayHandler.Verdict verdict = pay.pay(sender, target, amount.getAsDouble());

        PayHandler.respond(context.messenger(), configs, economy.formatter(), sender, target, verdict,
                services.players(), () -> { });
        pay.notifyIfAfk(sender, target, verdict);
    }

    private Check checkPay(ActionContext context, Map<String, String> args) {
        OptionalDouble amount = amount(context, args);

        if (amount.isEmpty()) {
            return Check.deny(new Eligibility.Denied("errors.general.invalid-amount"));
        }

        UUID target = payee(context, args);

        if (target == null) {
            return Check.SKIP;
        }

        Player sender = context.viewer();
        EconomyModule economy = modules.economy();
        double value = amount.getAsDouble();

        if (economy.pay().preview(sender, target, value).isPresent() || !economy.payConfirmationRequired(sender)) {
            return Check.SKIP;
        }

        return Check.ask(GuiIds.CONFIRM_PAY,
                Map.of(GuiSession.ATTR_TARGET, target, SessionKeys.PAY_AMOUNT, value));
    }

    // 'target:<online player>', or else the screen's target
    private @Nullable UUID payee(ActionContext context, Map<String, String> args) {
        String name = args.get("target");

        return name == null
                ? context.session().target()
                : players.online(name).map(Player::getUniqueId).orElse(null);
    }

    // 'amount:<value>', or else what the screen was opened with
    private OptionalDouble amount(ActionContext context, Map<String, String> args) {
        String written = args.get("amount");

        if (written != null) {
            return modules.economy().formatter().parse(written);
        }

        Double amount = context.session().attribute(SessionKeys.PAY_AMOUNT, Double.class);
        return amount != null ? OptionalDouble.of(amount) : OptionalDouble.empty();
    }

    // Sell

    private void sell(ActionContext context, boolean all) {
        Player player = context.viewer();
        ItemStack[] held = HoldingScreen.held(services.holding(), player, HoldingKind.SELL);
        ItemStack[] items = offered(player, held, all);
        SellHandler.BatchResult result = modules.economy().sell().sellBatch(player, items, skipInvalid());

        if (!(result.verdict() instanceof SellHandler.Verdict.Sold sold)) {
            denial(result.verdict()).send(player, configs, context.messenger());
            return;
        }

        boolean[] gone = result.sold();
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

        services.commandCooldowns().complete(SELL_COMMAND_KEY, player, new String[0]);

        Map<String, String> placeholders = new LinkedHashMap<>();
        GuiPlaceholders.formatSellAmount(placeholders, modules.economy().formatter(), "amount", "tax", sold);
        context.messenger().send(player, configs.lang().get("economy.sell.success"), placeholders);
    }

    private Check checkSell(ActionContext context, boolean all) {
        Player player = context.viewer();
        ItemStack[] held = HoldingScreen.held(services.holding(), player, HoldingKind.SELL);
        SellHandler.Verdict verdict = modules.economy().sell()
                .previewBatch(player, offered(player, held, all), skipInvalid());

        return verdict instanceof SellHandler.Verdict.Sold
                ? Check.ask(all ? GuiIds.CONFIRM_SELL_ALL : GuiIds.CONFIRM_SELL)
                : Check.deny(denial(verdict));
    }

    private static ItemStack[] offered(Player player, ItemStack[] held, boolean all) {
        return all ? HoldingScreen.combined(held, HoldingScreen.ownedStorage(player)) : held;
    }

    private boolean skipInvalid() {
        return configs.economy().gui().sell().skipInvalidItems();
    }

    private Eligibility.Denied denial(SellHandler.Verdict verdict) {
        return switch (verdict) {
            case SellHandler.Verdict.Nothing ignored -> new Eligibility.Denied("economy.sell.errors.nothing");
            case SellHandler.Verdict.Invalid ignored -> new Eligibility.Denied("economy.sell.errors.some-invalid");
            case SellHandler.Verdict.ExceedsMax(double limit) -> {
                Map<String, String> placeholders = new LinkedHashMap<>();
                modules.economy().formatter().formatInto(placeholders, "limit", limit);

                yield new Eligibility.Denied("economy.sell.errors.exceed-max", placeholders);
            }
            case SellHandler.Verdict.Sold ignored -> throw new IllegalStateException("Sold is not a denial");
        };
    }
}