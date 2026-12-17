package com.ftxeven.aircore.module.chat.channel;

import com.ftxeven.aircore.module.chat.ChatConfig;
import com.ftxeven.aircore.permission.Permissions;
import org.bukkit.entity.Player;

import java.util.Comparator;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

public final class ChannelResolver {

    private static final Comparator<Map.Entry<String, ChatConfig.ChannelDefinition>> LONGEST_PREFIX_FIRST =
            Comparator.comparingInt(
                            (Map.Entry<String, ChatConfig.ChannelDefinition> entry) -> entry.getValue().prefix().length())
                    .reversed();

    private final Supplier<ChatConfig> config;
    private final ChannelMembership membership;

    public record Resolution(String channelKey,
                             ChatConfig.ChannelDefinition definition,
                             String body) {}

    public ChannelResolver(Supplier<ChatConfig> config,
                           ChannelMembership membership) {
        this.config = config;
        this.membership = membership;
    }

    public Optional<Resolution> resolve(Player player,
                                        String rawMessage) {
        ChatConfig.Channels channels = config.get().channels();

        if (!channels.enabled()) {
            return Optional.empty();
        }

        Map<String, ChatConfig.ChannelDefinition> definitions = channels.definitions();

        if (definitions.isEmpty()) {
            return Optional.empty();
        }

        Optional<Resolution> prefixed = resolveByPrefix(definitions, player, rawMessage);

        if (prefixed.isPresent()) {
            return prefixed;
        }

        String key = membership.current(player);
        ChatConfig.ChannelDefinition definition = definitions.get(key);

        if (definition == null) {
            key = definitions.keySet().iterator().next();
            definition = definitions.get(key);
        }

        return Optional.of(new Resolution(key, definition, rawMessage));
    }

    private Optional<Resolution> resolveByPrefix(Map<String, ChatConfig.ChannelDefinition> definitions,
                                                 Player player,
                                                 String rawMessage) {
        return definitions.entrySet().stream()
                .filter(entry -> entry.getValue().prefix() != null && !entry.getValue().prefix().isEmpty())
                .sorted(LONGEST_PREFIX_FIRST)
                .filter(entry -> rawMessage.startsWith(entry.getValue().prefix()))
                .filter(entry -> Permissions.Access.hasChannel(player, entry.getKey()))
                .findFirst()
                .map(entry -> new Resolution(
                        entry.getKey(),
                        entry.getValue(),
                        rawMessage.substring(entry.getValue().prefix().length())));
    }
}