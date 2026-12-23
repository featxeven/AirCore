package com.ftxeven.aircore.gui;

import com.ftxeven.aircore.core.gui.GuiSession;

import java.util.Locale;

// Every value this plugin keeps on a GuiSession. 'filter-*' and 'sort-*' are also written by navigation params
// ('filter:<dim>:<value>')
public final class SessionKeys {

    // What a screen shows: kept when going back to it
    public static final String ID = GuiSession.ARGUMENT_PREFIX + "id"; // the home, kit or warp it is about
    public static final String LEADERBOARD = GuiSession.ARGUMENT_PREFIX + "leaderboard";
    public static final String PAY_AMOUNT = GuiSession.ARGUMENT_PREFIX + "pay-amount";
    public static final String PREVIEW_ITEM = GuiSession.ARGUMENT_PREFIX + "preview-item";
    public static final String PREVIEW_CONTENTS = GuiSession.ARGUMENT_PREFIX + "preview-contents";
    public static final String PREVIEW_ARMOR = GuiSession.ARGUMENT_PREFIX + "preview-armor";
    public static final String PREVIEW_OFFHAND = GuiSession.ARGUMENT_PREFIX + "preview-offhand";

    public static final String SEARCH_QUERY = "search-query";

    // A live view of someone's inventory
    public static final String LIVE_HANDLE = "live-handle";
    public static final String LIVE_CONTENTS = "live-contents";
    public static final String LIVE_CAN_MODIFY = "live-can-modify";

    // The screen's live container, kept across a reopen
    public static final String CONTAINER = "live-container";

    // Set by a screen that still works with the viewer's held items, so they aren't handed back
    public static final String HOLDING_KIND = "holding-kind";

    // Worked out by a screen's 'prepare' for its 'render'
    public static final String HOME = "resolved-home";
    public static final String PAGE_RESULT = "page-result";

    private SessionKeys() {
    }

    public static String filter(String dimension) {
        return "filter-" + dimension.toLowerCase(Locale.ROOT);
    }

    public static String sort(String dimension) {
        return "sort-" + dimension.toLowerCase(Locale.ROOT);
    }
}