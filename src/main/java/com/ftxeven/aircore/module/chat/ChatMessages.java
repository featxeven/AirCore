package com.ftxeven.aircore.module.chat;

import com.ftxeven.aircore.module.ModuleContext;
import com.ftxeven.aircore.service.Denial;
import com.ftxeven.aircore.service.text.TextRules;
import com.ftxeven.aircore.core.message.MiniText;
import com.ftxeven.aircore.core.message.Messenger.Message;
import net.kyori.adventure.text.Component;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

// everything said about chat
public final class ChatMessages {

    static final String TAG = "message"; // where typed text goes in a line
    static final TextRules.Keys NICKNAME_ERRORS = new TextRules.Keys(
            "chat.nickname.errors.too-long",
            "chat.nickname.errors.invalid",
            "chat.nickname.errors.profanity");

    private final ModuleContext context;

    ChatMessages(ModuleContext context) {
        this.context = context;
    }

    // Channels

    public void switched(CommandSender by,
                         Player target,
                         String channel) {
        if (by.equals(target)) {
            context.send(by, "chat.channel.switched", Map.of("channel", channel));
            return;
        }

        Map<String, String> placeholders = context.named("target", target);
        placeholders.put("channel", channel);

        context.send(by, "chat.channel.switched-for", placeholders);
        switchedBy(by, target, channel);
    }

    // only the moved player's side, for switching everyone
    public void switchedBy(CommandSender by,
                           Player target,
                           String channel) {
        tell(by, target.getUniqueId(), "chat.channel.switched-by", Map.of("channel", channel));
    }

    public void switchedAll(CommandSender by,
                            String channel) {
        context.send(by, "chat.channel.switched-all", Map.of("channel", channel));
    }

    public void channels(CommandSender viewer) {
        ChatConfig.ChannelSettings settings = context.configs().chat().channels();
        List<String> entries = settings.joinableBy(viewer).stream()
                .map(key -> {
                    String description = settings.definitions().get(key).description();

                    return context.line("chat.channel.list.entry")
                            .replace("%channel%", key)
                            .replace("%description%", description.isEmpty()
                                    ? context.line("chat.channel.list.no-description")
                                    : description);
                })
                .toList();

        context.sendList(viewer, "chat.channel.list", "channels", entries, Map.of());
    }

    void membership(Collection<Player> members,
                    Player who,
                    String channel,
                    String langKey) {
        Map<String, String> placeholders = context.named("player", who);
        placeholders.put("channel", channel);

        members.stream()
                .filter(member -> !member.equals(who))
                .forEach(member -> context.send(member, langKey, placeholders));
    }

    // Lines holding typed text

    Component line(CommandSender viewer,
                   String langKey,
                   Map<String, String> placeholders,
                   Component message) {
        List<String> template = context.configs().lang().get(langKey).stream()
                .map(text -> text.replace("%message%", "<" + TAG + ">"))
                .toList();

        return context.messenger().compose(viewer,
                Message.of(template, placeholders).inserting(TAG, message));
    }

    // Nicknames

    public void nicknameSet(CommandSender by,
                            UUID target,
                            String nickname) {
        if (isSelf(by, target)) {
            context.send(by, "chat.nickname.set.self", Map.of("nick", nickname));
            return;
        }

        Map<String, String> placeholders = context.named("target", target);
        placeholders.put("nick", nickname);

        context.send(by, "chat.nickname.set.other", placeholders);
        tell(by, target, "chat.nickname.set.by", Map.of("nick", nickname));
    }

    public void nicknameReset(CommandSender by,
                              UUID target) {
        if (isSelf(by, target)) {
            context.send(by, "chat.nickname.reset.self", Map.of());
            return;
        }

        context.send(by, "chat.nickname.reset.other", context.named("target", target));
        tell(by, target, "chat.nickname.reset.by", Map.of());
    }

    // Display tags

    void tagExpired(Player viewer,
                    String tag) {
        context.send(viewer, "chat.display-tags." + tag + ".expired", Map.of());
    }

    // Refusals

    public static Denial channelNotFound(String channel) {
        return new Denial("chat.channel.errors.not-found", Map.of("channel", MiniText.mini().escapeTags(channel)));
    }

    static Denial noChannelPermission(String channel) {
        return new Denial("chat.channel.errors.no-permission", Map.of("channel", channel));
    }

    Denial alreadyIn(CommandSender by,
                     Player target,
                     String channel) {
        if (by.equals(target)) {
            return new Denial("chat.channel.errors.already-in", Map.of("channel", channel));
        }

        Map<String, String> placeholders = context.named("target", target);
        placeholders.put("channel", channel);

        return new Denial("chat.channel.errors.already-in-for", placeholders);
    }

    Denial blockedBy(UUID target) {
        return new Denial("utilities.block.errors.blocked-by", context.named("player", target));
    }

    Denial messagesDisabled(UUID target) {
        return new Denial("chat.msg.errors.disabled", context.named("player", target));
    }

    static Denial nicknameTaken(String nickname) {
        return new Denial("chat.nickname.errors.already-taken", Map.of("nickname", nickname));
    }

    Denial sameNickname(UUID target,
                        String nickname,
                        boolean own) {
        if (own) {
            return new Denial("chat.nickname.errors.same", Map.of("nickname", nickname));
        }

        Map<String, String> placeholders = context.named("target", target);
        placeholders.put("nickname", nickname);

        return new Denial("chat.nickname.errors.same-for", placeholders);
    }

    Denial noNickname(UUID target,
                      boolean own) {
        return own
                ? new Denial("chat.nickname.errors.none-set")
                : new Denial("chat.nickname.errors.none-set-for", context.named("target", target));
    }

    // Internals

    static boolean isSelf(CommandSender sender,
                          UUID uuid) {
        return sender instanceof Player player && player.getUniqueId().equals(uuid);
    }

    private void tell(CommandSender by,
                      UUID target,
                      String langKey,
                      Map<String, String> placeholders) {
        context.feedback().notifyTarget(by, target, context.configs().lang().get(langKey), placeholders);
    }
}