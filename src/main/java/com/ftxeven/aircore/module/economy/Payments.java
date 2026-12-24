package com.ftxeven.aircore.module.economy;

import com.ftxeven.aircore.config.MainConfig;
import com.ftxeven.aircore.module.ModuleContext;
import com.ftxeven.aircore.module.afk.AfkConfig;
import com.ftxeven.aircore.module.afk.AfkModule;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.service.Outcome;
import com.ftxeven.aircore.service.player.BlockService;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.UUID;

// one player paying another
public final class Payments {

    private final ModuleContext context;
    private final EconomyConfig config;
    private final Balances balances;
    private final EconomyMessages messages;
    private final AfkModule afk;

    Payments(ModuleContext context,
             Balances balances,
             EconomyMessages messages,
             AfkModule afk) {
        this.context = context;
        this.config = context.configs().economy();
        this.balances = balances;
        this.messages = messages;
        this.afk = afk;
    }

    // why 'sender' can't pay 'target' that much
    public Outcome<Void> check(Player sender,
                               UUID target,
                               double amount) {
        EconomyConfig.Pay pay = config.pay();
        UUID from = sender.getUniqueId();

        if (!pay.allowSelfPay() && from.equals(target)) {
            return Outcome.denied("economy.pay.errors.self");
        }

        if (context.services().blocks().prevents(
                MainConfig.BlockAction.PAYMENTS, target, BlockService.Actor.of(sender))) {
            return Outcome.denied(messages.blockedBy(target));
        }

        if (amount < pay.minPayAmount()) {
            return Outcome.denied(messages.belowPayMin(pay.minPayAmount()));
        }

        if (pay.maxPayAmount() != -1 && amount > pay.maxPayAmount()) {
            return Outcome.denied(messages.abovePayMax(pay.maxPayAmount()));
        }

        if (!sender.hasPermission(Permissions.Bypass.PAY_TOGGLE) && !accepts(target)) {
            return Outcome.denied(messages.paymentsDisabled(target));
        }

        Balances.Result taken = balances.checkWithdraw(from, amount + config.taxOn(sender, amount));

        if (!taken.ok()) {
            return Outcome.denied(messages.insufficient(taken.shortfall()));
        }

        Balances.Result given = balances.checkDeposit(target, amount);

        return given.ok()
                ? Outcome.success()
                : Outcome.denied(messages.recipientAtMax(target, given.bound()));
    }

    // takes it, hands it over and tells both
    public Outcome<Void> pay(Player sender,
                             UUID target,
                             double amount) {
        Outcome<Void> allowed = check(sender, target, amount);

        if (!allowed.ok()) {
            return allowed;
        }

        UUID from = sender.getUniqueId();
        double tax = config.taxOn(sender, amount);
        Balances.Result taken = balances.withdraw(from, amount + tax);

        if (!taken.ok()) {
            return Outcome.denied(messages.insufficient(taken.shortfall()));
        }

        Balances.Result given = balances.deposit(target, amount);

        if (!given.ok()) {
            context.services().balances().add(from, amount + tax); // straight back, whatever the limits
            return Outcome.denied(messages.recipientAtMax(target, given.bound()));
        }

        Player recipient = Bukkit.getPlayer(target);

        if (recipient == null) {
            context.services().balances().addPending(target, amount);
        }

        messages.paid(sender, target, recipient, amount, tax);
        afk.notifyIfAfk(sender, target, AfkConfig.NotifyAction.PAYMENTS);

        return allowed;
    }

    // whether 'sender' confirms before a payment goes out
    public boolean confirms(Player sender) {
        return config.pay().requireConfirmation()
                && context.services().profiles().peek(sender.getUniqueId())
                .map(profile -> profile.toggles().payConfirm())
                .orElse(true);
    }

    private boolean accepts(UUID target) {
        return context.services().profiles().find(target)
                .map(profile -> profile.toggles().pay())
                .orElse(true);
    }
}