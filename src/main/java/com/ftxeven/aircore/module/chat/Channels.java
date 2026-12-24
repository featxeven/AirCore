package com.ftxeven.aircore.module.chat;

import com.ftxeven.aircore.model.PlayerProfile;
import com.ftxeven.aircore.module.ModuleContext;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.service.Outcome;
import com.ftxeven.aircore.service.player.ProfileService;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

// which channel each player talks in
public final class Channels {

    // where one message goes, its prefix taken off
    record Selected(String key,
                    ChatConfig.Channel channel,
                    String body) {}

    private final ModuleContext context;
    private final ChatConfig config;
    private final ChatMessages messages;
    private final Map<UUID, String> chosen = new ConcurrentHashMap<>();

    Channels(ModuleContext context,
             ChatMessages messages) {
        this.context = context;
        this.config = context.configs().chat();
        this.messages = messages;
    }

    // the one they chose or had last, else the default
    public String current(UUID uuid) {
        ChatConfig.ChannelSettings settings = config.channels();
        String key = chosen.get(uuid);

        if (key == null && settings.remember()) {
            key = context.services().profiles().peek(uuid)
                    .map(PlayerProfile::chatChannel)
                    .orElse(null);
        }

        return key != null && settings.definitions().containsKey(key) ? key : settings.defaultChannel();
    }

    public List<Player> members(String channel) {
        List<Player> members = new ArrayList<>(Bukkit.getOnlinePlayers());
        members.removeIf(online -> !current(online.getUniqueId()).equals(channel));

        return members;
    }

    public Outcome<Void> join(CommandSender by,
                              Player target,
                              String channel) {
        UUID uuid = target.getUniqueId();

        if (!config.channels().definitions().containsKey(channel)) {
            return Outcome.denied(ChatMessages.channelNotFound(channel));
        }

        if (by.equals(target) && !Permissions.Access.hasChannel(target, channel)) {
            return Outcome.denied(ChatMessages.noChannelPermission(channel));
        }

        String previous = current(uuid);

        if (previous.equals(channel)) {
            return Outcome.denied(messages.alreadyIn(by, target, channel));
        }

        announce(target, previous, "chat.channel.member-left");
        chosen.put(uuid, channel);

        if (config.channels().remember()) {
            context.services().profiles().set(uuid, ProfileService.Setting.CHAT_CHANNEL, channel);
        }

        announce(target, channel, "chat.channel.member-joined");

        return Outcome.success();
    }

    // null when channels are off. A prefix wins over the current channel
    @Nullable Selected resolve(Player player,
                               String text) {
        Map<String, ChatConfig.Channel> definitions = config.channels().definitions();

        if (!config.channels().enabled() || definitions.isEmpty()) {
            return null;
        }

        Selected prefixed = definitions.entrySet().stream()
                .filter(entry -> !entry.getValue().prefix().isEmpty()
                        && text.startsWith(entry.getValue().prefix())
                        && Permissions.Access.hasChannel(player, entry.getKey()))
                .max(Comparator.comparingInt(entry -> entry.getValue().prefix().length()))
                .map(entry -> new Selected(
                        entry.getKey(),
                        entry.getValue(),
                        text.substring(entry.getValue().prefix().length())))
                .orElse(null);

        if (prefixed != null) {
            return prefixed;
        }

        String key = current(player.getUniqueId());

        if (!definitions.containsKey(key)) {
            key = definitions.keySet().iterator().next();
        }

        return new Selected(key, definitions.get(key), text);
    }

    void quit(UUID uuid) {
        chosen.remove(uuid);
    }

    private void announce(Player who,
                          String key,
                          String langKey) {
        ChatConfig.Channel channel = config.channels().definitions().get(key);

        if (channel != null && channel.announceMembership()) {
            messages.membership(members(key), who, key, langKey);
        }
    }
}