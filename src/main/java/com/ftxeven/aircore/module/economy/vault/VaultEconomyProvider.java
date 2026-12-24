package com.ftxeven.aircore.module.economy.vault;

import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.module.economy.AmountFormatter;
import com.ftxeven.aircore.module.economy.Balances;
import com.ftxeven.aircore.core.message.MiniText;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import net.milkbowl.vault.economy.EconomyResponse.ResponseType;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.ServicePriority;

import java.util.List;
import java.util.UUID;

// the economy as other plugins see it. Registered early, answering once the module binds it
public final class VaultEconomyProvider implements Economy {

    private static final EconomyResponse NO_BANKS = new EconomyResponse(
            0, 0, ResponseType.NOT_IMPLEMENTED, "AirCore does not support bank accounts.");

    private record Backend(Balances balances,
                           AmountFormatter formatter) {}

    private final ConfigManager configs;
    private volatile Backend backend;
    private boolean registered;

    public VaultEconomyProvider(ConfigManager configs) {
        this.configs = configs;
    }

    // Lifecycle

    public void bind(Balances balances,
                     AmountFormatter formatter) {
        backend = new Backend(balances, formatter);
    }

    public void unbind() {
        backend = null;
    }

    // registered while the economy is enabled
    public void sync(Plugin plugin) {
        if (!configs.economy().enabled()) {
            unregister();
        } else if (!registered) {
            Bukkit.getServicesManager().register(Economy.class, this, plugin, ServicePriority.Highest);
            registered = true;
            plugin.getLogger().info("Successfully hooked into Vault for economy support");
        }
    }

    public void unregister() {
        if (registered) {
            Bukkit.getServicesManager().unregister(Economy.class, this);
            registered = false;
        }
    }

    // Metadata

    @Override
    public boolean isEnabled() {
        return backend != null && configs.economy().enabled();
    }

    @Override
    public String getName() {
        return "AirCore";
    }

    @Override
    public boolean hasBankSupport() {
        return false;
    }

    @Override
    public int fractionalDigits() {
        return configs.economy().general().allowDecimals() ? 2 : 0;
    }

    @Override
    public String format(double amount) {
        Backend current = backend;

        return current != null
                ? MiniText.plain(current.formatter().format(amount))
                : String.valueOf(amount);
    }

    @Override
    public String currencyNamePlural() {
        return "";
    }

    @Override
    public String currencyNameSingular() {
        return "";
    }

    // Accounts

    @Override
    public boolean hasAccount(OfflinePlayer player) {
        Backend current = backend;

        return current != null && current.balances().exists(player.getUniqueId());
    }

    @Override
    public boolean createPlayerAccount(OfflinePlayer player) {
        return backend != null;
    }

    @Override
    public double getBalance(OfflinePlayer player) {
        Backend current = backend;

        return current != null ? current.balances().balance(player.getUniqueId()) : 0;
    }

    @Override
    public boolean has(OfflinePlayer player,
                       double amount) {
        return backend != null && getBalance(player) >= amount;
    }

    @Override
    public EconomyResponse withdrawPlayer(OfflinePlayer player,
                                          double amount) {
        return transact(player, amount, false);
    }

    @Override
    public EconomyResponse depositPlayer(OfflinePlayer player,
                                         double amount) {
        return transact(player, amount, true);
    }

    // Vault's other signatures, all leading to the ones above

    @Override public boolean hasAccount(OfflinePlayer player, String world) { return hasAccount(player); }
    @Override @Deprecated public boolean hasAccount(String name) { return hasAccount(offline(name)); }
    @Override @Deprecated public boolean hasAccount(String name, String world) { return hasAccount(name); }

    @Override public boolean createPlayerAccount(OfflinePlayer player, String world) { return createPlayerAccount(player); }
    @Override @Deprecated public boolean createPlayerAccount(String name) { return createPlayerAccount(offline(name)); }
    @Override @Deprecated public boolean createPlayerAccount(String name, String world) { return createPlayerAccount(name); }

