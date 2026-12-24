package com.ftxeven.aircore.module.kits;

import com.ftxeven.aircore.model.Kit;
import com.ftxeven.aircore.module.ModuleContext;
import com.ftxeven.aircore.service.Denial;
import com.ftxeven.aircore.core.message.MiniText;
import com.ftxeven.aircore.util.TimeFormatter;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

// everything said about kits
public final class KitMessages {

    private final ModuleContext context;

    KitMessages(ModuleContext context) {
        this.context = context;
    }

    // %name% and %items%
    public static Map<String, String> placeholders(Kit kit) {
        return Map.of("name", kit.name(), "items", String.valueOf(kit.itemCount()));
    }

    // Refusals

    public static Denial notFound(String name) {
        return new Denial("kits.errors.not-found", Map.of("name", MiniText.mini().escapeTags(name)));
    }

    static Denial alreadyExists(String name) {
        return new Denial("kits.errors.already-exists", Map.of("name", MiniText.mini().escapeTags(name)));
    }

    static Denial noPermission(Kit kit) {
        return new Denial("kits.errors.no-permission", placeholders(kit));
    }

    static Denial oneTime(Kit kit) {
        return new Denial("kits.errors.one-time", placeholders(kit));
    }

    static Denial blockedWorld(String world) {
        return new Denial("kits.errors.blocked-world", Map.of("world", world));
    }

    static Denial inventoryFull(Kit kit,
                                int missing) {
        return new Denial("kits.errors.inventory-full",
                Map.of("name", kit.name(), "required", String.valueOf(missing)));
    }

    Denial onCooldown(Kit kit,
                      Instant until) {
        String remaining = TimeFormatter.duration(
                until, context.configs().main().formatting(), context.configs().lang());

        return new Denial("kits.errors.on-cooldown", Map.of("name", kit.name(), "cooldown", remaining));
    }

    Denial blockedWorldFor(Player recipient) {
        Map<String, String> placeholders = context.named("target", recipient);
        placeholders.put("world", recipient.getWorld().getName());

        return new Denial("kits.errors.blocked-world-for", placeholders);
    }

    Denial inventoryFullFor(Player recipient,
                            Kit kit,
                            int missing) {
        Map<String, String> placeholders = context.named("target", recipient);
        placeholders.put("name", kit.name());
        placeholders.put("required", String.valueOf(missing));

        return new Denial("kits.errors.inventory-full-for", placeholders);
    }

    // Notices

    public void claimed(Player player,
                        Kit kit,
                        boolean dropped) {
        context.send(player, "kits.claim.self", placeholders(kit));
        warnDropped(player, dropped);
    }

    // one player was given a kit: both sides hear it
    public void given(CommandSender by,
                      Player recipient,
                      Kit kit,
                      boolean dropped) {
        if (by instanceof Player player && player.getUniqueId().equals(recipient.getUniqueId())) {
            claimed(recipient, kit, dropped);
            return;
        }

        Map<String, String> placeholders = context.named("target", recipient);
        placeholders.putAll(placeholders(kit));

        context.send(by, "kits.claim.other", placeholders);
        received(by, recipient, kit, dropped);
    }

    // only the recipient's side, for giving to everyone
    public void received(CommandSender by,
                         Player recipient,
                         Kit kit,
                         boolean dropped) {
        context.feedback().notifyTarget(
                by,
                recipient.getUniqueId(),
                context.configs().lang().get("kits.claim.by"),
                placeholders(kit));
        warnDropped(recipient, dropped);
    }

    public void givenToAll(CommandSender by,
                           Kit kit) {
        context.send(by, "kits.claim.all", placeholders(kit));
    }

    public void created(CommandSender to,
                        Kit kit) {
        Map<String, String> placeholders = new LinkedHashMap<>(placeholders(kit));
        placeholders.put("cooldown", kit.oneTime()
                ? context.line("placeholders.never")
                : context.duration(context.configs().kits().cooldownSeconds(kit)));

        context.send(to, "kits.created", placeholders);
    }

    public void edited(CommandSender to,
                       Kit kit) {
        context.send(to, "kits.edited", placeholders(kit));
    }

    public void deleted(CommandSender to,
                        Kit kit) {
        context.send(to, "kits.deleted", placeholders(kit));
    }

    public void list(CommandSender viewer,
                     List<Kit> kits,
                     Predicate<Kit> claimable) {
        List<String> entries = kits.stream()
                .map(kit -> context
                        .line(claimable.test(kit) ? "kits.list.entry-available" : "kits.list.entry-unavailable")
                        .replace("%name%", kit.name()))
                .toList();

        context.sendList(viewer, "kits.list", "kits", entries, Map.of());
    }

    private void warnDropped(Player player,
                             boolean dropped) {
        if (dropped) {
            context.send(player, "kits.dropped", Map.of());
        }
    }
}