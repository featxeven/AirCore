package com.ftxeven.aircore.module.chat;

import com.ftxeven.aircore.gui.GuiIds;
import com.ftxeven.aircore.gui.SessionKeys;
import com.ftxeven.aircore.gui.action.GuiActions;
import com.ftxeven.aircore.module.ModuleContext;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.service.text.PlayerText;
import com.ftxeven.aircore.util.ItemDisplay;
import com.ftxeven.aircore.util.ItemStacks;
import com.ftxeven.aircore.core.message.MiniText;
import com.ftxeven.aircore.core.message.Placeholders;
import com.ftxeven.aircore.core.util.Scheduler;
import io.papermc.paper.connection.PlayerGameConnection;
import io.papermc.paper.event.player.PlayerCustomClickEvent;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.nbt.api.BinaryTagHolder;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextReplacementConfig;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.block.ShulkerBox;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.permissions.Permissible;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

// what gets added to a typed message: clickable links, and display tags such as [item]
final class ChatDecorations {

    private static final Pattern URL = Pattern.compile(
            "(?i)\\b((?:https?://|www\\.)[-a-z0-9+&@#/%?=~_|!:,.;]*[-a-z0-9+&@#/%=~_|])");
    private static final String NAMESPACE = "aircore";
    private static final String PREFIX = "display-tag/";
    private static final int PURGE_AT = 256;

    // the tags with something to show. Any other key under display-tags is text only
    private enum Builtin {
        ITEM(true, GuiIds.PREVIEW_ITEM) {
            @Override
            boolean available(Player player) {
                return !held(player).getType().isAir();
            }

            @Override
            Map<String, Object> preview(Player player) {
                return Map.of(SessionKeys.PREVIEW_ITEM, held(player).clone());
            }
        },
        INVENTORY(false, GuiIds.PREVIEW_INVENTORY) {
            @Override
            Map<String, Object> preview(Player player) {
                PlayerInventory inventory = player.getInventory();
                Map<String, Object> shown = new HashMap<>();

                shown.put(SessionKeys.PREVIEW_CONTENTS, ItemStacks.copyAll(inventory.getContents()));
                shown.put(SessionKeys.PREVIEW_ARMOR, ItemStacks.copyAll(inventory.getArmorContents()));

                if (!inventory.getItemInOffHand().getType().isAir()) {
                    shown.put(SessionKeys.PREVIEW_OFFHAND, inventory.getItemInOffHand().clone());
                }

                return shown;
            }
        },
        ENDERCHEST(false, GuiIds.PREVIEW_ENDERCHEST) {
            @Override
            Map<String, Object> preview(Player player) {
                return Map.of(SessionKeys.PREVIEW_CONTENTS,
                        ItemStacks.copyAll(player.getEnderChest().getContents()));
            }
        },
        SHULKER(true, GuiIds.PREVIEW_SHULKER) {
            @Override
            boolean available(Player player) {
                return held(player).getItemMeta() instanceof BlockStateMeta meta
                        && meta.getBlockState() instanceof ShulkerBox;
            }

            @Override
            Map<String, Object> preview(Player player) {
                BlockStateMeta meta = (BlockStateMeta) held(player).getItemMeta();
                ShulkerBox box = (ShulkerBox) meta.getBlockState();

                return Map.of(
                        SessionKeys.PREVIEW_ITEM, held(player).clone(),
                        SessionKeys.PREVIEW_CONTENTS, ItemStacks.copyAll(box.getInventory().getContents()));
            }
        };

        private final boolean showsItem;
        private final String gui;

        Builtin(boolean showsItem, String gui) {
            this.showsItem = showsItem;
            this.gui = gui;
        }

        boolean available(Player player) {
            return true; // inventories show even when empty
        }

        // what the preview GUI is opened with
        abstract Map<String, Object> preview(Player player);

        static @Nullable Builtin of(String key) {
            for (Builtin tag : values()) {
                if (tag.name().equalsIgnoreCase(key)) {
                    return tag;
                }
            }

            return null;
        }

        static ItemStack held(Player player) {
            return player.getInventory().getItemInMainHand();
        }
    }

    // one spelling of a tag found in a message
    private record Trigger(String key,
                           String text,
                           boolean exact) {

        String regex() {
            return exact ? "(" + Pattern.quote(text) + ")" : "((?i:" + Pattern.quote(text) + "))";
        }
    }

    private record Preview(String tag,
                           UUID owner,
                           Map<String, Object> shown,
                           long expiresAt) {}

    private final ModuleContext context;
    private final ChatConfig config;
    private final ChatMessages messages;
    private final Map<String, Preview> previews = new ConcurrentHashMap<>();

