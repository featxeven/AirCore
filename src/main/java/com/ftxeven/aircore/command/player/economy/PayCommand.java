package com.ftxeven.aircore.command.player.economy;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.command.Screens;
import com.ftxeven.aircore.core.gui.GuiSession;
import com.ftxeven.aircore.gui.GuiIds;
import com.ftxeven.aircore.gui.action.RequestAction;
import com.ftxeven.aircore.gui.render.GuiFlags;
import com.ftxeven.aircore.module.economy.EconomyModule;
import com.ftxeven.aircore.module.economy.pay.PayHandler;
import com.ftxeven.aircore.util.Scheduler;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Map;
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

    private void prepare(Invocation invocation,
                         UUID target,
                         double amount) {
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

    private void confirm(Invocation invocation,
                         UUID target,
                         double amount) {
        Player payer = invocation.player();
        EconomyModule economy = modules().economy();

        Map<String, String> placeholders = feedback().targetPlaceholders(target);
        economy.formatter().formatInto(placeholders, "amount", amount);
        economy.formatter().formatOptionalInto(placeholders, "tax", economy.pay().tax(payer, amount),
                "placeholders.empty.tax");

        screens().confirm(payer,
                economy.payConfirmationRequired(payer),
                new Screens.Request(
                        KEY,
                        new Payment(target, amount),
                        configs().economy().pay().confirmationTimeout(),
                        "economy.pay.confirmation.request",
                        "economy.pay.confirmation.expired"
                ),
                new Screens.Screen(
                        GuiIds.CONFIRM_PAY,
                        Map.of(GuiSession.ATTR_TARGET, target, RequestAction.ATTR_AMOUNT, amount),
                        placeholders,
                        GuiFlags.forPay(payer, economy, target, amount)
                ),
                () -> economy.pay().preview(payer, target, amount)
                        .map(verdict -> (Runnable) () -> respond(invocation, target, verdict)),
                () -> {
                    PayHandler.Verdict verdict = economy.pay().pay(payer, target, amount);
                    respond(invocation, target, verdict);
                    economy.pay().notifyIfAfk(payer, target, verdict);
                });
    }

    private void respond(Invocation invocation,
                         UUID target,
                         PayHandler.Verdict verdict) {
        PayHandler.respond(messenger(), configs(), modules().economy().formatter(), invocation.player(), target,
                verdict, services().players(), () -> completeCooldown(invocation));
    }

    private record Payment(UUID target,
                           double amount) {}
}