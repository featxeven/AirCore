package com.ftxeven.aircore.module.chat;

import com.ftxeven.aircore.config.MainConfig;
import com.ftxeven.aircore.model.PlayerProfile;
import com.ftxeven.aircore.module.ModuleContext;
import com.ftxeven.aircore.module.afk.AfkConfig;
import com.ftxeven.aircore.module.afk.AfkModule;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.service.player.BlockService;
import com.ftxeven.aircore.service.text.PlayerText;
import com.ftxeven.aircore.core.message.MiniText;
import com.ftxeven.aircore.core.message.Placeholders;
import com.ftxeven.aircore.core.util.Scheduler;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextReplacementConfig;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

// @name, @here and @everyone
final class Mentions {

    enum Kind {
        PLAYER,
        HERE,
        EVERYONE
    }

    // 'target' is only set for a player
    record Mention(String raw,
                   Kind kind,
                   @Nullable Player target) {}

    private final ModuleContext context;
    private final ChatConfig config;
    private final AfkModule afk;

    Mentions(ModuleContext context,
             AfkModule afk) {
        this.context = context;
        this.config = context.configs().chat();
        this.afk = afk;
    }

    // what the sender mentioned and may mention
    List<Mention> find(Player sender,
                       String body) {
        ChatConfig.MentionSettings rules = config.mentions();

        if (!rules.enabled() || rules.symbol().isEmpty() || !body.contains(rules.symbol())) {
            return List.of();
        }

        return token().matcher(body).results()
                .map(match -> read(sender, match.group(), match.group(1)))
                .filter(Objects::nonNull)
                .toList();
    }

    Component highlight(Component message,
                        List<Mention> found,
                        Player sender) {
        if (found.isEmpty()) {
            return message;
        }

        Map<String, Mention> byText = found.stream()
                .collect(Collectors.toMap(Mention::raw, Function.identity(), (first, again) -> first));

        return message.replaceText(TextReplacementConfig.builder()
                .match(token())
                .replacement((match, builder) -> {
                    Mention mention = byText.get(match.group());
                    String format = mention != null ? format(mention.kind()) : "";

                    if (format.isEmpty()) {
                        return builder;
                    }

                    Player named = mention.target() != null ? mention.target() : sender;

                    return MiniText.parseDynamic(PlayerText.toMini(
                            Placeholders.apply(null, format, context.named("player", named))));
                })
                .build());
    }

    // runs the actions for everyone mentioned, 'reached' being who got the message
    void alert(List<Mention> found,
               Player sender,
               Collection<Player> reached) {
        BlockService.Actor speaker = BlockService.Actor.of(sender);
        Predicate<Player> wants = player -> !context.services().blocks()
                .prevents(MainConfig.BlockAction.MENTIONS, player.getUniqueId(), speaker)
                && context.services().profiles().peek(player.getUniqueId())
                .map(profile -> profile.toggles().mention())
                .orElse(true);
        Set<Player> targets = new LinkedHashSet<>();

        for (Mention mention : found) {
            Stream<? extends Player> pool = switch (mention.kind()) {
                case EVERYONE -> Bukkit.getOnlinePlayers().stream().filter(player -> !player.equals(sender));
                case HERE -> reached.stream().filter(player -> !player.equals(sender));
                case PLAYER -> Stream.of(mention.target()).filter(reached::contains);
            };

            pool.filter(wants).forEach(targets::add);
        }

        Map<String, String> from = context.named("player", sender);

        for (Player target : targets) {
            Scheduler.runEntity(target, () -> context.actions().run(
                    config.mentions().actions(),
                    context.scope(target, "mention")
                            .put(from)
                            .put("player_uuid", sender.getUniqueId().toString())
                            .put(context.named("target", target))
                            .bossBar("mention")));
        }

        found.stream()
                .map(Mention::target)
                .filter(target -> target != null && targets.contains(target))
                .forEach(target -> afk.notifyIfAfk(
                        sender, target.getUniqueId(), AfkConfig.NotifyAction.MENTIONS));
    }

    // Internals

    private Pattern token() {
        return Pattern.compile(Pattern.quote(config.mentions().symbol()) + "([A-Za-z0-9_]{1,16})");
    }

    private String format(Kind kind) {
        ChatConfig.MentionSettings rules = config.mentions();

        return switch (kind) {
            case PLAYER -> rules.format();
            case HERE -> rules.here().format();
            case EVERYONE -> rules.everyone().format();
        };
    }

    private @Nullable Mention read(Player sender,
                                   String raw,
                                   String name) {
        ChatConfig.MentionSettings rules = config.mentions();

        if (rules.everyone().enabled() && name.equalsIgnoreCase(rules.everyone().word())) {
            return sender.hasPermission(Permissions.Access.MENTION_ALL)
                    ? new Mention(raw, Kind.EVERYONE, null)
                    : null;
        }

        if (rules.here().enabled() && name.equalsIgnoreCase(rules.here().word())) {
            return sender.hasPermission(Permissions.Access.MENTION_HERE)
                    ? new Mention(raw, Kind.HERE, null)
                    : null;
        }

        if (!sender.hasPermission(Permissions.Access.MENTION)) {
            return null;
        }

        Player target = online(name);

        return target == null || target.equals(sender) && !rules.allowSelfMention()
                ? null
                : new Mention(raw, Kind.PLAYER, target);
    }

    // by name first, then by nickname when allowed
    private @Nullable Player online(String name) {
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (same(online.getName(), name)) {
                return online;
            }
        }

        if (!config.mentions().matchNicknames()) {
            return null;
        }

        for (Player online : Bukkit.getOnlinePlayers()) {
            String nickname = context.services().profiles().peek(online.getUniqueId())
                    .map(PlayerProfile::nickname)
                    .orElse(null);

            if (nickname != null && same(MiniText.plain(nickname), name)) {
                return online;
            }
        }

        return null;
    }

    private boolean same(String a,
                         String b) {
        return config.mentions().caseSensitive() ? a.equals(b) : a.equalsIgnoreCase(b);
    }
}