    ChatDecorations(ModuleContext context,
                    ChatMessages messages) {
        this.context = context;
        this.config = context.configs().chat();
        this.messages = messages;
    }

    // Links

    Component links(Component message,
                    Permissible sender) {
        ChatConfig.Urls urls = config.urls();

        if (!urls.enabled() || urls.format().isEmpty()
                || !sender.hasPermission(Permissions.Access.URL_FORMATTING)) {
            return message;
        }

        return message.replaceText(TextReplacementConfig.builder()
                .match(URL)
                .replacement((match, builder) -> {
                    String url = match.group();
                    String href = url.regionMatches(true, 0, "http", 0, 4) ? url : "https://" + url;

                    return MiniText.parseDynamic(urls.format().replace("%url%", href));
                })
                .build());
    }

    // Display tags, on the sender's thread

    Component tags(Component message,
                   String body,
                   Player sender) {
        List<Trigger> found = triggers(sender, body);

        if (found.isEmpty()) {
            return message;
        }

        Pattern any = Pattern.compile(found.stream().map(Trigger::regex).collect(Collectors.joining("|")));

        return message.replaceText(TextReplacementConfig.builder()
                .match(any)
                .replacement((match, builder) -> {
                    for (int i = 0; i < found.size(); i++) {
                        if (match.group(i + 1) != null) {
                            return render(found.get(i).key(), sender);
                        }
                    }

                    return builder;
                })
                .build());
    }

    void click(PlayerCustomClickEvent event) {
        Key id = event.getIdentifier();

        if (!id.namespace().equals(NAMESPACE) || !id.value().startsWith(PREFIX)
                || !(event.getCommonConnection() instanceof PlayerGameConnection connection)) {
            return;
        }

        Preview preview = previews.get(id.value().substring(PREFIX.length()));

        if (preview == null) {
            return;
        }

        Player viewer = connection.getPlayer();

        if (System.currentTimeMillis() > preview.expiresAt()) {
            messages.tagExpired(viewer, preview.tag());
            return;
        }

        Builtin builtin = Builtin.of(preview.tag());

        if (builtin != null) {
            Scheduler.runEntity(viewer, () ->
                    context.plugin().guis().open(viewer, builtin.gui, preview.owner(), preview.shown()));
        }
    }

    // Internals

    // longest first, so one trigger can't swallow part of another
    private List<Trigger> triggers(Player sender,
                                   String body) {
        String lower = body.toLowerCase(Locale.ROOT);
        List<Trigger> found = new ArrayList<>();

        config.displayTags().forEach((key, tag) -> {
            Builtin builtin = Builtin.of(key);

            if (!tag.enabled()
                    || !Permissions.Access.hasDisplayTag(sender, key)
                    || builtin != null && !builtin.available(sender)) {
                return;
            }

            for (String text : tag.triggers()) {
                boolean present = !text.isEmpty() && (tag.caseSensitive()
                        ? body.contains(text)
                        : lower.contains(text.toLowerCase(Locale.ROOT)));

                if (present) {
                    found.add(new Trigger(key, text, tag.caseSensitive()));
                }
            }
        });

        found.sort(Comparator.comparingInt((Trigger trigger) -> trigger.text().length()).reversed());

        return found;
    }

    private Component render(String key,
                             Player sender) {
        ChatConfig.DisplayTag tag = config.displayTags().get(key);
        Builtin builtin = Builtin.of(key);
        Map<String, String> placeholders = context.named("player", sender);

        if (builtin != null && builtin.showsItem) {
            ItemStack held = Builtin.held(sender);
            ItemDisplay.formatInto(placeholders, "item", held, context.configs().lang());
            placeholders.put("amount", String.valueOf(held.getAmount()));
        }

        Component shown = MiniText.parseDynamic(
                PlayerText.toMini(Placeholders.apply(sender, tag.format(), placeholders)));

        return builtin != null ? clickable(shown, key, tag, builtin, sender) : shown;
    }

    private Component clickable(Component shown,
                                String key,
                                ChatConfig.DisplayTag tag,
                                Builtin builtin,
                                Player owner) {
        // a preview GUI turned off in its file leaves the tag as plain text
        if (!GuiActions.enabled(context.plugin().guis().guis(), builtin.gui)) {
            return shown;
        }

        long now = System.currentTimeMillis();

        if (previews.size() >= PURGE_AT) {
            previews.values().removeIf(preview -> now > preview.expiresAt());
        }

        String token = UUID.randomUUID().toString().replace("-", "");
        previews.put(token, new Preview(
                key, owner.getUniqueId(), builtin.preview(owner), now + tag.expiresAfter() * 1000L));

        return shown.clickEvent(ClickEvent.custom(
                Key.key(NAMESPACE, PREFIX + token), BinaryTagHolder.binaryTagHolder("{}")));
    }
}