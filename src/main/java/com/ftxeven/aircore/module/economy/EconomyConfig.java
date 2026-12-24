package com.ftxeven.aircore.module.economy;

import com.ftxeven.aircore.config.BaseConfig;
import com.ftxeven.aircore.permission.PermissionTiers;
import com.ftxeven.aircore.permission.Permissions;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.permissions.Permissible;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;
import java.util.Map;

public final class EconomyConfig extends BaseConfig {

    private volatile boolean enabled;
    private volatile General general;
    private volatile Balance balance;
    private volatile Baltop baltop;
    private volatile Pay pay;
    private volatile Tax tax;
    private volatile Gui gui;

    public EconomyConfig(JavaPlugin plugin) {
        super(plugin, "modules/economy.yml");
    }

    @Override
    protected void read(ConfigurationSection yaml) {
        enabled = getBoolean(yaml, "enabled", true);
        general = readGeneral(orEmpty(yaml.getConfigurationSection("general")));
        balance = readBalance(orEmpty(yaml.getConfigurationSection("balance")));
        baltop = readBaltop(orEmpty(yaml.getConfigurationSection("baltop")));
        pay = readPay(orEmpty(yaml.getConfigurationSection("pay")));
        tax = readTax(orEmpty(yaml.getConfigurationSection("tax")));
        gui = readGui(orEmpty(yaml.getConfigurationSection("gui")));
    }

    public boolean enabled() {
        return enabled;
    }

    public General general() {
        return general;
    }

    public Balance balance() {
        return balance;
    }

    public Baltop baltop() {
        return baltop;
    }

    public Pay pay() {
        return pay;
    }

    public Tax tax() {
        return tax;
    }

    public Gui gui() {
        return gui;
    }

    // what 'payer' is taxed on 'amount'
    public double taxOn(Permissible payer,
                        double amount) {
        if (!tax.enabled() || payer.hasPermission(Permissions.Bypass.TAX)) {
            return 0;
        }

        double rate = PermissionTiers.resolve(payer, Permissions.Bypass.TAX, PermissionTiers.Pick.LOWEST)
                .orElse(tax.defaultValue());
        double due = rate;

        if (tax.type() == TaxType.PERCENTAGE) {
            due = Math.max(amount * rate / 100, tax.minTax());

            if (tax.maxTax() >= 0) {
                due = Math.min(due, tax.maxTax());
            }
        }

        return general.round(due);
    }

    // Section readers

    private General readGeneral(ConfigurationSection sec) {
        return new General(
                getString(sec, "format", "<green>$%amount%</green>"),
                getBoolean(sec, "allow-decimals", true),
                enumOr(sec, "number-format", NumberFormat.class, NumberFormat.FORMATTED),
                getStringList(sec, "format-short-suffix", List.of("", "k", "M", "B", "T", "Q")),
                getBoolean(sec, "allow-shorthand-input", true),
                enumOr(sec, "decimal-handling", DecimalHandling.class, DecimalHandling.REJECT));
    }

    private Balance readBalance(ConfigurationSection sec) {
        return new Balance(
                getDouble(sec, "default-balance", 500),
                getDouble(sec, "min-balance", 0),
                getDouble(sec, "max-balance", 1000000000));
    }

    private Baltop readBaltop(ConfigurationSection sec) {
        return new Baltop(
                getInt(sec, "entries", 10),
                getDouble(sec, "min-balance", -1));
    }

    private Pay readPay(ConfigurationSection sec) {
        ConfigurationSection notifications = orEmpty(sec.getConfigurationSection("notifications"));

        return new Pay(
                getBoolean(sec, "require-confirmation", true),
                getInt(sec, "confirmation-timeout", 10),
                getBoolean(sec, "allow-self-pay", false),
                getDouble(sec, "min-pay-amount", 3),
                getDouble(sec, "max-pay-amount", 1000000),
                new PayNotifications(
                        getBoolean(notifications, "enabled", true),
                        getInt(notifications, "join-delay", 40),
                        getDouble(notifications, "min-amount", 0)));
    }

    private Tax readTax(ConfigurationSection sec) {
        return new Tax(
                getBoolean(sec, "enabled", false),
                enumOr(sec, "type", TaxType.class, TaxType.PERCENTAGE),
                getDouble(sec, "default-value", 10),
                getDouble(sec, "min-tax", 1),
                getDouble(sec, "max-tax", 1000));
    }

    private Gui readGui(ConfigurationSection sec) {
        ConfigurationSection sell = orEmpty(sec.getConfigurationSection("sell"));
        ConfigurationSection sort = orEmpty(sell.getConfigurationSection("sort"));

        return new Gui(new Sell(
                getBoolean(sell, "skip-invalid-items", false),
                new Sort(readLabelMap(sort.getConfigurationSection("worth")))));
    }

    // Section types

    public record General(String format,
                          boolean allowDecimals,
                          NumberFormat numberFormat,
                          List<String> formatShortSuffix,
                          boolean allowShorthandInput,
                          DecimalHandling decimalHandling) {

        public double round(double amount) {
            return allowDecimals ? amount : Math.round(amount);
        }
    }

    public enum NumberFormat {
        SHORT,
        FORMATTED,
        RAW
    }

    public enum DecimalHandling {
        FLOOR,
        REJECT
    }

    public record Balance(double defaultBalance,
                          double minBalance,
                          double maxBalance) {}

    public record Baltop(int maxEntries,
                         double minBalance) {}

    public record PayNotifications(boolean enabled,
                                   int joinDelay,
                                   double minAmount) {}

    public record Pay(boolean requireConfirmation,
                      int confirmationTimeout,
                      boolean allowSelfPay,
                      double minPayAmount,
                      double maxPayAmount,
                      PayNotifications notifications) {}

    public enum TaxType {
        PERCENTAGE,
        FIXED
    }

    public record Tax(boolean enabled,
                      TaxType type,
                      double defaultValue,
                      double minTax,
                      double maxTax) {}

    public record Gui(Sell sell) {}

    public record Sell(boolean skipInvalidItems,
                       Sort sort) {}

    public record Sort(Map<String, String> worth) {}
}