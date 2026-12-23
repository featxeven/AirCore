package com.ftxeven.aircore.gui.container;

import com.ftxeven.aircore.core.gui.GuiManager;
import com.ftxeven.aircore.core.gui.GuiSession;
import com.ftxeven.aircore.gui.SessionKeys;
import com.ftxeven.aircore.service.inventory.InventoryHandle;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.function.Predicate;
import java.util.logging.Logger;

// Another player's inventory, or an ender chest, edited live
public final class RemoteContainer extends SlotContainer {

    // a window slot, the target's slot behind it, and what may be put there
    public record Binding(int slot,
                          int target,
                          Predicate<ItemStack> filter) {
    }

    private final GuiManager guis;
    private final Player viewer;
    private final InventoryHandle handle;
    private final List<Binding> bindings;
    private final boolean canModify;
    private final Logger logger;

    public RemoteContainer(GuiManager guis,
                           Player viewer,
                           InventoryHandle handle,
                           ItemStack[] contents,
                           List<Binding> bindings,
                           boolean canModify,
                           Logger logger) {
        super(bindings.stream().map(Binding::slot).toList());
        this.guis = guis;
        this.viewer = viewer;
        this.handle = handle;
        this.bindings = List.copyOf(bindings);
        this.canModify = canModify;
        this.logger = logger;

        load(i -> {
            int target = bindings.get(i).target();
            return target < contents.length ? contents[target] : null;
        });
    }

    // a change made by the target or by another viewer
    public void applyRemoteChange(GuiSession session,
                                  InventoryHandle.SlotChange change) {
        for (int i = 0; i < bindings.size(); i++) {
            if (bindings.get(i).target() == change.slot()) {
                set(session, i, change.item());
            }
        }
    }

    @Override
    public boolean canModify() {
        return canModify;
    }

    @Override
    protected boolean fits(int index,
                           ItemStack item) {
        return bindings.get(index).filter().test(item);
    }

    @Override
    protected void save(List<Integer> changed) {
        for (int index : changed) {
            int target = bindings.get(index).target();

            handle.set(target, item(index)).whenComplete((success, error) -> {
                if (error != null) {
                    logger.warning("Failed to sync live inventory edit (slot " + target + "): " + error.getMessage());
                } else if (!Boolean.TRUE.equals(success)) {
                    logger.warning("Live inventory edit to slot " + target
                            + " was rejected (target may have gone offline mid-edit)");
                }
            });
        }
    }

    // a reopen of the same screen carries this container over, and the handle has to stay open for it
    @Override
    public void close() {
        GuiSession current = guis.session(viewer);

        if (current == null || current.attribute(SessionKeys.CONTAINER, RemoteContainer.class) != this) {
            handle.close();
        }
    }
}