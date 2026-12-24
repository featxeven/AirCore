package com.ftxeven.aircore.command.player.utilities;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.config.MainConfig;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.service.Outcome;
import com.ftxeven.aircore.service.text.PlayerText;
import com.ftxeven.aircore.service.text.TextRules;
import com.ftxeven.aircore.core.message.MiniText;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.*;

// "/itemname <set|reset>" and "/itemlore <add|set|remove|clear>"
public final class ItemTextCommand extends BaseCommand {

    private final Field field;

    private ItemTextCommand(Context ctx,
                            String key,
                            Field field) {
        super(ctx, key);
        this.field = field;
    }

    public static ItemTextCommand displayName(Context ctx) {
        return new ItemTextCommand(ctx, "itemname", Field.NAME);
    }

    public static ItemTextCommand lore(Context ctx) {
        return new ItemTextCommand(ctx, "itemlore", Field.LORE);
    }

    @Override
    public boolean playerOnly() {
        return true;
    }

    @Override
    public Arity arity(CommandSender sender,
                       String[] args) {
        return switch (action(args)) {
            case "add" -> Arity.atLeast(2);
            case "set" -> Arity.atLeast(field == Field.NAME ? 2 : 3);
            case "remove" -> Arity.exactly(2);
            case "reset", "clear" -> Arity.exactly(1);
            default -> Arity.atLeast(1);
        };
    }

    @Override
    public void execute(Invocation invocation) {
        Player player = invocation.player();
        String action = action(invocation.args());

        if (action.isEmpty()) {
            sendUsage(invocation);
            return;
        }

        ItemStack item = player.getInventory().getItemInMainHand();

        if (item.getType().isAir()) {
            reply(player, "errors.no-item", Map.of());
            return;
        }

        ItemMeta meta = item.getItemMeta();
        Optional<Done> result = field == Field.NAME
                ? rename(player, action, meta, invocation.args())
                : editLore(player, action, meta, invocation.args());

        result.ifPresent(done -> {
            item.setItemMeta(meta);
            completeCooldown(invocation);
            reply(player, done.suffix(), done.placeholders());
        });
    }

    // Editing

    private Optional<Done> rename(Player player,
                                  String action,
                                  ItemMeta meta,
                                  String[] args) {
        if (action.equals("reset")) {
            if (!meta.hasDisplayName()) {
                return reject(player, "errors.not-set", Map.of());
            }

            meta.displayName(null);
            return Optional.of(new Done("reset", Map.of()));
        }

        return validated(player, joinArgs(args, 1)).map(text -> {
            meta.displayName(text.component());
            return new Done("set", Map.of("name", text.tagged()));
        });
    }

    private Optional<Done> editLore(Player player,
                                    String action,
                                    ItemMeta meta,
                                    String[] args) {
        List<Component> lore = meta.lore() == null ? new ArrayList<>() : new ArrayList<>(meta.lore());
        String suffix;
        int line = 0;

        switch (action) {
            case "add" -> {
                int limit = configs().main().utilityDefaults().itemLore().maxLines();

                if (limit >= 0 && lore.size() >= limit) {
                    return reject(player, "errors.limit-reached",
                            Map.of("count", String.valueOf(lore.size()), "limit", String.valueOf(limit)));
                }

                Optional<Text> text = validated(player, joinArgs(args, 1));

                if (text.isEmpty()) {
                    return Optional.empty();
                }

                lore.add(text.get().component());
                line = lore.size();
                suffix = "added";
            }
            case "set", "remove" -> {
                if (lore.isEmpty()) {
                    return reject(player, "errors.no-lore", Map.of());
                }

                line = lineNumber(args[1]);

                if (line < 1 || line > lore.size()) {
                    return reject(player, "errors.invalid-line",
                            Map.of("line", escapeUserInput(args[1]), "count", String.valueOf(lore.size())));
                }

                if (action.equals("remove")) {
                    lore.remove(line - 1);
                    suffix = "removed";
                } else {
                    Optional<Text> text = validated(player, joinArgs(args, 2));

                    if (text.isEmpty()) {
                        return Optional.empty();
                    }

                    lore.set(line - 1, text.get().component());
                    suffix = "set";
                }
            }
            default -> {
                if (lore.isEmpty()) {
                    return reject(player, "errors.no-lore", Map.of());
                }

                lore.clear();
                suffix = "cleared";
            }
        }

        meta.lore(lore.isEmpty() ? null : lore);
        return Optional.of(new Done(suffix, Map.of("line", String.valueOf(line))));
    }

    // Text

    // the typed text as it goes on the item. Empty once the player has been told why it was rejected
    private Optional<Text> validated(Player player,
                                     String raw) {
        String tagged = PlayerText.sanitize(
                raw,
                configs().main().formatting().messageFormat(),
                player
        ).strip();

        Component component;
        String plain;

        try {
            component = MiniText.mini().deserialize(tagged);
            plain = MiniText.plain(component);
        } catch (Exception e) {
            return invalid(player, raw);
        }

        if (plain.isBlank()) {
            return invalid(player, raw);
        }

        Outcome<String> checked = textRules().check(
                plain, player, field.blacklistBypass, services().profanity(), field.errors());

        if (services().notices().report(player, checked)) {
            return Optional.empty();
        }

        Component styled = rules().italic()
                ? component
                : component.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);

        return Optional.of(new Text(styled, tagged));
    }

    private Optional<Text> invalid(Player player,
                                   String raw) {
        return reject(player, "errors.invalid", Map.of("text", escapeUserInput(raw.strip())));
    }

    private TextRules textRules() {
        return rules().rules();
    }

    private MainConfig.ItemText rules() {
        MainConfig.UtilityDefaults defaults = configs().main().utilityDefaults();

        return field == Field.NAME ? defaults.itemName() : defaults.itemLore().text();
    }

    // Replies

    private <T> Optional<T> reject(Player player,
                                   String suffix,
                                   Map<String, String> placeholders) {
        reply(player, suffix, placeholders);
        return Optional.empty();
    }

    private void reply(Player player,
                       String suffix,
                       Map<String, String> placeholders) {
        feedback().send(player, field.langBase + "." + suffix, placeholders);
    }

    private static int lineNumber(String typed) {
        try {
            return Integer.parseInt(typed);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    // Types

    private enum Field {
        NAME("utilities.itemname", Permissions.Bypass.ITEM_NAME_BLACKLIST),
        LORE("utilities.itemlore", Permissions.Bypass.ITEM_LORE_BLACKLIST);

        private final String langBase;
        private final String blacklistBypass;

        Field(String langBase,
              String blacklistBypass) {
            this.langBase = langBase;
            this.blacklistBypass = blacklistBypass;
        }

        private TextRules.Keys errors() {
            return new TextRules.Keys(
                    langBase + ".errors.too-long",
                    langBase + ".errors.invalid",
                    langBase + ".errors.profanity");
        }
    }

    private record Text(Component component,
                        String tagged) {}

    // a successful edit: which line to send
    private record Done(String suffix,
                        Map<String, String> placeholders) {}
}