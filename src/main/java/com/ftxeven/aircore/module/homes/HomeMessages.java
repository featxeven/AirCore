package com.ftxeven.aircore.module.homes;

import com.ftxeven.aircore.model.Home;
import com.ftxeven.aircore.module.ModuleContext;
import com.ftxeven.aircore.module.teleport.Teleport;
import com.ftxeven.aircore.permission.PermissionTiers;
import com.ftxeven.aircore.service.Denial;
import com.ftxeven.aircore.service.text.TextRules;
import com.ftxeven.aircore.core.message.MiniText;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Map;
import java.util.UUID;

// everything said about homes
public final class HomeMessages {

    static final TextRules.Keys NAME_ERRORS = new TextRules.Keys(
            "homes.errors.name-too-long",
            "homes.errors.invalid-name",
            "homes.errors.profanity");

    private final ModuleContext context;

    HomeMessages(ModuleContext context) {
        this.context = context;
    }

    // Refusals

    public static Denial notFound(String name) {
        return new Denial("homes.errors.not-found", Map.of("name", safe(name)));
    }

    public Denial notFoundFor(UUID owner,
                              String name) {
        Map<String, String> placeholders = context.named("target", owner);
        placeholders.put("name", safe(name));

        return new Denial("homes.errors.not-found-for", placeholders);
    }

    static Denial noHomes() {
        return new Denial("homes.list.empty");
    }

    static Denial alreadyExists(String name) {
        return new Denial("homes.errors.already-exists", Map.of("name", safe(name)));
    }

    static Denial blockedWorld(String world) {
        return new Denial("homes.errors.blocked-world", Map.of("world", world));
    }

    Denial limitReached(int count,
                        int limit) {
        return new Denial("homes.errors.limit-reached", Map.of(
                "count", String.valueOf(count),
                "limit", PermissionTiers.display(limit, context.configs().lang())));
    }

    // Notices

    public void saved(Player player,
                      HomesModule.Saved saved) {
        context.send(player, saved.overwritten() ? "homes.overwritten" : "homes.created", Map.of(
                "name", safe(saved.home().name()),
                "count", String.valueOf(saved.count()),
                "limit", PermissionTiers.display(saved.limit(), context.configs().lang())));
    }

    // tells whoever deleted it, and the owner when that is someone else
    public void deleted(CommandSender by,
                        UUID owner,
                        String name) {
        if (by instanceof Player player && player.getUniqueId().equals(owner)) {
            context.send(by, "homes.deleted.self", Map.of("name", safe(name)));
            return;
        }

        Map<String, String> placeholders = context.named("target", owner);
        placeholders.put("name", safe(name));

        context.send(by, "homes.deleted.other", placeholders);
        context.feedback().notifyTarget(
                by,
                owner,
                context.configs().lang().get("homes.deleted.by"),
                Map.of("name", safe(name)));
    }

    public void list(CommandSender viewer,
                     UUID owner,
                     List<Home> homes) {
        List<String> entries = homes.stream()
                .map(home -> context.line("homes.list.entry").replace("%name%", safe(home.name())))
                .toList();

        context.sendList(viewer, "homes.list", "homes", entries, context.named("target", owner));
    }

    // what the mover hears about a trip to 'home'
    Teleport describe(Teleport teleport,
                      Player mover,
                      Home home) {
        boolean own = home.owner().equals(mover.getUniqueId());

        if (!own) {
            teleport.with(context.named("target", home.owner()));
        }

        return teleport.with("name", safe(home.name()))
                .messages(
                        own ? "homes.teleported.self" : "homes.teleported.other",
                        own ? "homes.cancelled.self" : "homes.cancelled.other");
    }

    Teleport describeBed(Teleport teleport) {
        return teleport.messages("homes.teleported.bed", "homes.cancelled.bed");
    }

    private static String safe(String name) {
        return MiniText.mini().escapeTags(name);
    }
}