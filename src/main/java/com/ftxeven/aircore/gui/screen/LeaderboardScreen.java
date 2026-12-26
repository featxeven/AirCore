package com.ftxeven.aircore.gui.screen;

import com.ftxeven.aircore.core.gui.GuiSession;
import com.ftxeven.aircore.core.gui.config.Tiered;
import com.ftxeven.aircore.core.gui.inventory.RenderEntry;
import com.ftxeven.aircore.database.query.PageResult;
import com.ftxeven.aircore.gui.PluginGuiManager;
import com.ftxeven.aircore.gui.SessionKeys;
import com.ftxeven.aircore.gui.config.LayoutConfig;
import com.ftxeven.aircore.gui.config.LayoutConfig.Area;
import com.ftxeven.aircore.gui.config.LayoutConfig.Template;
import com.ftxeven.aircore.gui.render.GuiFlags;
import com.ftxeven.aircore.gui.render.GuiPlaceholders;
import com.ftxeven.aircore.service.leaderboard.LeaderboardService.Entry;
import com.ftxeven.aircore.service.leaderboard.LeaderboardService.Ranking;
import com.ftxeven.aircore.core.message.MiniText;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

// A ranked list, whole or searched
public final class LeaderboardScreen extends GuiScreen {

    private static final String ENTRY_LIST = "entry";

    private final boolean search;

    private LeaderboardScreen(PluginGuiManager guis, boolean search) {
        super(guis);
        this.search = search;
    }

    public static LeaderboardScreen board(PluginGuiManager guis) {
        return new LeaderboardScreen(guis, false);
    }

    public static LeaderboardScreen search(PluginGuiManager guis) {
        return new LeaderboardScreen(guis, true);
    }

    // the one the layout names, otherwise the one the screen was opened with
    public static @Nullable String boardOf(LayoutConfig layout, GuiSession session) {
        String pinned = layout.leaderboard();
        return pinned != null ? pinned : session.attribute(SessionKeys.LEADERBOARD, String.class);
    }

    @Override
    public void prepare(Player viewer, GuiSession session) {
        super.prepare(viewer, session);

        // a board gone back to from a search still carries the query, and must not use it
        String query = search
                ? Objects.requireNonNullElse(session.attribute(SessionKeys.SEARCH_QUERY, String.class), "")
                : "";

        if (search) {
            session.placeholders().put("query", MiniText.mini().escapeTags(query));
        }

        LayoutConfig layout = layout(session);
        String board = boardOf(layout, session);

        if (board == null || configs.leaderboards().leaderboard(board).isEmpty()) {
            guis.logger().warning("GUI '" + session.definition().id()
                    + "' has no configured leaderboard to show, it will render empty");
            return;
        }

        Ranking ranking = services.leaderboards().ranking(board);
        GuiPlaceholders.formatBoard(session.placeholders(), configs, ranking, board,
                viewer.getUniqueId(), modules.economy());

        int size = pageSize(session, ENTRY_LIST, Area.ENTRY);

        if (size == 0) {
            return;
        }

        PageResult<Entry> page = PageResult.of(matching(ranking, query), session.page(), size);

        session.page(page.page());
        session.totalPages(page.totalPages());
        session.attribute(SessionKeys.PAGE_RESULT, page);
        session.placeholders().put("current", String.valueOf(page.totalResults()));
    }

    @Override
    public void render(Player viewer, GuiSession session) {
        drawList(viewer, session, ENTRY_LIST, Area.ENTRY);
    }

    @Override
    public List<RenderEntry> entries(Player viewer, GuiSession session, String name) {
        Tiered template = layout(session).template(Template.ENTRY);
        PageResult<?> page = session.attribute(SessionKeys.PAGE_RESULT, PageResult.class);

        if (!name.equals(ENTRY_LIST) || template == null || page == null) {
            return List.of();
        }

        List<RenderEntry> entries = new ArrayList<>(page.items().size());

        for (Object item : page.items()) {
            if (item instanceof Entry entry) {
                Map<String, String> specific = new LinkedHashMap<>();
                GuiPlaceholders.formatEntry(specific, entry, services.names(), configs, modules.economy());

                entries.add(new RenderEntry(
                        template,
                        null,
                        GuiPlaceholders.combine(session, specific),
                        GuiFlags.builder(viewer).self(entry.holder().uuid()).build(),
                        entry.holder().uuid().toString(),
                        null));
            }
        }

        return entries;
    }

    private static List<Entry> matching(Ranking ranking, String query) {
        if (query.isBlank()) {
            return ranking.entries();
        }

        String needle = query.toLowerCase(Locale.ROOT);

        return ranking.entries().stream()
                .filter(entry -> contains(entry.holder().name(), needle)
                        || contains(entry.holder().nickname(), needle))
                .toList();
    }

    private static boolean contains(@Nullable String name, String needle) {
        return name != null && name.toLowerCase(Locale.ROOT).contains(needle);
    }
}