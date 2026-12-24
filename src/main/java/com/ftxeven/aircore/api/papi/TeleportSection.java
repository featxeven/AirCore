package com.ftxeven.aircore.api.papi;

import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.module.teleport.TeleportModule;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

final class TeleportSection {

    private final TeleportModule teleport;
    private final ConfigManager configs;

    TeleportSection(TeleportModule teleport, ConfigManager configs) {
        this.teleport = teleport;
        this.configs = configs;
    }

    @Nullable String resolve(@Nullable OfflinePlayer viewer, String key) {
        String lower = key.toLowerCase(Locale.ROOT);

        if (lower.equals("warp_total")) {
            return String.valueOf(teleport.warps().all().size());
        }

        if (viewer == null) {
            return null;
        }

        return switch (lower) {
            case "back_available" -> String.valueOf(teleport.lastLocation(viewer.getUniqueId()).isPresent());
            case "back_count" -> String.valueOf(teleport.backCount(viewer.getUniqueId()));
            case "warp_accessible" -> viewer.isOnline()
                    ? String.valueOf(teleport.accessibleWarps(viewer.getPlayer()).size())
                    : "0";
            case "request_limit" -> String.valueOf(viewer.isOnline()
                    ? teleport.requests().limit(viewer.getPlayer())
                    : configs.teleport().requests().maxPending());
            default -> null;
        };
    }
}