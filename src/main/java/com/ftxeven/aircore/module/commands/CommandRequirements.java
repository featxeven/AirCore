package com.ftxeven.aircore.module.commands;

import com.ftxeven.aircore.core.action.SenderScope;
import com.ftxeven.aircore.module.ModuleContext;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.Requirement;
import com.ftxeven.aircore.module.economy.Balances;
import com.ftxeven.aircore.module.economy.EconomyModule;
import com.ftxeven.aircore.service.item.ItemMatcher;
import com.ftxeven.aircore.core.util.ItemWithdrawal;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.OptionalDouble;
import java.util.concurrent.CompletableFuture;

// what a command asks for before it runs, checked top to bottom. Money and items are taken only once everything
// passes, and the console passes them without being charged
final class CommandRequirements {

    private final ModuleContext context;
    private final EconomyModule economy;
    private final CommandMessages messages;

    CommandRequirements(ModuleContext context,
                        EconomyModule economy,
                        CommandMessages messages) {
        this.context = context;
        this.economy = economy;
        this.messages = messages;
    }

    // what has to be known before 'take': the balance limits that depend on the sender's permissions
    CompletableFuture<Void> prepare(List<Requirement> requirements,
                                    CommandSender sender) {
        return sender instanceof Player player
                && requirements.stream().anyMatch(Requirement.Money.class::isInstance)
                ? economy.balances().prepare(player.getUniqueId())
                : CompletableFuture.completedFuture(null);
    }

    // on the sender's thread: true when everything passed and was taken, else they were told why
    boolean take(List<Requirement> requirements,
                 SenderScope scope) {
        Player player = scope.sender() instanceof Player found ? found : null;
        ItemWithdrawal.Plan items = null;
        Requirement.Money charge = null;
        double total = 0;

        for (Requirement requirement : requirements) {
            switch (requirement) {
                case Requirement.Conditions check -> {
                    if (!context.conditions().evaluate(check.conditions(), scope.placeholderResolver())) {
                        messages.unmet(scope, check.message());
                        return false;
                    }
                }
                case Requirement.Money cost when player != null -> {
                    OptionalDouble amount = amount(cost, scope);

                    if (amount.isEmpty()) {
                        return false;
                    }

                    charge = cost;
                    total += amount.getAsDouble();
                    Balances.Result affordable = economy.balances().checkWithdraw(player.getUniqueId(), total);

                    if (!affordable.ok()) {
                        messages.insufficient(scope, cost.message(), affordable.shortfall());
                        return false;
                    }
                }
                case Requirement.Items cost when player != null -> {
                    if (items == null) {
                        items = ItemWithdrawal.plan(player.getInventory());
                    }

                    if (!reserve(items, cost)) {
                        messages.unmet(scope, cost.message());
                        return false;
                    }
                }
                case Requirement.Money ignored -> {
                }
                case Requirement.Items ignored -> {
                }
            }
        }

        // money first: when the balance changed since it was checked, no item is taken
        if (charge != null) {
            Balances.Result paid = economy.balances().withdraw(player.getUniqueId(), total);

            if (!paid.ok()) {
                messages.insufficient(scope, charge.message(), paid.shortfall());
                return false;
            }
        }

        if (items != null) {
            items.commit();
        }

        return true;
    }

    // Internals

    private OptionalDouble amount(Requirement.Money cost,
                                  SenderScope scope) {
        String written = scope.resolve(cost.amount()).trim();
        OptionalDouble amount = economy.formatter().parse(written);

        if (amount.isEmpty()) {
            context.logger().warning("A 'money' requirement on " + scope.origin() + " resolved to '" + written
                    + "', which isn't an amount above 0");
            messages.invalidAmount(scope.sender());
        }

        return amount;
    }

    private boolean reserve(ItemWithdrawal.Plan plan,
                            Requirement.Items cost) {
        ItemMatcher matcher = context.services().matcher();

        return cost.items().stream()
                .allMatch(rule -> plan.reserve(stack -> matcher.matchesAll(stack, rule.match()), rule.amount()));
    }
}