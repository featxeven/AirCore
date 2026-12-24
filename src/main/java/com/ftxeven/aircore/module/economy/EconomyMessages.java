package com.ftxeven.aircore.module.economy;

import com.ftxeven.aircore.module.ModuleContext;
import com.ftxeven.aircore.service.Denial;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

// everything said about money
public final class EconomyMessages {

    private final ModuleContext context;
    private final AmountFormatter formatter;

    EconomyMessages(ModuleContext context,
                    AmountFormatter formatter) {
        this.context = context;
        this.formatter = formatter;
    }

    // Refusals

    public Denial insufficient(double missing) {
        return new Denial("economy.pay.errors.insufficient", amount("amount", missing));
    }

    // why an admin's change was refused
    public Denial limit(Balances.Result result) {
        boolean below = result.status() == Balances.Status.BELOW_MIN;

        return new Denial(
                below ? "economy.errors.below-min" : "economy.errors.above-max",
                amount(below ? "min" : "max", result.bound()));
    }

    Denial blockedBy(UUID target) {
        return new Denial("utilities.block.errors.blocked-by", context.named("player", target));
    }

    Denial paymentsDisabled(UUID target) {
        return new Denial("economy.pay.errors.disabled", context.named("target", target));
    }

    Denial belowPayMin(double min) {
        return new Denial("economy.pay.errors.below-min", amount("min", min));
    }

    Denial abovePayMax(double max) {
        return new Denial("economy.pay.errors.above-max", amount("max", max));
    }

    Denial recipientAtMax(UUID target,
                          double limit) {
        Map<String, String> placeholders = context.named("target", target);
        formatter.formatInto(placeholders, "limit", limit);

        return new Denial("economy.pay.errors.exceed-max", placeholders);
    }

    Denial sellOverMax(double limit) {
        return new Denial("economy.sell.errors.exceed-max", amount("limit", limit));
    }

    // Notices

    void paid(Player sender,
              UUID target,
              @Nullable Player recipient,
              double amount,
              double tax) {
        Map<String, String> sent = context.named("target", target);
        formatter.formatInto(sent, "amount", amount);
        formatter.formatTaxInto(sent, "tax", tax);
        context.send(sender, "economy.pay.sent", sent);

        if (recipient != null) {
            Map<String, String> received = context.named("player", sender);
            formatter.formatInto(received, "amount", amount);
            context.send(recipient, "economy.pay.received", received);
        }
    }

    void sold(Player player,
              Sales.Sale sale) {
        Map<String, String> placeholders = amount("amount", sale.amount());
        formatter.formatTaxInto(placeholders, "tax", sale.tax());
        context.send(player, "economy.sell.success", placeholders);
    }

    void offlinePayments(Player player,
                         double total) {
        context.send(player, "economy.pay.offline-notification", amount("amount", total));
    }

    private Map<String, String> amount(String key,
                                       double value) {
        Map<String, String> placeholders = new LinkedHashMap<>();
        formatter.formatInto(placeholders, key, value);

        return placeholders;
    }
}