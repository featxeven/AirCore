package com.ftxeven.aircore.gui.screen;

import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.core.gui.GuiSession;
import com.ftxeven.aircore.core.gui.render.DynamicRenderer;
import com.ftxeven.aircore.gui.PluginGuiManager;
import com.ftxeven.aircore.gui.config.LayoutConfig;
import com.ftxeven.aircore.gui.config.LayoutConfig.Area;
import com.ftxeven.aircore.gui.render.GuiPlaceholders;
import com.ftxeven.aircore.module.ModuleManager;
import com.ftxeven.aircore.service.ServiceManager;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.Iterator;
import java.util.Set;
import java.util.UUID;

// What every screen of this plugin shares
public abstract class GuiScreen implements DynamicRenderer {

    protected final PluginGuiManager guis;
    protected final ConfigManager configs;
    protected final ServiceManager services;
    protected final ModuleManager modules;

    protected GuiScreen(PluginGuiManager guis) {
        this.guis = guis;
        this.configs = guis.configs();
        this.services = guis.services();
        this.modules = guis.modules();
    }

    // %target% and friends, on a screen about another player
    @Override
    public void prepare(Player viewer, GuiSession session) {
        GuiPlaceholders.write(session, services.names());
    }

    @Override
    public void render(Player viewer, GuiSession session) {
    }

    protected LayoutConfig layout(GuiSession session) {
        return guis.layouts().of(session);
    }

    // whose data the screen shows: the target's, otherwise the viewer's own
    protected UUID owner(Player viewer, GuiSession session) {
        return GuiPlaceholders.resolveOwner(session.target(), viewer);
    }

    // how many entries of the list 'name' one page holds, an inventory having the slots of 'area' for it
    protected int pageSize(GuiSession session, String name, Area area) {
        return session.pageSize(name, layout(session).slots(area).size());
    }

    // draws the list 'name' into the slots of 'area'
    protected void drawList(Player viewer, GuiSession session, String name, Area area) {
        guis.guis().inventories().drawEntries(viewer, session, entries(viewer, session, name),
                layout(session).slots(area).iterator());
    }

    // a real item, drawn as it is over whatever the file puts in that slot
    protected static void place(GuiSession session,
                                int slot,
                                @Nullable ItemStack item) {
        if (item != null && !item.getType().isAir() && session.surface().contains(slot)) {
            session.surface().set(slot, item.clone());
            session.claim(slot);
        }
    }

    // the items in order, one per slot
    protected static void placeAll(GuiSession session,
                                   ItemStack @Nullable [] items,
                                   Set<Integer> slots) {
        if (items == null) {
            return;
        }

        Iterator<Integer> free = slots.iterator();

        for (int i = 0; i < items.length && free.hasNext(); i++) {
            place(session, free.next(), items[i]);
        }
    }
}