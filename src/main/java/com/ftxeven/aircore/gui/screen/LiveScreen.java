package com.ftxeven.aircore.gui.screen;

import com.ftxeven.aircore.core.gui.GuiSession;
import com.ftxeven.aircore.gui.PluginGuiManager;
import com.ftxeven.aircore.gui.SessionKeys;
import com.ftxeven.aircore.gui.config.LayoutConfig;
import com.ftxeven.aircore.gui.config.LayoutConfig.Area;
import com.ftxeven.aircore.gui.container.RemoteContainer;
import com.ftxeven.aircore.gui.container.RemoteContainer.Binding;
import com.ftxeven.aircore.service.inventory.InventoryHandle;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

// Another player's inventory or an ender chest, as real items that can be moved
public final class LiveScreen extends GuiScreen {

    // where each part starts in a player's inventory
    private static final int HOTBAR = 0;
    private static final int STORAGE = 9;
    private static final int ARMOR = 36;
    private static final int OFFHAND = 40;

    // the order of 'armor-slots'
    private static final List<EquipmentSlot> ARMOR_ORDER =
            List.of(EquipmentSlot.FEET, EquipmentSlot.LEGS, EquipmentSlot.CHEST, EquipmentSlot.HEAD);

    private final boolean enderChest;

    private LiveScreen(PluginGuiManager guis, boolean enderChest) {
        super(guis);
        this.enderChest = enderChest;
    }

    public static LiveScreen inventory(PluginGuiManager guis) {
        return new LiveScreen(guis, false);
    }

    public static LiveScreen enderChest(PluginGuiManager guis) {
        return new LiveScreen(guis, true);
    }

    @Override
    public void prepare(Player viewer, GuiSession session) {
        super.prepare(viewer, session);

        RemoteContainer container = session.attribute(SessionKeys.CONTAINER, RemoteContainer.class);

        if (container == null) {
            container = create(viewer, session);

            if (container == null) {
                return;
            }

            session.attribute(SessionKeys.CONTAINER, container);
        }

        session.attachLiveContainer(container);
    }

    @Override
    public void render(Player viewer, GuiSession session) {
        RemoteContainer container = session.attribute(SessionKeys.CONTAINER, RemoteContainer.class);

        if (container != null) {
            container.paint(session);
        }
    }

    private @Nullable RemoteContainer create(Player viewer, GuiSession session) {
        InventoryHandle handle = session.attribute(SessionKeys.LIVE_HANDLE, InventoryHandle.class);
        ItemStack[] contents = session.attribute(SessionKeys.LIVE_CONTENTS, ItemStack[].class);

        if (handle == null || contents == null) {
            guis.logger().warning("GUI '" + session.definition().id() + "' opened for " + viewer.getName()
                    + " without an InventoryHandle attached");
            return null;
        }

        LayoutConfig layout = layout(session);
        List<Binding> bindings = enderChest
                ? sequential(layout.slots(Area.ENDERCHEST), 0)
                : inventoryBindings(layout, session.definition().id());

        return new RemoteContainer(
                guis.guis(),
                viewer,
                handle,
                contents,
                bindings,
                Boolean.TRUE.equals(session.attribute(SessionKeys.LIVE_CAN_MODIFY, Boolean.class)),
                guis.logger());
    }

    // listed in the order a shift-click fills them
    private List<Binding> inventoryBindings(LayoutConfig layout, String guiId) {
        List<Binding> bindings = new ArrayList<>();
        List<Integer> armor = List.copyOf(layout.slots(Area.ARMOR));

        if (armor.size() == ARMOR_ORDER.size()) {
            for (int i = 0; i < armor.size(); i++) {
                EquipmentSlot worn = ARMOR_ORDER.get(i);
                bindings.add(new Binding(armor.get(i), ARMOR + i, item -> wearable(item.getType(), worn)));
            }
        } else if (!armor.isEmpty()) {
            guis.logger().warning("GUI '" + guiId + "' has " + armor.size() + " armor-slots, expected 4 "
                    + "(boots, leggings, chestplate, helmet): armor slots will be inert");
        }

        bindings.addAll(sequential(layout.slots(Area.OFFHAND), OFFHAND));
        bindings.addAll(sequential(layout.slots(Area.HOTBAR), HOTBAR));
        bindings.addAll(sequential(layout.slots(Area.STORAGE), STORAGE));

        return bindings;
    }

    private static List<Binding> sequential(Set<Integer> slots, int target) {
        List<Binding> bindings = new ArrayList<>(slots.size());

        for (int slot : slots) {
            bindings.add(new Binding(slot, target++, item -> true));
        }

        return bindings;
    }

    private static boolean wearable(Material material, EquipmentSlot slot) {
        String name = material.name();

        return switch (slot) {
            case HEAD -> name.endsWith("_HELMET") || name.endsWith("_HEAD") || name.endsWith("_SKULL")
                    || material == Material.CARVED_PUMPKIN;
            case CHEST -> name.endsWith("_CHESTPLATE") || material == Material.ELYTRA;
            case LEGS -> name.endsWith("_LEGGINGS");
            case FEET -> name.endsWith("_BOOTS");
            default -> false;
        };
    }
}