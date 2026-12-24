package com.ftxeven.aircore.gui;

// GUI files the code opens or draws into. Each one has to match a path under guis/
public final class GuiIds {

    // Homes
    public static final String HOMES = "homes/homes_player";
    public static final String PLAYER_HOMES = "homes/homes_target";
    public static final String HOME_SEARCH = "homes/homes_search";
    public static final String CUSTOMIZE_HOME = "homes/homes_customize";
    public static final String CONFIRM_HOME = "homes/confirm_teleport";
    public static final String CONFIRM_PLAYER_HOME = CONFIRM_HOME;
    public static final String CONFIRM_DELETE_HOME = "homes/confirm_delete";

    // Kits
    public static final String KITS = "kits/main";
    public static final String KIT_PREVIEW = "kits/kit_preview";
    public static final String CONFIRM_KIT = "kits/confirm_claim";

    // Teleport
    public static final String WARPS = "teleport/warps/main";
    public static final String CONFIRM_WARP = "teleport/warps/confirm_teleport";
    public static final String CONFIRM_BACK = "teleport/back/confirm_teleport";
    public static final String CONFIRM_TPA = "teleport/requests/confirm_tpa";
    public static final String CONFIRM_TPAHERE = "teleport/requests/confirm_tpahere";
    public static final String CONFIRM_TPAHERE_ALL = "teleport/requests/confirm_tpahere_all";

    // Economy
    public static final String BALTOP = "leaderboards/baltop";
    public static final String LEADERBOARD_SEARCH = "leaderboards/search";
    public static final String SELL = "economy/sell/main";
    public static final String CONFIRM_SELL = "economy/sell/confirm_selected";
    public static final String CONFIRM_SELL_ALL = "economy/sell/confirm_all";
    public static final String WORTH = "economy/sell/worth";
    public static final String WORTH_SEARCH = "economy/sell/worth_search";
    public static final String CONFIRM_PAY = "economy/pay/confirm_pay";

    // Utilities
    public static final String DISPOSAL = "utilities/disposal/main";
    public static final String CONFIRM_DISPOSE = "utilities/disposal/confirm_selected";
    public static final String CONFIRM_DISPOSE_ALL = "utilities/disposal/confirm_all";
    public static final String INVSEE_INVENTORY = "utilities/invsee/inventory";
    public static final String INVSEE_ENDERCHEST = "utilities/invsee/endersee";
    public static final String ENDERCHEST = "utilities/invsee/enderchest";
    public static final String CONFIRM_CLEARINVENTORY = "utilities/clear/confirm";
    public static final String CONFIRM_CLEARINVENTORY_ALL = "utilities/clear/confirm_all";

    // Chat display tags
    public static final String PREVIEW_ITEM = "chat/display_tags/item";
    public static final String PREVIEW_INVENTORY = "chat/display_tags/inventory";
    public static final String PREVIEW_ENDERCHEST = "chat/display_tags/enderchest";
    public static final String PREVIEW_SHULKER = "chat/display_tags/shulker";

    private GuiIds() {
    }
}