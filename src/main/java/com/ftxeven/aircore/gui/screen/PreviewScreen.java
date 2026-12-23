package com.ftxeven.aircore.gui.screen;

import com.ftxeven.aircore.core.gui.GuiSession;
import com.ftxeven.aircore.gui.PluginGuiManager;
import com.ftxeven.aircore.gui.SessionKeys;
import com.ftxeven.aircore.gui.config.LayoutConfig;
import com.ftxeven.aircore.gui.config.LayoutConfig.Area;
import com.ftxeven.aircore.gui.render.GuiFlags;
import com.ftxeven.aircore.model.Kit;
import com.ftxeven.aircore.module.kits.KitClaimMessages;
import com.ftxeven.aircore.util.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.Optional;

// A look at items that can't be touched: a shared item or inventory, or what a kit holds
public final class PreviewScreen extends GuiScreen {

    public enum Type {
        ITEM,
        INVENTORY,
        ENDERCHEST,
        SHULKER,
        KIT
    }

    private final Type type;

    public PreviewScreen(PluginGuiManager guis, Type type) {
        super(guis);
        this.type = type;
    }

    @Override
    public void prepare(Player viewer, GuiSession session) {
        super.prepare(viewer, session);

        if (type == Type.KIT) {
            prepareKit(viewer, session);
            return;
        }

        ItemStack item = session.attribute(SessionKeys.PREVIEW_ITEM, ItemStack.class);

        if (item != null) {
            ItemDisplay.formatInto(session.placeholders(), "item", item, configs.lang());
            session.placeholders().put("amount", String.valueOf(item.getAmount()));
        }
    }

    @Override
    public void render(Player viewer, GuiSession session) {
        LayoutConfig layout = layout(session);

        switch (type) {
            case ITEM -> {
                ItemStack item = session.attribute(SessionKeys.PREVIEW_ITEM, ItemStack.class);
                layout.slots(Area.ITEM).forEach(slot -> place(session, slot, item));
            }
            case INVENTORY -> renderInventory(session, layout);
            case ENDERCHEST -> placeAll(session, contents(session), layout.slots(Area.ENDERCHEST));
            case SHULKER -> placeAll(session, contents(session), layout.slots(Area.SHULKER));
            case KIT -> kit(session).ifPresent(kit ->
                    placeAll(session, kit.nonEmptyItems(), layout.slots(Area.PREVIEW)));
        }
    }

    private void renderInventory(GuiSession session, LayoutConfig layout) {
        ItemStack[] contents = contents(session);

        if (contents != null) {
            int split = Math.min(9, contents.length);

            placeAll(session, Arrays.copyOfRange(contents, 0, split), layout.slots(Area.HOTBAR));
            placeAll(session, Arrays.copyOfRange(contents, split, contents.length), layout.slots(Area.STORAGE));
        }

        placeAll(session, session.attribute(SessionKeys.PREVIEW_ARMOR, ItemStack[].class), layout.slots(Area.ARMOR));

        ItemStack offhand = session.attribute(SessionKeys.PREVIEW_OFFHAND, ItemStack.class);
        layout.slots(Area.OFFHAND).stream().findFirst().ifPresent(slot -> place(session, slot, offhand));
    }

    private static ItemStack @Nullable [] contents(GuiSession session) {
        return session.attribute(SessionKeys.PREVIEW_CONTENTS, ItemStack[].class);
    }

    // Kits

    private void prepareKit(Player viewer, GuiSession session) {
        Kit kit = kit(session).orElse(null);

        session.flagResolver(GuiFlags.forKit(viewer, modules.kits(), kit));

        if (kit != null) {
            session.placeholders().putAll(KitClaimMessages.claimedPlaceholders(kit));
        } else {
            guis.logger().warning("GUI '" + session.definition().id()
                    + "' was opened without a registered kit, there is nothing to preview");
        }
    }

    private Optional<Kit> kit(GuiSession session) {
        String id = session.attribute(SessionKeys.ID, String.class);
        return id != null ? modules.kits().find(id) : Optional.empty();
    }
}