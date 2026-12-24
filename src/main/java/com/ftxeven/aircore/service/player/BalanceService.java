package com.ftxeven.aircore.service.player;

import com.ftxeven.aircore.core.cache.WriteBehind;
import com.ftxeven.aircore.database.DatabaseManager;
import com.ftxeven.aircore.database.cache.CacheManager;
import com.ftxeven.aircore.database.repository.PlayerRepository;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.IntSupplier;

// balances as cached and stored. What they may be is the economy module's call
public final class BalanceService {

    private static final int REFRESH_CHUNK = 500;

    private final CacheManager cache;
    private final DatabaseManager database;
    private final ProfileService profiles;
    private final WriteBehind writes;

    public BalanceService(CacheManager cache,
                          DatabaseManager database,
                          ProfileService profiles) {
        this.cache = cache;
        this.database = database;
        this.profiles = profiles;
        this.writes = cache.writes();
    }

    // Reads

    public double total() {
        return cache.players().totalBalance();
    }

    public List<PlayerRepository.BalanceEntry> top(boolean descending,
                                                   int limit,
                                                   double minValue) {
        List<PlayerRepository.BalanceEntry> ranked = database.players().topBalances(descending, limit, minValue);

        cache.players().admitIdentities(ranked.stream()
                .map(PlayerRepository.BalanceEntry::holder)
                .toList());

        return ranked;
    }

    // One player

    public void set(UUID uuid,
                    double balance) {
        profiles.accumulate(uuid,
                profile -> profile.withBalance(balance),
                () -> database.players().updateBalance(uuid, balance));
    }

    public void add(UUID uuid,
                    double amount) {
        profiles.accumulate(uuid,
                profile -> profile.withBalance(profile.balance() + amount),
                () -> database.players().addBalance(uuid, amount));
    }

    public void addPending(UUID uuid,
                           double amount) {
        profiles.accumulate(uuid,
                profile -> profile.withPendingPayment(profile.pendingPayment() + amount),
                () -> database.players().addPendingPayment(uuid, amount));
    }

    public void clearPending(UUID uuid) {
        profiles.accumulate(uuid,
                profile -> profile.withPendingPayment(0.0),
                () -> database.players().clearPendingPayment(uuid));
    }

    // database only, for when the cache already holds the new value
    public void persistSet(UUID uuid,
                           double balance) {
        writes.append(() -> database.players().updateBalance(uuid, balance));
    }

    public void persistAdd(UUID uuid,
                           double amount) {
        writes.append(() -> database.players().addBalance(uuid, amount));
    }

    // Everyone: blocking, returns how many changed

    public int addToAll(double amount,
                        double min,
                        double max) {
        return bulk(() -> database.players().addBalanceToAll(amount, min, max));
    }

    public int setAll(double balance) {
        return bulk(() -> database.players().setBalanceForAll(balance));
    }

    public int resetAll(double defaultBalance) {
        return bulk(() -> database.players().resetBalanceForAll(defaultBalance));
    }

    // Internals

    private int bulk(IntSupplier statement) {
        writes.flush();

        int affected = statement.getAsInt();
        refreshCache();

        return affected;
    }

    // offline profiles are dropped, online ones get their new balance
    private void refreshCache() {
        Set<UUID> online = new HashSet<>();

        for (Player player : Bukkit.getOnlinePlayers()) {
            online.add(player.getUniqueId());
        }

        for (UUID resident : cache.players().residentIds()) {
            if (!online.contains(resident)) {
                cache.players().invalidate(resident);
            }
        }

        List<UUID> ids = List.copyOf(online);

        for (int from = 0; from < ids.size(); from += REFRESH_CHUNK) {
            List<UUID> chunk = ids.subList(from, Math.min(ids.size(), from + REFRESH_CHUNK));

            database.players().findAll(chunk).forEach((uuid, fresh) ->
                    cache.players().update(uuid, profile -> profile.withBalance(fresh.balance())));
        }

        cache.players().invalidateTotalBalance();
    }
}