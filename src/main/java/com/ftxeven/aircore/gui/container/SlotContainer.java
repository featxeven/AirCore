package com.ftxeven.aircore.gui.container;

import com.ftxeven.aircore.core.gui.GuiSession;
import com.ftxeven.aircore.core.gui.inventory.Surface;
import com.ftxeven.aircore.core.gui.inventory.LiveContainer;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.IntFunction;

// Window slots that hold real items kept somewhere else. Subclasses say where
public abstract class SlotContainer implements LiveContainer {

    private final List<Integer> slots; // in the order a shift-click fills them
    private final ItemStack[] items; // what each slot holds, by position in 'slots'
    private final Map<Integer, ItemStack> background = new HashMap<>(); // what an empty slot shows, by slot
    private @Nullable Surface painted;

    protected SlotContainer(Collection<Integer> slots) {
        this.slots = List.copyOf(slots);
        this.items = new ItemStack[this.slots.size()];
    }

    // draws what is held over what the file drew there. Only called from a screen's 'render'
    public final void paint(GuiSession session) {
        Surface surface = session.surface();
        painted = surface;

        for (int i = 0; i < slots.size(); i++) {
            int slot = slots.get(i);

            if (inWindow(surface, slot)) {
                background.put(slot, copy(surface.getInventory().getItem(slot)));
                show(session, i);
            }
        }
    }

    // LiveContainer

    @Override
    public final boolean isBound(int slot) {
        return slots.contains(slot);
    }

    @Override
    public final boolean accepts(int slot,
                                 @Nullable ItemStack incoming) {
        int index = slots.indexOf(slot);
        return index >= 0 && (isEmpty(incoming) || fits(index, incoming));
    }

    @Override
    public final boolean isBacked(int slot) {
        int index = slots.indexOf(slot);
        return index >= 0 && items[index] != null;
    }

    @Override
    public final @Nullable ItemStack receive(GuiSession session,
                                             ItemStack incoming) {
        ItemStack remaining = incoming.clone();
        List<Integer> changed = new ArrayList<>();

        // matching stacks are topped up before anything takes an empty slot
        for (int i = 0; i < items.length && remaining.getAmount() > 0; i++) {
            ItemStack current = items[i];

            if (current != null && current.isSimilar(remaining) && current.getAmount() < current.getMaxStackSize()) {
                int moved = Math.min(current.getMaxStackSize() - current.getAmount(), remaining.getAmount());

                set(session, i, current.asQuantity(current.getAmount() + moved));
                remaining.setAmount(remaining.getAmount() - moved);
                changed.add(i);
            }
        }

        for (int i = 0; i < items.length && remaining.getAmount() > 0; i++) {
            if (items[i] == null && fits(i, remaining)) {
                int moved = Math.min(remaining.getMaxStackSize(), remaining.getAmount());

                set(session, i, remaining.asQuantity(moved));
                remaining.setAmount(remaining.getAmount() - moved);
                changed.add(i);
            }
        }

        if (!changed.isEmpty()) {
            save(changed);
        }

        return remaining.getAmount() > 0 ? remaining : null;
    }

    @Override
    public final void placeDirect(GuiSession session,
                                  int slot,
                                  ItemStack incoming) {
        int index = slots.indexOf(slot);

        if (index >= 0) {
            set(session, index, incoming);
            save(List.of(index));
        }
    }

    @Override
    public final void reconcile(GuiSession session) {
        Surface surface = painted;

        // nothing to read back from a window this never drew on, such as a dialog's
        if (surface == null || surface != session.surface()) {
            return;
        }

        List<Integer> changed = new ArrayList<>();

        for (int i = 0; i < slots.size(); i++) {
            int slot = slots.get(i);

            if (!inWindow(surface, slot)) {
                continue;
            }

            ItemStack shown = copy(surface.getInventory().getItem(slot));
            ItemStack current = items[i] == null && Objects.equals(shown, background.get(slot)) ? null : shown;

            if (!Objects.equals(current, items[i])) {
                set(session, i, current);
                changed.add(i);
            }
        }

        if (!changed.isEmpty()) {
            save(changed);
        }
    }

    // For subclasses

    // writes the slots at these positions back to where they came from
    protected abstract void save(List<Integer> changed);

    protected boolean fits(int index,
                           ItemStack item) {
        return true;
    }

    protected final int size() {
        return items.length;
    }

    protected final @Nullable ItemStack item(int index) {
        return items[index];
    }

    protected final ItemStack[] contents() {
        return items.clone();
    }

    // takes what the source holds, without drawing it
    protected final void load(IntFunction<ItemStack> source) {
        for (int i = 0; i < items.length; i++) {
            items[i] = copy(source.apply(i));
        }
    }

    // holds 'item' from now on and draws it. Saving is up to the caller
    protected final void set(GuiSession session,
                             int index,
                             @Nullable ItemStack item) {
        items[index] = copy(item);
        show(session, index);
    }

    // Helpers

    private void show(GuiSession session,
                      int index) {
        Surface surface = painted;
        int slot = slots.get(index);

        if (surface == null || surface != session.surface() || !inWindow(surface, slot)) {
            return;
        }

        surface.getInventory().setItem(slot, copy(items[index] != null ? items[index] : background.get(slot)));
        session.claim(slot);
    }

    private static boolean inWindow(Surface surface,
                                    int slot) {
        return slot < surface.getInventory().getSize();
    }

    private static boolean isEmpty(@Nullable ItemStack item) {
        return item == null || item.getType().isAir();
    }

    private static @Nullable ItemStack copy(@Nullable ItemStack item) {
        return isEmpty(item) ? null : item.clone();
    }
}