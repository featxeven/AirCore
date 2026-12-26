package com.ftxeven.aircore.command;

import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.core.command.CommandDispatcher;
import com.ftxeven.aircore.core.message.Messenger;
import com.ftxeven.aircore.core.message.Messenger.Message;
import com.ftxeven.aircore.service.ServiceManager;
import com.ftxeven.aircore.core.message.Placeholders;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

// every lang message commands send
public final class Feedback implements CommandDispatcher.Messages {

    private final ConfigManager configs;
    private final Messenger messenger;
    private final ServiceManager services;

    public Feedback(ConfigManager configs,
                    Messenger messenger,
                    ServiceManager services) {
        this.configs = configs;
        this.messenger = messenger;
        this.services = services;
    }

    // Sending

    public void send(CommandSender sender,
                     String key) {
        send(sender, key, Map.of());
    }

    public void send(CommandSender sender,
                     String key,
                     Map<String, String> placeholders) {
        messenger.send(sender, Message.of(configs.lang().get(key), placeholders));
    }

    // a one-line lang entry
    public String text(String key) {
        return configs.lang().get(key).getFirst();
    }

    public String render(CommandSender viewer,
                         String key,
                         Map<String, String> placeholders) {
        return Placeholders.apply(viewer, text(key), placeholders);
    }

    // '<base>.header' around the entries joined by '<base>.separator', or '<base>.empty'
    public <T> void sendList(CommandSender sender,
                             String base,
                             String placeholder,
                             Collection<T> items,
                             Function<? super T, String> entry) {
        if (items.isEmpty()) {
            send(sender, base + ".empty");
            return;
        }

        send(sender, base + ".header", Map.of(
                "count", String.valueOf(items.size()),
                placeholder, items.stream().map(entry).collect(Collectors.joining(text(base + ".separator")))
        ));
    }

    // Errors

    @Override
    public void noPermission(CommandSender sender,
                             String permission) {
        send(sender, "errors.access.no-permission", Map.of("permission", permission));
    }

    @Override
    public void playerOnly(CommandSender sender) {
        send(sender, "errors.access.player-only");
    }

    @Override
    public void incorrectUsage(CommandSender sender,
                               String usage) {
        send(sender, "errors.access.incorrect-usage", Map.of("usage", usage));
    }

    @Override
    public void tooManyArguments(CommandSender sender,
                                 String usage) {
        send(sender, "errors.access.too-many-arguments", Map.of("usage", usage));
    }

    @Override
    public void unknownPlayer(CommandSender sender,
                              String name) {
        send(sender, "errors.access.player-never-joined", Map.of("player", name));
    }

    @Override
    public void playerNotOnline(CommandSender sender,
                                String name) {
        send(sender, "errors.access.player-not-found", Map.of("player", name));
    }

    // Guards

    public boolean requirePermission(CommandSender sender,
                                     String permission) {
        if (sender.hasPermission(permission)) {
            return true;
        }

        noPermission(sender, permission);
        return false;
    }

    public Optional<Player> requirePlayer(CommandSender sender) {
        if (sender instanceof Player player) {
            return Optional.of(player);
        }

        playerOnly(sender);
        return Optional.empty();
    }

    // Target feedback

    // tells an online target what the sender did to them, silent for self-targeting and offline players
    public void notifyTarget(CommandSender sender,
                             UUID targetUuid,
                             List<String> template,
                             Map<String, String> placeholders) {
        boolean self = sender instanceof Player player && player.getUniqueId().equals(targetUuid);

        if (self || !(sender instanceof Player) && !configs.main().general().consoleFeedback()) {
            return;
        }

        Player recipient = Bukkit.getPlayer(targetUuid);

        if (recipient == null) {
            return;
        }

        Map<String, String> withPlayer = new LinkedHashMap<>(placeholders);
        services.names().cached(sender).writeTo(withPlayer, "player");
        messenger.send(recipient, Message.of(template, withPlayer));
    }

    public void notifyTarget(CommandSender sender,
                             UUID targetUuid,
                             String key,
                             Map<String, String> placeholders) {
        notifyTarget(sender, targetUuid, configs.lang().get(key), placeholders);
    }

    // self: the sender only. Otherwise the sender gets the "for" line, and the target the "by" line if something changed
    public void announce(CommandSender sender,
                         UUID targetUuid,
                         boolean self,
                         boolean changed,
                         String selfKey,
                         String forKey,
                         String byKey,
                         Map<String, String> placeholders) {
        if (self) {
            send(sender, selfKey, placeholders);
            return;
        }

        Map<String, String> forPlaceholders = targetPlaceholders(targetUuid);
        forPlaceholders.putAll(placeholders);
        send(sender, forKey, forPlaceholders);

        if (changed) {
            notifyTarget(sender, targetUuid, configs.lang().get(byKey), placeholders);
        }
    }

    // '<key>' when it is about the sender, '<key>-for' with the target's name otherwise
    public void refuse(CommandSender sender,
                       UUID targetUuid,
                       boolean self,
                       String key,
                       Map<String, String> placeholders) {
        if (self) {
            send(sender, key, placeholders);
            return;
        }

        Map<String, String> named = targetPlaceholders(targetUuid);
        named.putAll(placeholders);
        send(sender, key + "-for", named);
    }

    public Map<String, String> targetPlaceholders(UUID targetUuid) {
        Map<String, String> placeholders = new LinkedHashMap<>();
        services.names().lookup(targetUuid).writeTo(placeholders, "target");
        return placeholders;
    }

    public Map<String, String> targetPlaceholders(Player target) {
        Map<String, String> placeholders = new LinkedHashMap<>();
        services.names().cached(target).writeTo(placeholders, "target"); // cache-only
        return placeholders;
    }
}