    @Override public double getBalance(OfflinePlayer player, String world) { return getBalance(player); }
    @Override @Deprecated public double getBalance(String name) { return getBalance(offline(name)); }
    @Override @Deprecated public double getBalance(String name, String world) { return getBalance(name); }

    @Override public boolean has(OfflinePlayer player, String world, double amount) { return has(player, amount); }
    @Override @Deprecated public boolean has(String name, double amount) { return has(offline(name), amount); }
    @Override @Deprecated public boolean has(String name, String world, double amount) { return has(name, amount); }

    @Override public EconomyResponse withdrawPlayer(OfflinePlayer player, String world, double amount) { return withdrawPlayer(player, amount); }
    @Override @Deprecated public EconomyResponse withdrawPlayer(String name, double amount) { return withdrawPlayer(offline(name), amount); }
    @Override @Deprecated public EconomyResponse withdrawPlayer(String name, String world, double amount) { return withdrawPlayer(name, amount); }

    @Override public EconomyResponse depositPlayer(OfflinePlayer player, String world, double amount) { return depositPlayer(player, amount); }
    @Override @Deprecated public EconomyResponse depositPlayer(String name, double amount) { return depositPlayer(offline(name), amount); }
    @Override @Deprecated public EconomyResponse depositPlayer(String name, String world, double amount) { return depositPlayer(name, amount); }

    // Banks: not supported

    @Override public EconomyResponse createBank(String name, OfflinePlayer player) { return NO_BANKS; }
    @Override @Deprecated public EconomyResponse createBank(String name, String player) { return NO_BANKS; }
    @Override public EconomyResponse deleteBank(String name) { return NO_BANKS; }
    @Override public EconomyResponse bankBalance(String name) { return NO_BANKS; }
    @Override public EconomyResponse bankHas(String name, double amount) { return NO_BANKS; }
    @Override public EconomyResponse bankWithdraw(String name, double amount) { return NO_BANKS; }
    @Override public EconomyResponse bankDeposit(String name, double amount) { return NO_BANKS; }
    @Override public EconomyResponse isBankOwner(String name, OfflinePlayer player) { return NO_BANKS; }
    @Override @Deprecated public EconomyResponse isBankOwner(String name, String player) { return NO_BANKS; }
    @Override public EconomyResponse isBankMember(String name, OfflinePlayer player) { return NO_BANKS; }
    @Override @Deprecated public EconomyResponse isBankMember(String name, String player) { return NO_BANKS; }
    @Override public List<String> getBanks() { return List.of(); }

    // Internals

    private EconomyResponse transact(OfflinePlayer player,
                                     double amount,
                                     boolean deposit) {
        Backend current = backend;

        if (current == null) {
            return failure(0, "AirCore's economy is not available right now.");
        }

        UUID uuid = player.getUniqueId();
        Balances balances = current.balances();

        if (!balances.exists(uuid)) {
            return failure(0, "Account not found");
        }

        if (!Double.isFinite(amount) || amount < 0) {
            return failure(balances.balance(uuid), "Invalid amount");
        }

        Balances.Result result = deposit ? balances.deposit(uuid, amount) : balances.withdraw(uuid, amount);

        return switch (result.status()) {
            case OK -> new EconomyResponse(amount, result.balance(), ResponseType.SUCCESS, null);
            case BELOW_MIN -> failure(balances.balance(uuid), "Insufficient funds");
            case ABOVE_MAX -> failure(balances.balance(uuid), "This would exceed the maximum balance allowed");
        };
    }

    private static EconomyResponse failure(double balance,
                                           String reason) {
        return new EconomyResponse(0, balance, ResponseType.FAILURE, reason);
    }

    private static OfflinePlayer offline(String name) {
        return Bukkit.getOfflinePlayer(name);
    }
}