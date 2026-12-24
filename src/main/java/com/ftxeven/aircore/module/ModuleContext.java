package com.ftxeven.aircore.module;

import com.ftxeven.aircore.AirCore;
import com.ftxeven.aircore.command.Feedback;
import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.core.action.ActionEngine;
import com.ftxeven.aircore.core.action.SenderScope;
import com.ftxeven.aircore.core.command.argument.Targets;
import com.ftxeven.aircore.core.condition.ConditionEvaluator;
import com.ftxeven.aircore.gui.render.GuiFlags;
import com.ftxeven.aircore.service.ServiceManager;
import com.ftxeven.aircore.core.message.Messenger;
import com.ftxeven.aircore.util.TimeFormatter;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Logger;

// what every module is built from. A constructor takes this, plus the modules it depends on
public record ModuleContext(AirCore plugin,
                            ConfigManager configs,
                            Messenger messenger,
                            ServiceManager services,
                            Feedback feedback,
                            GroupResolver groups,
                            ConditionEvaluator conditions,
                            Targets targets,
                            ActionEngine<SenderScope> actions,
                            Countdowns countdowns) {

    public Logger logger() {
        return plugin.getLogger();
    }

    // Messages

    public void send(CommandSender to,
                     String langKey,
                     Map<String, String> placeholders) {
        messenger.send(to, Messenger.Message.of(configs.lang().get(langKey), placeholders));
    }

    // the first line of a lang.yml entry
    public String line(String langKey) {
        return configs.lang().get(langKey).getFirst();
    }

    // '<key>.header' with the entries joined under %<name>%, or '<key>.empty' when there are none
    public void sendList(CommandSender to,
                         String langKey,
                         String name,
                         List<String> entries,
                         Map<String, String> placeholders) {
        if (entries.isEmpty()) {
            send(to, langKey + ".empty", placeholders);
            return;
        }

        Map<String, String> all = new LinkedHashMap<>(placeholders);
        all.put("count", String.valueOf(entries.size()));
        all.put(name, String.join(line(langKey + ".separator"), entries));

        send(to, langKey + ".header", all);
    }

    // seconds written out the way the config says
    public String duration(double seconds) {
        return TimeFormatter.duration(seconds, configs.main().formatting(), configs.lang());
    }

    // %key% and %key_realname% of a player, in a map to add more to
    public Map<String, String> named(String key,
                                     UUID uuid) {
        Map<String, String> placeholders = new LinkedHashMap<>();
        services.names().lookup(uuid).writeTo(placeholders, key);

        return placeholders;
    }

    public Map<String, String> named(String key,
                                     CommandSender who) {
        Map<String, String> placeholders = new LinkedHashMap<>();
        services.names().cached(who).writeTo(placeholders, key);

        return placeholders;
    }

    // Actions

    // a run of actions for 'sender': %player%, %player_realname% and %player_uuid% are theirs
    public SenderScope scope(CommandSender sender,
                             String origin) {
        SenderScope scope = new SenderScope(sender, messenger, logger(), origin)
                .recipientsBy(this::recipients)
                .put(values -> services.names().cached(sender).writeTo(values, "player"));

        if (sender instanceof Player player) {
            scope.put("player_uuid", player.getUniqueId().toString())
                    .flags(GuiFlags.builder(player).build());
        } else {
            scope.put("player_uuid", "");
        }

        return scope;
    }

    // 'to:' follows the configured ALL selector
    private List<Player> recipients(String token) {
        return targets.matches(Targets.Selector.ALL, token)
                ? List.copyOf(Bukkit.getOnlinePlayers())
                : Optional.ofNullable(Bukkit.getPlayerExact(token)).stream().toList();
    }
}