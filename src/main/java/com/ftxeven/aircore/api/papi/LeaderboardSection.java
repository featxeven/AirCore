package com.ftxeven.aircore.api.papi;

import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.gui.render.GuiPlaceholders;
import com.ftxeven.aircore.module.economy.EconomyModule;
import com.ftxeven.aircore.service.leaderboard.LeaderboardService;
import com.ftxeven.aircore.service.leaderboard.LeaderboardService.Ranking;
import com.ftxeven.aircore.service.player.PlayerNames;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class LeaderboardSection {

    private static final Pattern TOP_ENTRY = Pattern.compile("top_(\\d+)_(.+)");

    private final LeaderboardService leaderboards;
    private final ConfigManager configs;
    private final EconomyModule economy;
    private final PlayerNames names;

    LeaderboardSection(LeaderboardService leaderboards, ConfigManager configs,
                       EconomyModule economy, PlayerNames names) {
        this.leaderboards = leaderboards;
        this.configs = configs;
        this.economy = economy;
        this.names = names;
    }

    @Nullable String resolve(@Nullable OfflinePlayer viewer, String key) {
        Match match = matchBoard(key.toLowerCase(Locale.ROOT));

        if (match == null) {
            return null;
        }

        Matcher top = TOP_ENTRY.matcher(match.stat());

        if (top.matches()) {
            return resolveTop(match.boardId(), Integer.parseInt(top.group(1)), top.group(2));
        }

        UUID uuid = viewer != null ? viewer.getUniqueId() : null;
        Map<String, String> placeholders = new HashMap<>();

        GuiPlaceholders.formatBoard(placeholders, configs, leaderboards.ranking(match.boardId()),
                match.boardId(), uuid, economy);

        return placeholders.get(match.stat());
    }

    private @Nullable String resolveTop(String boardId, int rank, String field) {
        if (rank < 1) {
            return null;
        }

        Ranking ranking = leaderboards.ranking(boardId);
        Map<String, String> placeholders = new HashMap<>();

        if (rank <= ranking.entries().size()) {
            GuiPlaceholders.formatEntry(placeholders, ranking.entries().get(rank - 1), names, configs, economy);
        } else {
            GuiPlaceholders.formatVacant(placeholders, rank, configs);
        }

        return placeholders.get(field);
    }

    private @Nullable Match matchBoard(String lowerKey) {
        String bestId = null;

        for (String id : configs.leaderboards().leaderboards().keySet()) {
            String candidate = id.toLowerCase(Locale.ROOT);
            boolean matches = lowerKey.equals(candidate) || lowerKey.startsWith(candidate + "_");

            if (matches && (bestId == null || id.length() > bestId.length())) {
                bestId = id;
            }
        }

        if (bestId == null) {
            return null;
        }

        String stat = lowerKey.length() > bestId.length() ? lowerKey.substring(bestId.length() + 1) : "";

        return new Match(bestId, stat);
    }

    private record Match(String boardId, String stat) {}
}