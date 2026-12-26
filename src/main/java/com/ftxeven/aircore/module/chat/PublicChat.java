package com.ftxeven.aircore.module.chat;

import com.ftxeven.aircore.config.MainConfig;
import com.ftxeven.aircore.core.message.MiniText;
import com.ftxeven.aircore.model.Position;
import com.ftxeven.aircore.module.ModuleContext;
import com.ftxeven.aircore.service.Outcome;
import com.ftxeven.aircore.service.player.BlockService;
import com.ftxeven.aircore.service.text.PlayerText;
import com.ftxeven.aircore.core.message.Placeholders;
import com.ftxeven.aircore.core.util.Scheduler;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

// a message to others: filtered on the chat thread, drawn on the speaker's, delivered on each listener's
final class PublicChat {

    private static final long MENTION_DELAY_TICKS = 2L; // after delivery, so it knows who got it

    private final ModuleContext context;
    private final ChatConfig config;
    private final ChatGuard guard;
    private final Channels channels;
    private final ChatFormat format;
    private final Mentions mentions;
    private final ChatDecorations decorations;

    PublicChat(ModuleContext context,
               ChatGuard guard,
               Channels channels,
               ChatFormat format,
               Mentions mentions,
               ChatDecorations decorations) {
        this.context = context;
        this.config = context.configs().chat();
        this.guard = guard;
        this.channels = channels;
        this.format = format;
        this.mentions = mentions;
        this.decorations = decorations;
    }

    void accept(Player sender,
                Component message) {
        if (context.services().notices().report(sender, guard.checkCooldown(sender))) {
            return;
        }

        List<Component> foreign = new ArrayList<>();
        String text = PlayerText.detach(message, foreign);
        Channels.Selected selected = channels.resolve(sender, text);
        String body = selected != null ? selected.body() : text;

        if (body.isBlank()) {
            return;
        }

        Outcome<String> filtered = guard.filter(sender, body);

        if (filtered instanceof Outcome.Ok<String>(String clean)) {
            guard.startCooldown(sender);
            Scheduler.runEntity(sender, () -> send(sender, clean, foreign, selected));
        } else {
            context.services().notices().report(sender, filtered);
        }
    }

    // on the sender's thread
    private void send(Player sender,
                      String body,
                      List<Component> foreign,
                      @Nullable Channels.Selected selected) {
        if (!sender.isOnline()) {
            return;
        }

        List<Mentions.Mention> mentioned = mentions.find(sender, body);
        String template = PlayerText.toMini(Placeholders.apply(
                sender,
                format.template(sender, selected != null ? selected.channel() : null),
                context.named("player", sender)));

        Component typed = PlayerText.render(body, context.configs().main().formatting().messageFormat(), sender);
        typed = mentions.highlight(typed, mentioned, sender);
        typed = decorations.links(typed, sender);
        typed = decorations.tags(typed, body, sender);

        Component line = MiniText.parse(template, Placeholder.component(
                ChatMessages.TAG,
                PlayerText.attach(typed, foreign))); // last, so nothing above touches other plugins' parts

        context.messenger().sendComponent(Bukkit.getConsoleSender(), line);
        context.messenger().sendComponent(sender, line);
        deliver(sender, line, selected, mentioned);
    }

    private void deliver(Player sender,
                         Component line,
                         @Nullable Channels.Selected selected,
                         List<Mentions.Mention> mentioned) {
        ChatConfig.Channel channel = selected != null ? selected.channel() : null;
        boolean everyone = mentioned.stream().anyMatch(mention -> mention.kind() == Mentions.Kind.EVERYONE);
        int radius = everyone || channel != null && channel.membersOnly() ? -1
                : channel != null ? channel.radius()
                  : config.general().radius();

        Position origin = Position.of(sender.getLocation());
        BlockService.Actor speaker = BlockService.Actor.of(sender);
        Set<Player> reached = ConcurrentHashMap.newKeySet();
        reached.add(sender);

        for (Player listener : Bukkit.getOnlinePlayers()) {
            if (listener.equals(sender) || !hears(listener.getUniqueId(), speaker, selected, everyone)) {
                continue;
            }

            Scheduler.runEntity(listener, () -> {
                if (listener.isOnline() && inRange(listener, origin, radius)) {
                    reached.add(listener);
                    context.messenger().sendComponent(listener, line);
                }
            });
        }

        if (!mentioned.isEmpty()) {
            Scheduler.runEntityLater(
                    sender, () -> mentions.alert(mentioned, sender, reached), MENTION_DELAY_TICKS);
        }
    }

    private boolean hears(UUID listener,
                          BlockService.Actor speaker,
                          @Nullable Channels.Selected selected,
                          boolean everyone) {
        if (context.services().blocks().prevents(MainConfig.BlockAction.CHAT, listener, speaker)
                || !context.services().profiles().peek(listener)
                .map(profile -> profile.toggles().chat())
                .orElse(true)) {
            return false;
        }

        if (everyone || selected == null) {
            return true;
        }

        String theirs = channels.current(listener);

        if (theirs.equals(selected.key())) {
            return true;
        }

        ChatConfig.Channel own = config.channels().definitions().get(theirs);

        return !selected.channel().membersOnly() && (own == null || !own.isolatesMembers());
    }

    // a negative radius reaches everywhere
    private static boolean inRange(Player listener,
                                   Position origin,
                                   int radius) {
        return radius < 0
                || listener.getWorld().getName().equals(origin.world())
                && origin.distanceSquared(Position.of(listener.getLocation())) <= (double) radius * radius;
    }
}