package com.ftxeven.aircore.gui.container;

import com.ftxeven.aircore.core.gui.GuiManager;
import com.ftxeven.aircore.core.gui.GuiSession;
import com.ftxeven.aircore.gui.SessionKeys;
import com.ftxeven.aircore.service.holding.HoldingKind;
import com.ftxeven.aircore.service.holding.HoldingService;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.Collection;
import java.util.List;

// What a viewer has put aside to sell or dispose of. The holding service is the truth
public final class HoldingContainer extends SlotContainer {

    private final GuiManager guis;
    private final Player viewer;
    private final HoldingService holding;
    private final HoldingKind kind;

    public HoldingContainer(GuiManager guis,
                            Player viewer,
                            HoldingService holding,
                            HoldingKind kind,
                            Collection<Integer> slots) {
        super(slots);
        this.guis = guis;
        this.viewer = viewer;
        this.holding = holding;
        this.kind = kind;
    }

    // an action may have sold or disposed of what this showed, so it is read again before it is drawn
    public void reload() {
        ItemStack[] held = holding.snapshot(viewer.getUniqueId(), kind, size());
        load(i -> held[i]);
    }

    @Override
    public boolean canModify() {
        return size() > 0;
    }

    @Override
    protected void save(List<Integer> changed) {
        holding.store(viewer.getUniqueId(), kind, contents());
    }

    // everything goes back unless the screen taking over keeps the same items
    @Override
    public void close() {
        GuiSession current = guis.session(viewer);

        if (current == null || current.attribute(SessionKeys.HOLDING_KIND, HoldingKind.class) != kind) {
            holding.giveBack(viewer, kind);
        }
    }
}