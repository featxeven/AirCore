package com.ftxeven.aircore.api.papi;

import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.module.kits.KitsModule;
import com.ftxeven.aircore.util.TimeFormatter;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;

final class KitSection {

    private final KitsModule kits;
    private final ConfigManager configs;

    KitSection(KitsModule kits, ConfigManager configs) {
        this.kits = kits;
        this.configs = configs;
    }

    @Nullable String resolve(@Nullable OfflinePlayer viewer, String key) {
        String lower = key.toLowerCase(Locale.ROOT);

        if (lower.equals("total")) {
            return String.valueOf(kits.findAll().size());
        }

        if (lower.startsWith("item_count_")) {
            return kits.find(key.substring("item_count_".length()))
                    .map(kit -> String.valueOf(kit.nonEmptyItems().length))
                    .orElse(null);
        }

        if (lower.startsWith("one_time_")) {
            return kits.find(key.substring("one_time_".length()))
                    .map(kit -> String.valueOf(kit.oneTime()))
                    .orElse(null);
        }

        if (lower.startsWith("requires_permission_")) {
            return kits.find(key.substring("requires_permission_".length()))
                    .map(kit -> String.valueOf(kit.requiresPermission()))
                    .orElse(null);
        }

        if (viewer == null) {
            return null;
        }

        if (lower.equals("accessible")) {
            return viewer.isOnline() ? String.valueOf(kits.accessible(viewer.getPlayer()).size()) : "0";
        }

        if (!viewer.isOnline()) {
            return null;
        }

        if (lower.startsWith("on_cooldown_")) {
            return kits.find(key.substring("on_cooldown_".length()))
                    .map(kit -> String.valueOf(kits.claimedUntil(viewer.getPlayer(), kit).isPresent()))
                    .orElse(null);
        }

        if (lower.startsWith("cooldown_")) {
            return cooldown(viewer, key.substring("cooldown_".length()));
        }

        if (lower.startsWith("has_access_")) {
            return kits.find(key.substring("has_access_".length()))
                    .map(kit -> String.valueOf(kits.canAccess(viewer.getPlayer(), kit)))
                    .orElse(null);
        }

        return null;
    }

    private @Nullable String cooldown(OfflinePlayer viewer, String argument) {
        boolean raw = argument.toLowerCase(Locale.ROOT).endsWith("_raw");
        String id = raw ? argument.substring(0, argument.length() - "_raw".length()) : argument;

        return kits.find(id)
                .map(kit -> {
                    Instant until = kits.claimedUntil(viewer.getPlayer(), kit).orElse(null);

                    if (until != null && kit.oneTime()) {
                        return raw ? "-1" : configs.lang().get("placeholders.never").getFirst();
                    }

                    long seconds = until == null
                            ? 0
                            : Math.max(0, Duration.between(Instant.now(), until).getSeconds());

                    return raw
                            ? String.valueOf(seconds)
                            : TimeFormatter.duration(Duration.ofSeconds(seconds),
                            configs.main().formatting(), configs.lang());
                })
                .orElse(null);
    }
}