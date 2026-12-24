package com.ftxeven.aircore.api.papi;

import com.ftxeven.aircore.module.economy.EconomyModule;
import com.ftxeven.aircore.service.ServiceManager;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

final class EconomySection {

    private final ServiceManager services;
    private final EconomyModule economy;

    EconomySection(ServiceManager services,
                   EconomyModule economy) {
        this.services = services;
        this.economy = economy;
    }

    @Nullable String resolve(@Nullable OfflinePlayer viewer,
                             String key) {
        String lower = key.toLowerCase(Locale.ROOT);

        if (lower.startsWith("total_balance")) {
            return formatted("total_balance", lower, services.balances().total());
        }

        if (viewer != null && lower.startsWith("balance")) {
            return services.profiles().find(viewer.getUniqueId())
                    .map(profile -> formatted("balance", lower, profile.balance()))
                    .orElse(null);
        }

        return null;
    }

    private String formatted(String key,
                             String requested,
                             double amount) {
        Map<String, String> values = new HashMap<>();

        economy.formatter().formatInto(values, key, amount);

        return values.get(requested);
    }
}