package com.ftxeven.aircore.gui.screen;

import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.core.gui.GuiSession;
import com.ftxeven.aircore.core.gui.inventory.RenderEntry;
import com.ftxeven.aircore.core.gui.render.DynamicRenderer;
import com.ftxeven.aircore.gui.PluginGuiManager;
import com.ftxeven.aircore.gui.config.LayoutConfig;
import com.ftxeven.aircore.gui.render.GuiPlaceholders;
import com.ftxeven.aircore.module.ModuleManager;
import com.ftxeven.aircore.service.ServiceManager;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.Iterator;
import java.util.List;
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

    // The one thing a screen is about. 'source' is the name a dialog body asks for it by ('source: <name>')
    protected record Featured(String source,
                              RenderEntry entry) {
    }

    // Null on a screen that isn't about one thing
    protected @Nullable Featured featured(Player viewer, GuiSession session) {
        return null;
    }

    // %target% and friends, on a screen about another player
    @Override
    public void prepare(Player viewer, GuiSession session) {
        GuiPlaceholders.write(session, services.names());
    }

    @Override
    public void render(Player viewer, GuiSession session) {
    }

    @Override
    public final @Nullable RenderEntry entry(Player viewer, GuiSession session, String source) {
        Featured featured = featured(viewer, session);

        return featured != null && featured.source().equals(source) ? featured.entry() : null;
    }

    protected LayoutConfig layout(GuiSession session) {
        return guis.layouts().of(session);
    }

    // whose data the screen shows: the target's, otherwise the viewer's own
    protected UUID owner(Player viewer, GuiSession session) {
        return GuiPlaceholders.resolveOwner(session.target(), viewer);
    }

    // returns the slots left over
    protected Iterator<Integer> drawEntries(Player viewer,
                                            GuiSession session,
                                            List<RenderEntry> entries,
                                            Iterator<Integer> slots) {
        return guis.guis().inventories().drawEntries(viewer, session, entries, slots);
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