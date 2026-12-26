package com.ftxeven.aircore.command.player.economy;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.command.Screens;
import com.ftxeven.aircore.core.gui.GuiSession;
import com.ftxeven.aircore.core.message.Lines;
import com.ftxeven.aircore.gui.GuiIds;
import com.ftxeven.aircore.gui.SessionKeys;
import com.ftxeven.aircore.module.economy.EconomyModule;
import com.ftxeven.aircore.module.economy.Payments;
import com.ftxeven.aircore.service.Outcome;
import com.ftxeven.aircore.core.util.Scheduler;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.UUID;

public final class PayCommand extends BaseCommand {

    private static final String KEY = "pay";

    public PayCommand(Context ctx) {
        super(ctx, KEY);
    }

    @Override
    public boolean playerOnly() {
        return true;
    }

    @Override
    public Arity arity(CommandSender sender) {
        return Arity.exactly(2);
    }

    @Override
    public void execute(Invocation invocation) {
        Player payer = invocation.player();

        withPlayer(payer, invocation.args()[0], access(), (target, profile) -> {
            OptionalDouble amount = modules().economy().formatter().parse(invocation.args()[1]);

            if (amount.isEmpty()) {
                feedback().send(payer, "errors.general.invalid-amount");
                return;
            }

            prepare(invocation, target.uuid(), amount.getAsDouble());
        });
    }

    private void prepare(Invocation invocation, UUID target, double amount) {
        Player payer = invocation.player();

        Scheduler.continueOn(payer,
                modules().economy().balances().prepare(payer.getUniqueId(), target),
                (ignored, error) -> {
                    if (!payer.isOnline()) {
                        return;
                    }

                    if (error != null) {
                        feedback().send(payer, "errors.database");
                    } else {
                        confirm(invocation, target, amount);
                    }
                });
    }

    private void confirm(Invocation invocation, UUID target, double amount) {
        Player payer = invocation.player();
        EconomyModule economy = modules().economy();
        Payments payments = economy.payments();

        Map<String, String> placeholders = feedback().targetPlaceholders(target);
        economy.formatter().formatInto(placeholders, "amount", amount);
        economy.formatter().formatTaxInto(placeholders, "tax", configs().economy().taxOn(payer, amount));

        screens().confirm(payer,
                payments.confirms(payer),
                new Screens.Request(KEY, new Payment(target, amount),
                        configs().economy().pay().confirmationTimeout(),
                        "economy.pay.confirmation.request",
                        "economy.pay.confirmation.expired"),
                new Screens.Screen(GuiIds.CONFIRM_PAY,
                        Map.of(GuiSession.ATTR_TARGET, target, SessionKeys.PAY_AMOUNT, amount),
                        placeholders,
                        Lines.NO_FLAGS),
                () -> refusal(payer, payments.check(payer, target, amount)),
                () -> {
                    if (!services().notices().report(payer, payments.pay(payer, target, amount))) {
                        completeCooldown(invocation);
                    }
                });
    }

    private Optional<Runnable> refusal(Player payer, Outcome<?> outcome) {
        return outcome.ok()
                ? Optional.empty()
                : Optional.of(() -> services().notices().report(payer, outcome));
    }

    private record Payment(UUID target, double amount) {}
}