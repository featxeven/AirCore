package com.ftxeven.aircore.command.player.economy;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.core.command.argument.Targets.Access;
import com.ftxeven.aircore.core.command.argument.Targets.Target;
import com.ftxeven.aircore.module.economy.balance.BalanceLedger;
import com.ftxeven.aircore.module.economy.balance.BalanceLedger.Verdict;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.util.Scheduler;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.CompletableFuture;

public final class EconomyCommand extends BaseCommand {

    private static final String KEY = "economy";
    private static final String LANG = "economy.";

    private static final String GIVE = "give";
    private static final String TAKE = "take";
    private static final String SET = "set";
    private static final String RESET = "reset";

    public EconomyCommand(Context ctx) {
        super(ctx, KEY);
    }

    @Override
    public Arity arity(CommandSender sender,
                       String[] args) {
        return switch (action(args)) {
            case RESET -> Arity.exactly(2);
            case "" -> Arity.between(2, 3);
            default -> Arity.exactly(3);
        };
    }

    @Override
    public void execute(Invocation invocation) {
        CommandSender sender = invocation.sender();
        String[] args = invocation.args();
        String action = action(args);

        if (action.isEmpty()) {
            sendUsage(invocation);
            return;
        }

        String node = KEY + "." + action;

        if (!feedback().requirePermission(sender, Permissions.Command.of(node))) {
            return;
        }

        OptionalDouble parsed = amount(action, args);

        if (parsed.isEmpty()) {
            feedback().send(sender, "errors.general.invalid-amount");
            return;
        }

        double amount = parsed.getAsDouble();
        Access access = Access.bulk(Permissions.Command.all(node), Permissions.Command.server(node));

        targets().resolve(sender, args[1], access, target -> {
            switch (target) {
                case Target.Single single -> withProfile(sender, single.uuid(),
                        profile -> applyToOne(invocation, single.uuid(), action, amount));
                case Target.Online online -> applyToOnline(invocation, online.players(), action, amount);
                case Target.Server ignored -> applyToServer(invocation, action, amount);
            }
        });
    }

    // 0 for a reset, which takes none
    private OptionalDouble amount(String action,
                                  String[] args) {
        if (action.equals(RESET)) {
            return OptionalDouble.of(0);
        }

        var formatter = modules().economy().formatter();
        return action.equals(SET) ? formatter.parseSigned(args[2]) : formatter.parse(args[2]);
    }

    // Applying

    private void applyToOne(Invocation invocation,
                            UUID target,
                            String action,
                            double amount) {
        CommandSender sender = invocation.sender();
        BalanceLedger balances = modules().economy().balances();

        Scheduler.continueOn(sender, balances.prepareBypassFlags(target), (ignored, error) -> {
            double before = balances.balance(target);
            Verdict verdict = apply(balances, action, target, amount);

            if (verdict != null && !(verdict instanceof Verdict.Success)) {
                sendBoundsError(sender, verdict);
                return;
            }

            completeCooldown(invocation);
            feedback().announce(sender, target, isSelf(sender, target), balances.balance(target) != before,
                    LANG + action + ".self", LANG + action + ".other", LANG + action + ".by",
                    placeholders(action, amount));
        });
    }

    private void applyToOnline(Invocation invocation,
                               List<Player> players,
                               String action,
                               double amount) {
        CommandSender sender = invocation.sender();
        BalanceLedger balances = modules().economy().balances();
        CompletableFuture<?>[] prepared = players.stream()
                .map(player -> balances.prepareBypassFlags(player.getUniqueId()))
                .toArray(CompletableFuture[]::new);

        Scheduler.continueOn(sender, CompletableFuture.allOf(prepared), (ignored, error) -> {
            Map<String, String> placeholders = placeholders(action, amount);

            for (Player player : players) {
                UUID uuid = player.getUniqueId();
                double before = balances.balance(uuid);
                apply(balances, action, uuid, amount);

                if (balances.balance(uuid) != before) {
                    notifyChange(sender, uuid, action, placeholders);
                }
            }

            completeCooldown(invocation);
            feedback().send(sender, LANG + action + ".online", placeholders);
        });
    }

    private void applyToServer(Invocation invocation,
                               String action,
                               double amount) {
        CommandSender sender = invocation.sender();
        BalanceLedger balances = modules().economy().balances();

        if (action.equals(SET)) {
            Verdict bounds = balances.checkServerWideSet(amount);

            if (!(bounds instanceof Verdict.Success)) {
                sendBoundsError(sender, bounds);
                return;
            }
        }

        Map<UUID, Double> before = new HashMap<>();
        Bukkit.getOnlinePlayers().forEach(player ->
                before.put(player.getUniqueId(), balances.balance(player.getUniqueId())));

        Scheduler.runAsync(() -> {
            try {
                switch (action) {
                    case GIVE -> balances.depositAllServerWide(amount);
                    case TAKE -> balances.withdrawAllServerWide(amount);
                    case SET -> balances.setAllServerWide(amount);
                    default -> balances.resetAllServerWide();
                }
            } catch (RuntimeException e) {
                Scheduler.runTargetAware(sender, () -> feedback().send(sender, "errors.database"));
                throw e; // keeps the stack trace in the console
            }

            Scheduler.runTargetAware(sender, () -> {
                Map<String, String> placeholders = placeholders(action, amount);
                completeCooldown(invocation);
                feedback().send(sender, LANG + action + ".all", placeholders);

                before.forEach((uuid, previous) -> {
                    if (previous != balances.balance(uuid)) {
                        notifyChange(sender, uuid, action, placeholders);
                    }
                });
            });
        });
    }

    // null for a reset, which can't be refused
    private static @Nullable Verdict apply(BalanceLedger balances,
                                           String action,
                                           UUID uuid,
                                           double amount) {
        return switch (action) {
            case GIVE -> balances.deposit(uuid, amount);
            case TAKE -> balances.withdraw(uuid, amount);
            case SET -> balances.set(uuid, amount);
            default -> {
                balances.reset(uuid);
                yield null;
            }
        };
    }

    // Messaging

    private Map<String, String> placeholders(String action,
                                             double amount) {
        Map<String, String> placeholders = new LinkedHashMap<>();

        if (!action.equals(RESET)) {
            modules().economy().formatter().formatInto(placeholders, "amount", amount);
        }

        return placeholders;
    }

    private void notifyChange(CommandSender sender,
                              UUID uuid,
                              String action,
                              Map<String, String> placeholders) {
        feedback().notifyTarget(sender, uuid, configs().lang().get(LANG + action + ".by"), placeholders);
    }

    private void sendBoundsError(CommandSender sender,
                                 Verdict verdict) {
        var formatter = modules().economy().formatter();
        Map<String, String> placeholders = new LinkedHashMap<>();

        switch (verdict) {
            case Verdict.BelowMin below -> {
                formatter.formatInto(placeholders, "min", below.min());
                feedback().send(sender, "economy.errors.below-min", placeholders);
            }
            case Verdict.AboveMax above -> {
                formatter.formatInto(placeholders, "max", above.max());
                feedback().send(sender, "economy.errors.above-max", placeholders);
            }
            case Verdict.Success ignored -> {
            }
        }
    }
}