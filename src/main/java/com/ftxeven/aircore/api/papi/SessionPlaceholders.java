package com.ftxeven.aircore.api.papi;

import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.core.gui.GuiSession;
import com.ftxeven.aircore.core.gui.nav.BackLink;
import com.ftxeven.aircore.gui.PluginGuiManager;
import com.ftxeven.aircore.gui.SessionKeys;
import com.ftxeven.aircore.gui.config.LayoutConfig;
import com.ftxeven.aircore.gui.render.GuiCyclers;
import com.ftxeven.aircore.gui.screen.HoldingScreen;
import com.ftxeven.aircore.gui.screen.LeaderboardScreen;
import com.ftxeven.aircore.model.Home;
import com.ftxeven.aircore.service.PlayerService;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

// %aircore_gui_...%: about the GUI the viewer has open
final class SessionPlaceholders {

    private static final String ID_SUFFIX = "_id";
    private static final String SLOT_PREFIX = "slot_";
    private static final String SLOT_LOCKED = "locked";
    private static final String SLOT_EMPTY = "empty";

    private final PluginGuiManager guis;
    private final ConfigManager configs;
    private final PlayerService players;

    SessionPlaceholders(PluginGuiManager guis,
                        ConfigManager configs,
                        PlayerService players) {
        this.guis = guis;
        this.configs = configs;
        this.players = players;
    }

    @Nullable String resolve(Player viewer,
                             String key) {
        GuiSession session = guis.guis().session(viewer);

        if (session == null) {
            return "";
        }

        for (GuiCyclers.Kind kind : GuiCyclers.Kind.values()) {
            if (key.startsWith(kind.keyPrefix())) {
                return cyclerValue(session, kind, key.substring(kind.keyPrefix().length()));
            }
        }

        // the same numbers the GUI shows as %page% and %pages%
        GuiSession.Pagination shown = session.pagination();

        return switch (key) {
            case "id" -> session.definition().id();
            case "previous_id" -> previousId(session);
            case "page" -> String.valueOf(shown.page());
            case "pages" -> String.valueOf(shown.pages());
            case "has_next_page" -> String.valueOf(shown.page() < shown.pages());
            case "has_previous_page" -> String.valueOf(shown.page() > 1);
            case "open" -> "true";
            case "target" -> Objects.toString(session.target(), "");
            case "target_name" -> targetName(session);
            case "search" -> Objects.requireNonNullElse(
                    session.attribute(SessionKeys.SEARCH_QUERY, String.class), "");
            case "board" -> Objects.requireNonNullElse(
                    LeaderboardScreen.boardOf(guis.layouts().of(session), session), "");
            case "home" -> homeName(session);
            case HoldingScreen.PLACEHOLDER_CAN_SELL, HoldingScreen.PLACEHOLDER_CAN_SELL_ALL ->
                    session.placeholders().getOrDefault(key, "false");
            default -> key.startsWith(SLOT_PREFIX) ? slot(session, key.substring(SLOT_PREFIX.length())) : null;
        };
    }

    private String previousId(GuiSession session) {
        BackLink back = session.navBack();

        return back != null ? back.screen().guiId() : "";
    }

    private String targetName(GuiSession session) {
        UUID target = session.target();

        if (target == null) {
            return "";
        }

        Map<String, String> resolved = new HashMap<>();
        players.formatDisplayName(resolved, "target", target);

        return resolved.getOrDefault("target", "");
    }

    private String homeName(GuiSession session) {
        Home home = session.attribute(SessionKeys.HOME, Home.class);

        return home != null ? home.name() : "";
    }

    private @Nullable String cyclerValue(GuiSession session,
                                         GuiCyclers.Kind kind,
                                         String rest) {
        boolean idOnly = rest.endsWith(ID_SUFFIX);
        String id = idOnly ? rest.substring(0, rest.length() - ID_SUFFIX.length()) : rest;
        GuiCyclers.Dimension dimension = GuiCyclers.find(kind, id);

        if (dimension == null) {
            return null;
        }

        String selected = session.attribute(dimension.attribute(), String.class);

        if (selected == null) {
            return "";
        }

        return idOnly ? selected : dimension.options(configs).getOrDefault(selected, selected);
    }

    private @Nullable String slot(GuiSession session,
                                  String index) {
        int slot;

        try {
            slot = Integer.parseInt(index);
        } catch (NumberFormatException e) {
            return null; // not a slot index
        }

        GuiSession.DynamicSlot drawn = session.dynamicSlot(slot);

        if (drawn != null) {
            return Objects.requireNonNullElse(drawn.kind(), "");
        }

        LayoutConfig layout = guis.layouts().of(session);

        if (!layout.slots(LayoutConfig.Area.HOME).contains(slot)) {
            return "";
        }

        return layout.availableSlots().enabled() ? SLOT_LOCKED : SLOT_EMPTY;
    }
}