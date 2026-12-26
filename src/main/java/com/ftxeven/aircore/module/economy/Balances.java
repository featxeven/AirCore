package com.ftxeven.aircore.module.economy;

import com.ftxeven.aircore.database.cache.PlayerCache;
import com.ftxeven.aircore.database.cache.TtlCache;
import com.ftxeven.aircore.model.PlayerProfile;
import com.ftxeven.aircore.permission.OfflinePermissions;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.service.ServiceManager;
import com.ftxeven.aircore.core.util.Scheduler;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

// balances under the economy's rules. Storing them is BalanceService's job
public final class Balances {

    public enum Status {
        OK, BELOW_MIN, ABOVE_MAX
    }

    // 'balance' is what it is now, or would have been. 'bound' is the limit that stopped it
    public record Result(Status status,
                         double balance,
                         double bound) {

        public boolean ok() {
            return status == Status.OK;
        }

        // how much short of the minimum
        public double shortfall() {
            return status == Status.BELOW_MIN ? bound - balance : 0;
        }
    }

    // the limits a player may go past
    private record Bypass(boolean min,
                          boolean max) {

        static final Bypass NONE = new Bypass(false, false);
    }

    private static final CompletableFuture<Void> DONE = CompletableFuture.completedFuture(null);

    private final EconomyConfig config;
    private final ServiceManager services;
    private final TtlCache<UUID, Bypass> bypasses = new TtlCache<>(Duration.ofMinutes(5));

    Balances(EconomyConfig config,
             ServiceManager services) {
        this.config = config;
        this.services = services;
    }

    // Reads

    public double balance(UUID owner) {
        return services.profiles().find(owner).map(PlayerProfile::balance).orElse(0.0);
    }

    public boolean exists(UUID owner) {
        return services.profiles().find(owner).isPresent();
    }

    // reads offline players' limit permissions, so the next check on them is exact
    public CompletableFuture<Void> prepare(UUID... owners) {
        return CompletableFuture.allOf(Arrays.stream(owners)
                .map(this::load)
                .toArray(CompletableFuture[]::new));
    }

    // Checks, nothing changes

    public Result checkWithdraw(UUID owner,
                                double amount) {
        return within(balance(owner) - amount, true, false, bypass(owner));
    }

    public Result checkDeposit(UUID owner,
                               double amount) {
        return within(balance(owner) + amount, false, true, bypass(owner));
    }

    // whether everyone may be set to 'amount', nobody's bypass counting
    public Result checkSetAll(double amount) {
        return within(amount, true, true, Bypass.NONE);
    }

    // Changes to one player

    public Result withdraw(UUID owner,
                           double amount) {
        return move(owner, -amount);
    }

    public Result deposit(UUID owner,
                          double amount) {
        return move(owner, amount);
    }

    public Result set(UUID owner,
                      double amount) {
        Result result = within(amount, true, true, bypass(owner));

        if (result.ok()) {
            services.balances().set(owner, amount);
        }

        return result;
    }

    // returns the new balance
    public double reset(UUID owner) {
        double amount = config.balance().defaultBalance();
        services.balances().set(owner, amount);

        return amount;
    }

    // Everyone: blocking, returns how many changed

    // a negative amount takes money away
    public int addToAll(double amount) {
        EconomyConfig.Balance limits = config.balance();

        return services.balances().addToAll(amount, limits.minBalance(), limits.maxBalance());
    }

    public int setAll(double amount) {
        return services.balances().setAll(amount);
    }

    public int resetAll() {
        return services.balances().resetAll(config.balance().defaultBalance());
    }

    // Internals

    // checked and applied in one step on the cached profile, so two changes can't both pass
    private Result move(UUID owner,
                        double delta) {
        Bypass bypass = bypass(owner);
        Function<PlayerProfile, PlayerCache.Change<Result>> step = profile -> {
            Result result = within(profile.balance() + delta, delta < 0, delta > 0, bypass);

            return result.ok()
                    ? PlayerCache.Change.of(profile.withBalance(result.balance()), result)
                    : PlayerCache.Change.unchanged(result);
        };
        Optional<Result> applied = services.profiles().compute(owner, step);

        if (applied.isEmpty() && exists(owner)) { // wasn't cached, 'exists' loaded it
            applied = services.profiles().compute(owner, step);
        }

        if (applied.isEmpty()) { // no such account
            return new Result(Status.BELOW_MIN, 0, config.balance().minBalance());
        }

        if (applied.get().ok()) {
            services.balances().persistAdd(owner, delta);
        }

        return applied.get();
    }

    // a limit of -1 is none
    private Result within(double resulting,
                          boolean checkMin,
                          boolean checkMax,
                          Bypass bypass) {
        double min = config.balance().minBalance();
        double max = config.balance().maxBalance();

        if (checkMin && !bypass.min() && min != -1 && resulting < min) {
            return new Result(Status.BELOW_MIN, resulting, min);
        }

        if (checkMax && !bypass.max() && max != -1 && resulting > max) {
            return new Result(Status.ABOVE_MAX, resulting, max);
        }

        return new Result(Status.OK, resulting, 0);
    }

    private Bypass bypass(UUID owner) {
        load(owner);

        return bypasses.get(owner).orElse(Bypass.NONE);
    }

    // read fresh on the player's own thread, otherwise kept for a while
    private CompletableFuture<Void> load(UUID owner) {
        Player online = Bukkit.getPlayer(owner);

        if (online != null && Bukkit.isOwnedByCurrentRegion(online)) {
            bypasses.put(owner, read(online));
            return DONE;
        }

        if (bypasses.get(owner).isPresent()) {
            return DONE;
        }

        CompletableFuture<Void> done = new CompletableFuture<>();

        if (online == null) {
            Scheduler.runAsync(() -> {
                try {
                    bypasses.put(owner, new Bypass(
                            OfflinePermissions.hasOffline(owner, Permissions.Bypass.NEGATIVE_BALANCE),
                            OfflinePermissions.hasOffline(owner, Permissions.Bypass.MAX_BALANCE)));
                } finally {
                    done.complete(null);
                }
            });
        } else if (Scheduler.runEntity(online, () -> {
            bypasses.put(owner, read(online));
            done.complete(null);
        }) == null) {
            done.complete(null);
        }

        return done;
    }

    private static Bypass read(Player player) {
        return new Bypass(
                player.hasPermission(Permissions.Bypass.NEGATIVE_BALANCE),
                player.hasPermission(Permissions.Bypass.MAX_BALANCE));
    }
}