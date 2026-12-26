package com.ftxeven.aircore.command.player.economy;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.core.command.argument.Targets.Access;
import com.ftxeven.aircore.core.command.argument.Targets.Target;
import com.ftxeven.aircore.module.economy.Balances;
import com.ftxeven.aircore.module.economy.Balances.Result;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.core.util.Scheduler;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.*;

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
    public Arity arity(CommandSender sender, String[] args) {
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
    private OptionalDouble amount(String action, String[] args) {
        if (action.equals(RESET)) {
            return OptionalDouble.of(0);
        }

        var formatter = modules().economy().formatter();
        return action.equals(SET) ? formatter.parseSigned(args[2]) : formatter.parse(args[2]);
    }

    private void applyToOne(Invocation invocation, UUID target, String action, double amount) {
        CommandSender sender = invocation.sender();
        Balances balances = balances();

        Scheduler.continueOn(sender, balances.prepare(target), (ignored, error) -> {
            if (error != null) {
                feedback().send(sender, "errors.database");
                return;
            }

            double before = balances.balance(target);
            Result result = apply(balances, action, target, amount);

            if (result != null && !result.ok()) {
                refuse(sender, result);
                return;
            }

            completeCooldown(invocation);
            feedback().announce(sender, target, isSelf(sender, target), balances.balance(target) != before,
                    LANG + action + ".self", LANG + action + ".other", LANG + action + ".by",
                    placeholders(action, amount));
        });
    }

    private void applyToOnline(Invocation invocation, List<Player> players, String action, double amount) {
        CommandSender sender = invocation.sender();
        Balances balances = balances();
        UUID[] uuids = players.stream().map(Player::getUniqueId).toArray(UUID[]::new);

        Scheduler.continueOn(sender, balances.prepare(uuids), (ignored, error) -> {
            if (error != null) {
                feedback().send(sender, "errors.database");
                return;
            }

            Map<String, String> placeholders = placeholders(action, amount);

            for (UUID uuid : uuids) {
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

    private void applyToServer(Invocation invocation, String action, double amount) {
        CommandSender sender = invocation.sender();
        Balances balances = balances();

        if (action.equals(SET)) {
            Result bounds = balances.checkSetAll(amount);

            if (!bounds.ok()) {
                refuse(sender, bounds);
                return;
            }
        }

        Map<UUID, Double> before = new HashMap<>();
        Bukkit.getOnlinePlayers().forEach(player ->
                before.put(player.getUniqueId(), balances.balance(player.getUniqueId())));

        Scheduler.runAsync(() -> {
            try {
                switch (action) {
                    case GIVE -> balances.addToAll(amount);
                    case TAKE -> balances.addToAll(-amount);
                    case SET -> balances.setAll(amount);
                    default -> balances.resetAll();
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
    private static @Nullable Result apply(Balances balances, String action, UUID uuid, double amount) {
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

    private Map<String, String> placeholders(String action, double amount) {
        Map<String, String> placeholders = new LinkedHashMap<>();

        if (!action.equals(RESET)) {
            modules().economy().formatter().formatInto(placeholders, "amount", amount);
        }

        return placeholders;
    }

    private void notifyChange(CommandSender sender, UUID uuid, String action, Map<String, String> placeholders) {
        feedback().notifyTarget(sender, uuid, configs().lang().get(LANG + action + ".by"), placeholders);
    }

    private void refuse(CommandSender sender, Result result) {
        services().notices().send(sender, modules().economy().messages().limit(result));
    }

    private Balances balances() {
        return modules().economy().balances();
    }
}