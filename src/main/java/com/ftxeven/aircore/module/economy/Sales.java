package com.ftxeven.aircore.module.economy;

import com.ftxeven.aircore.module.economy.worth.WorthCalculator;
import com.ftxeven.aircore.service.Outcome;
import com.ftxeven.aircore.util.ItemStacks;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.OptionalDouble;

// players selling items to the server
public final class Sales {

    // 'sold' marks which of the offered items went
    public record Sale(double amount,
                       double tax,
                       int items,
                       boolean[] sold) {}

    private final EconomyConfig config;
    private final WorthCalculator worth;
    private final Balances balances;
    private final EconomyMessages messages;

    Sales(EconomyConfig config,
          WorthCalculator worth,
          Balances balances,
          EconomyMessages messages) {
        this.config = config;
        this.worth = worth;
        this.balances = balances;
        this.messages = messages;
    }

    // what these would bring in
    public Outcome<Sale> preview(Player player,
                                 ItemStack[] items) {
        return appraise(player, items, config.gui().sell().skipInvalidItems(), "economy.sell.errors.some-invalid");
    }

    // pays for them. The caller removes the ones 'sold' marks
    public Outcome<Sale> sell(Player player,
                              ItemStack[] items) {
        return complete(player, preview(player, items));
    }

    public Outcome<Sale> previewHand(Player player) {
        ItemStack[] held = {player.getInventory().getItemInMainHand()};

        return appraise(player, held, false, "economy.sell.errors.invalid");
    }

    public Outcome<Sale> sellHand(Player player) {
        Outcome<Sale> sale = complete(player, previewHand(player));

        if (sale.ok()) {
            player.getInventory().setItemInMainHand(null);
        }

        return sale;
    }

    // Internals

    private Outcome<Sale> appraise(Player player,
                                   ItemStack[] items,
                                   boolean skipInvalid,
                                   String invalidKey) {
        boolean[] sold = new boolean[items.length];
        double total = 0;
        int count = 0;

        for (int i = 0; i < items.length; i++) {
            if (ItemStacks.isEmpty(items[i])) {
                continue;
            }

            OptionalDouble value = worth.of(items[i]);

            if (value.isPresent()) {
                total += value.getAsDouble();
                count += items[i].getAmount();
                sold[i] = true;
            } else if (!skipInvalid) {
                return Outcome.denied(invalidKey);
            }
        }

        if (count == 0) {
            return Outcome.denied("economy.sell.errors.nothing");
        }

        double tax = config.taxOn(player, total);
        double amount = config.general().round(Math.max(0, total - tax));
        Balances.Result fits = balances.checkDeposit(player.getUniqueId(), amount);

        return fits.ok()
                ? Outcome.success(new Sale(amount, tax, count, sold))
                : Outcome.denied(messages.sellOverMax(fits.bound()));
    }

    private Outcome<Sale> complete(Player player,
                                   Outcome<Sale> checked) {
        if (!(checked instanceof Outcome.Ok<Sale>(Sale sale))) {
            return checked;
        }

        Balances.Result paid = balances.deposit(player.getUniqueId(), sale.amount());

        if (!paid.ok()) {
            return Outcome.denied(messages.sellOverMax(paid.bound()));
        }

        messages.sold(player, sale);

        return checked;
    }
}