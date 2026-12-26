package com.ftxeven.aircore.module.economy;

import com.ftxeven.aircore.model.PlayerProfile;
import com.ftxeven.aircore.module.ModuleContext;
import com.ftxeven.aircore.module.PluginModule;
import com.ftxeven.aircore.module.afk.AfkModule;
import com.ftxeven.aircore.module.economy.vault.VaultEconomyProvider;
import com.ftxeven.aircore.module.economy.worth.WorthCalculator;
import com.ftxeven.aircore.core.util.Scheduler;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

// money: balances, payments, selling, and the Vault side of it
public final class EconomyModule implements PluginModule {

    private final ModuleContext context;
    private final EconomyConfig config;
    private final AmountFormatter formatter;
    private final Balances balances;
    private final EconomyMessages messages;
    private final Payments payments;
    private final WorthCalculator worth;
    private final Sales sales;
    private final @Nullable VaultEconomyProvider vault;

    public EconomyModule(ModuleContext context,
                         AfkModule afk) {
        this.context = context;
        this.config = context.configs().economy();
        this.formatter = new AmountFormatter(context.configs());
        this.balances = new Balances(config, context.services());
        this.messages = new EconomyMessages(context, formatter);
        this.payments = new Payments(context, balances, messages, afk);
        this.worth = new WorthCalculator(context.configs(), context.services().matcher(), context.plugin().hooks());
        this.sales = new Sales(config, worth, balances, messages);
        this.vault = context.plugin().vaultEconomy();
    }

    public AmountFormatter formatter() {
        return formatter;
    }

    public Balances balances() {
        return balances;
    }

    public Payments payments() {
        return payments;
    }

    public WorthCalculator worth() {
        return worth;
    }

    public Sales sales() {
        return sales;
    }

    public EconomyMessages messages() {
        return messages;
    }

    // Lifecycle

    @Override
    public boolean enabled() {
        return config.enabled();
    }

    @Override
    public void start() {
        if (vault == null) {
            warnIfVaultMissing();
            return;
        }

        vault.bind(balances, formatter);
        vault.sync(context.plugin());
    }

    @Override
    public void reload() {
        start();
    }

    @Override
    public void stop() {
        if (vault != null) {
            vault.unregister();
            vault.unbind();
        }
    }

    // Players

    @Override
    public void ready(Player player,
                      PlayerProfile profile,
                      boolean firstJoin) {
        EconomyConfig.PayNotifications notifications = config.pay().notifications();

        if (notifications.enabled()) {
            Scheduler.runEntityLater(player, () -> announcePayments(player), Math.max(1, notifications.joinDelay()));
        }
    }

    // Internals

    // what arrived while they were away
    private void announcePayments(Player player) {
        UUID uuid = player.getUniqueId();

        context.services().profiles().peek(uuid).ifPresent(profile -> {
            double total = profile.pendingPayment();

            if (total > 0 && total >= config.pay().notifications().minAmount()) {
                messages.offlinePayments(player, total);
                context.services().balances().clearPending(uuid);
            }
        });
    }

    private void warnIfVaultMissing() {
        if (!enabled() || Bukkit.getPluginManager().isPluginEnabled("Vault")) {
            return;
        }

        context.logger().severe("The economy module is enabled but Vault is not installed.");
        context.logger().severe("Commands (/balance, /pay, /sell...) still work, but other plugins cannot use it.");
        context.logger().severe("Install Vault, or set 'enabled: false' in modules/economy.yml if another plugin handles the economy.");
    }
}