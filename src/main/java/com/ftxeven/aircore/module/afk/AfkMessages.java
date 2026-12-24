package com.ftxeven.aircore.module.afk;

import com.ftxeven.aircore.core.message.Messenger;
import com.ftxeven.aircore.core.message.Messenger.Message;
import com.ftxeven.aircore.module.ModuleContext;
import com.ftxeven.aircore.service.Denial;
import com.ftxeven.aircore.service.text.TextRules;
import com.ftxeven.aircore.core.message.MiniText;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.UUID;

// everything said about being afk
final class AfkMessages {

    static final TextRules.Keys REASON_ERRORS = new TextRules.Keys(
            "afk.errors.too-long",
            "afk.errors.profanity",
            "afk.errors.profanity");

    private final ModuleContext context;

    AfkMessages(ModuleContext context) {
        this.context = context;
    }

    static Denial restricted(String world) {
        return new Denial("errors.general.world-restricted", Map.of("world", world));
    }

    void enabled(Player player,
                 AfkModule.Session session) {
        announce(player, "afk.enabled", session);
    }

    void disabled(Player player,
                  AfkModule.Session session) {
        announce(player, "afk.disabled", session);
    }

    void interaction(CommandSender to,
                     UUID target,
                     AfkModule.Session session) {
        context.send(to, "afk.interaction", placeholders(target, session));
    }

    // as players see it
    String reason(AfkModule.Session session) {
        return session.reason().isEmpty()
                ? context.line("placeholders.no-reason")
                : MiniText.mini().escapeTags(session.reason());
    }

    // without formatting, for commands and conditions
    String plainReason(AfkModule.Session session) {
        return session.reason().isEmpty()
                ? MiniText.plain(context.line("placeholders.no-reason"))
                : session.reason();
    }

    void writeTime(Map<String, String> placeholders,
                   AfkModule.Session session) {
        long elapsed = session.seconds();

        placeholders.put("duration", context.duration(elapsed));
        placeholders.put("duration_raw", String.valueOf(elapsed));
    }

    private void announce(Player player,
                          String langKey,
                          AfkModule.Session session) {
        Map<String, String> placeholders = placeholders(player.getUniqueId(), session);

        if (context.configs().afk().general().broadcast()) {
            context.messenger().broadcast(
                    Message.of(context.configs().lang().get(langKey), placeholders),
                    Messenger.EVERYONE);
        } else {
            context.send(player, langKey, placeholders);
        }
    }

    private Map<String, String> placeholders(UUID uuid,
                                             AfkModule.Session session) {
        Map<String, String> placeholders = context.named("player", uuid);

        placeholders.put("reason", reason(session));
        writeTime(placeholders, session);

        return placeholders;
    }
}