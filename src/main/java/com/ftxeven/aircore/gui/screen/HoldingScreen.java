package com.ftxeven.aircore.gui.screen;

import com.ftxeven.aircore.core.gui.GuiSession;
import com.ftxeven.aircore.gui.PluginGuiManager;
import com.ftxeven.aircore.gui.SessionKeys;
import com.ftxeven.aircore.gui.config.LayoutConfig.Area;
import com.ftxeven.aircore.gui.container.HoldingContainer;
import com.ftxeven.aircore.gui.render.GuiFlags;
import com.ftxeven.aircore.gui.render.GuiPlaceholders;
import com.ftxeven.aircore.module.economy.EconomyModule;
import com.ftxeven.aircore.module.economy.sell.SellHandler;
import com.ftxeven.aircore.service.item.HoldingKind;
import com.ftxeven.aircore.service.item.HoldingService;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.Arrays;
import java.util.Map;
import java.util.Set;

// The disposal and sell screens: the menu items are put into, and the screens that confirm what happens to them
public final class HoldingScreen extends GuiScreen {

    public static final String PLACEHOLDER_CAN_SELL = "can_sell";
    public static final String PLACEHOLDER_CAN_SELL_ALL = "can_sell_all";

    private static final int MAX_SNAPSHOT_SIZE = 54;

    private final HoldingKind kind;
    private final boolean menu;

    private HoldingScreen(PluginGuiManager guis, HoldingKind kind, boolean menu) {
        super(guis);
        this.kind = kind;
        this.menu = menu;
    }

    public static HoldingScreen menu(PluginGuiManager guis, HoldingKind kind) {
        return new HoldingScreen(guis, kind, true);
    }

    public static HoldingScreen confirmation(PluginGuiManager guis, HoldingKind kind) {
        return new HoldingScreen(guis, kind, false);
    }

    // keeps the viewer's held items with this session, so they go back once no screen uses them
    static void hold(PluginGuiManager guis,
                     Player viewer,
                     GuiSession session,
                     HoldingKind kind,
                     Set<Integer> slots) {
        HoldingContainer container = session.attribute(SessionKeys.CONTAINER, HoldingContainer.class);

        if (container == null) {
            container = new HoldingContainer(guis.guis(), viewer, guis.services().holding(), kind, slots);
            session.attribute(SessionKeys.CONTAINER, container);
        }

        session.attribute(SessionKeys.HOLDING_KIND, kind);
        session.attachLiveContainer(container);
    }

    // done in 'prepare' so that a dialog, which is never rendered, returns the items too
    @Override
    public void prepare(Player viewer, GuiSession session) {
        super.prepare(viewer, session);

        boolean selling = kind == HoldingKind.SELL;
        hold(guis, viewer, session, kind, layout(session).slots(selling ? Area.SELL : Area.DISPOSAL));

        if (selling) {
            prepareSell(viewer, session);
        } else {
            prepareDisposal(viewer, session);
        }
    }

    @Override
    public void render(Player viewer, GuiSession session) {
        HoldingContainer container = session.attribute(SessionKeys.CONTAINER, HoldingContainer.class);

        if (container != null) {
            container.reload();
            container.paint(session);
        }
    }

    // only the menu's title shows live values
    @Override
    public boolean updatesTitleInPlace() {
        return menu;
    }

    private void prepareDisposal(Player viewer, GuiSession session) {
        int selected = services.holding().count(viewer.getUniqueId(), kind);

        session.placeholders().put("amount", String.valueOf(selected));
        session.placeholders().put("amount_all", String.valueOf(selected + count(ownedStorage(viewer))));
        session.flagResolver(GuiFlags.forDisposal(viewer, services.holding()));
    }

    private void prepareSell(Player viewer, GuiSession session) {
        EconomyModule economy = modules.economy();
        SellHandler sell = economy.sell();
        boolean skipInvalid = configs.economy().gui().sell().skipInvalidItems();

        ItemStack[] selected = held(services.holding(), viewer, kind);
        ItemStack[] all = combined(selected, ownedStorage(viewer));

        SellHandler.Verdict selectedVerdict = sell.previewBatch(viewer, selected, skipInvalid);
        SellHandler.Verdict allVerdict = sell.previewBatch(viewer, all, skipInvalid);

        Map<String, String> placeholders = session.placeholders();
        GuiPlaceholders.formatSellAmount(placeholders, economy.formatter(), "worth", "tax", selectedVerdict);
        GuiPlaceholders.formatSellAmount(placeholders, economy.formatter(), "worth_all", "tax_all", allVerdict);
        placeholders.put(PLACEHOLDER_CAN_SELL, String.valueOf(GuiFlags.sellable(selectedVerdict)));
        placeholders.put(PLACEHOLDER_CAN_SELL_ALL, String.valueOf(GuiFlags.sellable(allVerdict)));

        session.flagResolver(GuiFlags.forSell(viewer, sell, selected, all, skipInvalid));
    }

    // Item helpers, shared with the actions

    public static ItemStack[] ownedStorage(Player viewer) {
        return viewer.getInventory().getStorageContents();
    }

    public static ItemStack[] held(HoldingService holding,
                                   Player viewer,
                                   HoldingKind kind) {
        return holding.snapshot(viewer.getUniqueId(), kind, MAX_SNAPSHOT_SIZE);
    }

    public static ItemStack[] combined(ItemStack[] first,
                                       ItemStack[] second) {
        ItemStack[] merged = Arrays.copyOf(first, first.length + second.length);
        System.arraycopy(second, 0, merged, first.length, second.length);
        return merged;
    }

    public static int count(ItemStack[] items) {
        int total = 0;

        for (ItemStack item : items) {
            if (item != null && !item.getType().isAir()) {
                total += item.getAmount();
            }
        }

        return total;
    }
}