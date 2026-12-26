package com.ftxeven.aircore.module.chat;

import com.ftxeven.aircore.config.MainConfig;
import com.ftxeven.aircore.module.ModuleContext;
import com.ftxeven.aircore.module.afk.AfkConfig;
import com.ftxeven.aircore.module.afk.AfkModule;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.service.Outcome;
import com.ftxeven.aircore.service.player.BlockService;
import com.ftxeven.aircore.service.text.PlayerText;
import com.ftxeven.aircore.core.util.Scheduler;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

// /msg, /reply and messaging everyone, with the spies that see them
public final class DirectMessages {

    private record Last(UUID partner,
                        long at) {}

    private final ModuleContext context;
    private final ChatConfig config;
    private final ChatGuard guard;
    private final ChatDecorations decorations;
    private final ChatMessages messages;
    private final AfkModule afk;
    private final Map<UUID, Last> conversations = new ConcurrentHashMap<>();

    DirectMessages(ModuleContext context,
                   ChatGuard guard,
                   ChatDecorations decorations,
                   ChatMessages messages,
                   AfkModule afk) {
        this.context = context;
        this.config = context.configs().chat();
        this.guard = guard;
        this.decorations = decorations;
        this.messages = messages;
        this.afk = afk;
    }

    public Outcome<Void> send(CommandSender sender,
                              Player target,
                              String text) {
        UUID to = target.getUniqueId();

        if (sender instanceof Player player) {
            if (player.equals(target) && !config.privateMessages().allowSelfMessage()) {
                return Outcome.denied("chat.msg.errors.self");
            }

            if (context.services().blocks().prevents(
                    MainConfig.BlockAction.PRIVATE_MESSAGES, to, BlockService.Actor.of(player))) {
                return Outcome.denied(messages.blockedBy(to));
            }
        }

        if (!sender.hasPermission(Permissions.Bypass.CHAT_TOGGLE) && !accepts(to)) {
            return Outcome.denied(messages.messagesDisabled(to));
        }

        return switch (admit(sender, text)) {
            case Outcome.Denied<String> denied -> denied.as();
            case Outcome.Ok<String>(String body) -> {
                deliver(sender, target, body);
                yield Outcome.success();
            }
        };
    }

    public Outcome<Void> reply(Player sender,
                               String text) {
        Last last = conversations.get(sender.getUniqueId());
        int expires = config.privateMessages().replyExpiresAfter();
        Player target = last != null
                && (expires <= 0 || System.currentTimeMillis() - last.at() < expires * 1000L)
                ? Bukkit.getPlayer(last.partner())
                : null;

        return target != null ? send(sender, target, text) : Outcome.denied("chat.msg.errors.no-reply");
    }

    // how many players got it
    public Outcome<Integer> sendToAll(CommandSender sender,
                                      String text) {
        return switch (admit(sender, text)) {
            case Outcome.Denied<String> denied -> denied.as();
            case Outcome.Ok<String>(String body) -> Outcome.success(broadcast(sender, body));
        };
    }

    void quit(UUID uuid) {
        conversations.remove(uuid);
    }

    // Internals

    // the cooldown and filters, as far as private messages follow them
    private Outcome<String> admit(CommandSender sender,
                                  String text) {
        if (!(sender instanceof Player player)) {
            return Outcome.success(text);
        }

        if (config.privateMessages().applyCooldown()
                && guard.checkCooldown(player) instanceof Outcome.Denied<Void> denied) {
            return denied.as();
        }

        return config.privateMessages().applyFilters() ? guard.filter(player, text) : Outcome.success(text);
    }

    private void deliver(CommandSender sender,
                         Player target,
                         String body) {
        UUID to = target.getUniqueId();
        Component message = compose(sender, body);
        Map<String, String> placeholders = context.named("player", sender);
        context.services().names().cached(target).writeTo(placeholders, "target");

        show(sender, "chat.msg.sent", placeholders, message);
        show(target, "chat.msg.received", placeholders, message);
        spy(sender, Set.of(to), "chat.spy.msg", placeholders, message);
        spend(sender);

        if (sender instanceof Player player) {
            long now = System.currentTimeMillis();
            conversations.put(player.getUniqueId(), new Last(to, now));
            conversations.put(to, new Last(player.getUniqueId(), now));
        }

        afk.notifyIfAfk(sender, to, AfkConfig.NotifyAction.PRIVATE_MESSAGES);
    }

    private int broadcast(CommandSender sender,
                          String body) {
        Player speaker = sender instanceof Player player ? player : null;
        BlockService.Actor actor = speaker != null ? BlockService.Actor.of(speaker) : null;
        Component message = compose(sender, body);
        Map<String, String> placeholders = context.named("player", sender);
        Component line = messages.line(sender, "chat.msg.broadcast", placeholders, message);

        List<Player> recipients = new ArrayList<>(Bukkit.getOnlinePlayers());
        recipients.removeIf(recipient -> !receives(recipient, speaker, actor));
        recipients.forEach(recipient -> context.messenger().sendComponent(recipient, line));
        context.messenger().sendComponent(Bukkit.getConsoleSender(), line);

        spy(sender,
                recipients.stream().map(Player::getUniqueId).collect(Collectors.toSet()),
                "chat.spy.broadcast",
                placeholders,
                message);
        spend(sender);

        return recipients.size();
    }

    // whether a message to everyone reaches 'recipient'
    private boolean receives(Player recipient,
                             @Nullable Player speaker,
                             @Nullable BlockService.Actor actor) {
        return speaker == null
                || recipient.equals(speaker)
                || recipient.hasPermission(Permissions.Bypass.CHAT_TOGGLE)
                || !context.services().blocks().prevents(
                MainConfig.BlockAction.PRIVATE_MESSAGES, recipient.getUniqueId(), actor)
                && accepts(recipient.getUniqueId());
    }

    private Component compose(CommandSender sender,
                              String body) {
        Component message = PlayerText.render(body, context.configs().main().formatting().messageFormat(), sender);

        if (config.privateMessages().applyUrlFormatting()) {
            message = decorations.links(message, sender);
        }

        if (config.privateMessages().applyDisplayTags() && sender instanceof Player player) {
            message = decorations.tags(message, body, player);
        }

        return message;
    }

    // drawn on the viewer's thread, as the line may play sounds
    private void show(CommandSender viewer,
                      String langKey,
                      Map<String, String> placeholders,
                      Component message) {
        Scheduler.runTargetAware(viewer, () -> context.messenger()
                .sendComponent(viewer, messages.line(viewer, langKey, placeholders, message)));
    }

    private void spy(CommandSender sender,
                     Set<UUID> involved,
                     String langKey,
                     Map<String, String> placeholders,
                     Component message) {
        Component line = messages.line(sender, langKey, placeholders, message);

        for (Player online : Bukkit.getOnlinePlayers()) {
            if (!online.equals(sender)
                    && !involved.contains(online.getUniqueId())
                    && context.services().profiles().peek(online.getUniqueId())
                    .map(profile -> profile.toggles().socialSpy())
                    .orElse(false)) {
                context.messenger().sendComponent(online, line);
            }
        }
    }

    private void spend(CommandSender sender) {
        if (sender instanceof Player player && config.privateMessages().applyCooldown()) {
            guard.startCooldown(player);
        }
    }

    private boolean accepts(UUID target) {
        return context.services().profiles().peek(target)
                .map(profile -> profile.toggles().msg())
                .orElse(true);
    }
}