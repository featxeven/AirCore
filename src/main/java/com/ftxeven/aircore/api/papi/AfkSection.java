package com.ftxeven.aircore.api.papi;

import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.module.afk.AfkModule;
import com.ftxeven.aircore.util.TimeFormatter;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.Locale;
import java.util.UUID;

final class AfkSection {

    private final AfkModule afk;
    private final ConfigManager configs;

    AfkSection(AfkModule afk, ConfigManager configs) {
        this.afk = afk;
        this.configs = configs;
    }

    @Nullable String resolve(@Nullable OfflinePlayer viewer, String key) {
        String lower = key.toLowerCase(Locale.ROOT);

        if (lower.equals("count")) {
            return String.valueOf(afk.count());
        }

        if (viewer == null) {
            return null;
        }

        UUID uuid = viewer.getUniqueId();
        AfkModule.Session session = afk.session(uuid).orElse(null);
        long seconds = session != null ? session.seconds() : 0;

        return switch (lower) {
            case "active" -> String.valueOf(session != null);
            case "auto" -> String.valueOf(session != null && session.auto());
            case "reason" -> afk.reason(uuid).orElse("");
            case "time" -> TimeFormatter.duration(
                    Duration.ofSeconds(seconds), configs.main().formatting(), configs.lang());
            case "time_raw" -> String.valueOf(seconds);
            case "since_date" -> session != null
                    ? TimeFormatter.date(session.since(), configs.main().formatting()) : "";
            case "since_time" -> session != null
                    ? TimeFormatter.time(session.since(), configs.main().formatting()) : "";
            default -> null;
        };
    }
}