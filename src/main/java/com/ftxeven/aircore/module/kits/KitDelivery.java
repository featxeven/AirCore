package com.ftxeven.aircore.module.kits;

import com.ftxeven.aircore.config.MainConfig;
import com.ftxeven.aircore.model.Kit;
import com.ftxeven.aircore.module.ModuleContext;
import com.ftxeven.aircore.util.ItemDelivery;
import com.ftxeven.aircore.util.ItemStacks;
import com.ftxeven.aircore.core.message.MiniText;
import com.ftxeven.aircore.util.TimeFormatter;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextReplacementConfig;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

// moves items between kits and inventories
final class KitDelivery {

    private static final int OFFHAND = 40; // of a player's inventory
    private static final Pattern CLAIM_PLACEHOLDERS = Pattern.compile("%(owner(?:_realname)?|date|time)%");

    // 'slots' is inventory slot -> item
    private record Placement(Map<Integer, ItemStack> slots,
                             ItemStack[] leftover,
                             int missing) {}

    private final ModuleContext context;

    KitDelivery(ModuleContext context) {
        this.context = context;
    }

    // what 'player' carries, laid out as a kit
    static ItemStack[] capture(Player player) {
        ItemStack[] items = new ItemStack[Kit.TOTAL_SLOTS];

        for (int slot = 0; slot < items.length; slot++) {
            items[slot] = player.getInventory().getItem(inventorySlot(slot));
        }

        return items;
    }

    // the slots short of taking the whole kit, 0 when it fits or the rest may be dropped
    int missingSlots(Player player,
                     Kit kit) {
        if (kit.dropOnFullInventory()) {
            return 0;
        }

        PlayerInventory inventory = player.getInventory();

        return kit.exactSlots()
                ? place(inventory, kit.items()).missing()
                : ItemDelivery.shortageSlots(inventory.getStorageContents(), kit.nonEmptyItems());
    }

    // true when something ended up on the ground
    boolean deliver(Player player,
                    Kit kit) {
        ItemStack[] items = personalize(player, kit.exactSlots() ? kit.items() : kit.nonEmptyItems());

        if (kit.exactSlots()) {
            PlayerInventory inventory = player.getInventory();
            Placement placement = place(inventory, items);

            placement.slots().forEach((slot, item) -> inventory.setItem(slot, item.clone()));
            items = placement.leftover();
        }

        return items.length > 0
                && ItemDelivery.giveAll(player, items, true).result() == ItemDelivery.Result.DROPPED;
    }

    // where each item of an exact-slots kit goes, in the inventory as it is now
    private static Placement place(PlayerInventory inventory,
                                   ItemStack[] items) {
        ItemStack[] storage = inventory.getStorageContents();
        Map<Integer, ItemStack> slots = new LinkedHashMap<>();
        List<ItemStack> leftover = new ArrayList<>();

        for (int slot = 0; slot < items.length; slot++) {
            ItemStack item = items[slot];

            if (item == null) {
                continue;
            }

            int target = inventorySlot(slot);

            if (!ItemStacks.isEmpty(inventory.getItem(target))) {
                leftover.add(item);
                continue;
            }

            slots.put(target, item);

            if (target < storage.length) {
                storage[target] = item;
            }
        }

        ItemStack[] rest = leftover.toArray(ItemStack[]::new);
        int missing = rest.length == 0 ? 0 : ItemDelivery.shortageSlots(storage, rest);

        return new Placement(slots, rest, missing);
    }

    // a kit keeps the off hand before the armor, an inventory after it
    private static int inventorySlot(int kitSlot) {
        if (kitSlot < Kit.MAIN_SIZE) {
            return kitSlot;
        }

        return kitSlot == Kit.OFFHAND_SLOT ? OFFHAND : kitSlot - 1;
    }

    // %owner%, %owner_realname%, %date% and %time% in names and lore
    private ItemStack[] personalize(Player player,
                                    ItemStack[] items) {
        MainConfig.Formatting formatting = context.configs().main().formatting();
        Instant now = Instant.now();
        Map<String, String> values = new HashMap<>();

        context.services().names().cached(player).writeTo(values, "owner");
        values.put("date", TimeFormatter.date(now, formatting));
        values.put("time", TimeFormatter.time(now, formatting));

        TextReplacementConfig replacement = TextReplacementConfig.builder()
                .match(CLAIM_PLACEHOLDERS)
                .replacement((match, builder) -> MiniText.parseDynamic(values.get(match.group(1))))
                .build();

        return Arrays.stream(items)
                .map(item -> personalize(item, replacement))
                .toArray(ItemStack[]::new);
    }

    private static @Nullable ItemStack personalize(@Nullable ItemStack item,
                                                   TextReplacementConfig replacement) {
        ItemMeta meta = item != null ? item.getItemMeta() : null;

        if (meta == null || !hasPlaceholder(meta)) {
            return item;
        }

        if (meta.hasDisplayName()) {
            meta.displayName(meta.displayName().replaceText(replacement));
        }

        if (meta.hasLore()) {
            meta.lore(meta.lore().stream()
                    .map(line -> line.replaceText(replacement))
                    .toList());
        }

        ItemStack copy = item.clone();
        copy.setItemMeta(meta);

        return copy;
    }

    private static boolean hasPlaceholder(ItemMeta meta) {
        return meta.hasDisplayName() && hasPlaceholder(meta.displayName())
                || meta.hasLore() && meta.lore().stream().anyMatch(KitDelivery::hasPlaceholder);
    }

    private static boolean hasPlaceholder(Component text) {
        return CLAIM_PLACEHOLDERS.matcher(MiniText.plain(text)).find();
    }
}