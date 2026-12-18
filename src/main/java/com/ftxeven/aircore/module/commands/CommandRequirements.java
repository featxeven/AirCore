package com.ftxeven.aircore.module.commands;

import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.core.condition.ConditionEvaluator;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.ItemRule;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.Requirement;
import com.ftxeven.aircore.module.economy.EconomyModule;
import com.ftxeven.aircore.module.economy.balance.BalanceLedger;
import com.ftxeven.aircore.service.item.ItemTaker;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;

// Checks the requirements of a command, top to bottom, and takes what they cost (money and items) only once all of
// them pass. Money and items are a player's: the console passes them without being charged
final class CommandRequirements {

    // what a sender is told when a requirement stops the command
    record Failure(List<String> message,
                   Map<String, String> placeholders) {}

    private static final CompletableFuture<Void> READY = CompletableFuture.completedFuture(null);

    private final ConfigManager configs;
    private final ConditionEvaluator conditions;
    private final EconomyModule economy;
    private final ItemTaker taker;
    private final Logger logger;

    CommandRequirements(ConfigManager configs,
                        ConditionEvaluator conditions,
                        EconomyModule economy,
                        ItemTaker taker,
                        Logger logger) {
        this.configs = configs;
        this.conditions = conditions;
        this.economy = economy;
        this.taker = taker;
        this.logger = logger;
    }

    // What has to be known before 'take': the balance bounds that depend on the sender's permissions
    CompletableFuture<Void> prepare(List<Requirement> requirements,
                                    CommandSender sender) {
        boolean charges = requirements.stream().anyMatch(Requirement.Money.class::isInstance);

        return charges && sender instanceof Player player
                ? economy.balances().prepareBypassFlags(player.getUniqueId())
                : READY;
    }

    // On the sender's thread, in one go: empty when everything passed and was taken, the first failure otherwise
    Optional<Failure> take(List<Requirement> requirements,
                           CommandActionContext context) {
        Tally tally = new Tally(context);

        for (Requirement requirement : requirements) {
            Failure failure = tally.check(requirement);

            if (failure != null) {
                return Optional.of(failure);
            }
        }

        return Optional.ofNullable(tally.settle());
    }

    // What the requirements of one run add up to so far
    private final class Tally {

        private final CommandActionContext context;
        private final @Nullable Player player;
        private @Nullable ItemTaker.Plan plan;
        private @Nullable Requirement.Money lastMoney;
        private double money;

        private Tally(CommandActionContext context) {
            this.context = context;
            this.player = context.sender() instanceof Player online ? online : null;
        }

        // nothing is changed here, so a failure leaves the sender as they were
        @Nullable Failure check(Requirement requirement) {
            return switch (requirement) {
                case Requirement.Conditions check -> conditions.evaluate(check.conditions(), context.placeholderResolver())
                        ? null
                        : failure(check.message(), Map.of());
                case Requirement.Money cost -> player == null ? null : money(player, cost);
                case Requirement.Items cost -> player == null ? null : items(player, cost);
            };
        }

        // charges the money first: when that can't be done (the balance changed since it was checked) no item is taken
        @Nullable Failure settle() {
            if (player == null) {
                return null;
            }

            if (money > 0) {
                BalanceLedger.Verdict charged = economy.balances().withdraw(player.getUniqueId(), money);

                if (!(charged instanceof BalanceLedger.Verdict.Success)) {
                    return insufficient(lastMoney, charged, money);
                }
            }

            if (plan != null) {
                taker.take(player, plan);
            }

            return null;
        }

        private @Nullable Failure money(Player player,
                                        Requirement.Money requirement) {
            String resolved = context.resolve(requirement.amount()).trim();
            OptionalDouble amount = economy.formatter().parse(resolved);

            if (amount.isEmpty() || amount.getAsDouble() <= 0) {
                logger.warning("A 'money' requirement on " + context.origin() + " resolved to '" + resolved
                        + "', which isn't an amount above 0 - it will not do anything until this is fixed");

                return new Failure(configs.lang().get("errors.general.invalid-amount"), Map.of());
            }

            double total = money + amount.getAsDouble();
            BalanceLedger.Verdict verdict = economy.balances().evaluateWithdraw(player.getUniqueId(), total);

            if (!(verdict instanceof BalanceLedger.Verdict.Success)) {
                return insufficient(requirement, verdict, total);
            }

            money = total;
            lastMoney = requirement;

            return null;
        }

        private @Nullable Failure items(Player player,
                                        Requirement.Items requirement) {
            if (plan == null) {
                plan = taker.plan(player);
            }

            for (ItemRule rule : requirement.items()) {
                if (!taker.reserve(plan, rule.match(), rule.amount())) {
                    return failure(requirement.message(), Map.of());
                }
            }

            return null;
        }

        // %amount% is what the sender is missing, as /pay shows it
        private Failure insufficient(Requirement.Money requirement,
                                     BalanceLedger.Verdict verdict,
                                     double total) {
            double missing = verdict instanceof BalanceLedger.Verdict.BelowMin below
                    ? below.min() - below.resultingBalance()
                    : total;
            Map<String, String> placeholders = new LinkedHashMap<>();

            economy.formatter().formatInto(placeholders, "amount", missing);

            return failure(
                    requirement.message() != null
                            ? requirement.message()
                            : configs.lang().get("economy.pay.errors.insufficient"),
                    placeholders);
        }

        private Failure failure(List<String> message,
                                Map<String, String> extra) {
            Map<String, String> placeholders = new LinkedHashMap<>(context.placeholders());

            placeholders.putAll(extra);

            return new Failure(message.stream().map(context::expand).toList(), placeholders);
        }
    }
}