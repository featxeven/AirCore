package com.ftxeven.aircore.module.events;

import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.config.MessageComponents;
import com.ftxeven.aircore.core.command.CommandExecution;
import com.ftxeven.aircore.model.PlayerProfile;
import com.ftxeven.aircore.module.GroupResolver;
import com.ftxeven.aircore.service.PlayerService;
import com.ftxeven.aircore.service.ServiceManager;
import com.ftxeven.aircore.util.Messenger;
import com.ftxeven.aircore.util.Placeholders;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class EventsModule {

    private static final String MOTD_BOSSBAR_KEY = "join-motd";
    private static final String BROADCAST_BOSSBAR_KEY = "join-broadcast";

    private final EventsConfig config;
    private final ConfigManager configs;
    private final Messenger messenger;
    private final GroupResolver groups;
    private final PlayerService players;

    private final DeathMessageResolver deathResolver;

    public EventsModule(ConfigManager configs,
                        Messenger messenger,
                        GroupResolver groups,
                        ServiceManager services) {
        this.config = configs.events();
        this.configs = configs;
        this.messenger = messenger;
        this.groups = groups;
        this.players = services.players();

        this.deathResolver = new DeathMessageResolver(configs.lang(), players);
    }

    // Join

    public void handleJoin(PlayerJoinEvent event) {
        if (joinEnabled()) {
            event.joinMessage(null);
        }
    }

    public void announceJoin(Player player,
                             PlayerProfile profile,
                             boolean firstJoin) {
        if (!joinEnabled()) {
            return;
        }

        EventsConfig.JoinActions actions = config.join().resolve(firstJoin, groups.primaryGroup(player));
        if (actions == null) {
            return;
        }

        Map<String, String> placeholders = new HashMap<>();
        players.formatDisplayName(placeholders, profile);
        placeholders.put("join_number", String.valueOf(profile.joinNumber()));

        sendMotd(player, actions.motd(), placeholders);
        sendBroadcast(player, actions.broadcast(), placeholders);
    }

    private void sendMotd(Player player,
                          EventsConfig.Reaction motd,
                          Map<String, String> placeholders) {
        if (motd == null) {
            return;
        }

        messenger.send(player, motd.components(), placeholders, MOTD_BOSSBAR_KEY);
        runCommands(player, player, motd.commands(), placeholders);
    }

    private void sendBroadcast(Player player,
                               EventsConfig.Reaction broadcast,
                               Map<String, String> placeholders) {
        if (broadcast == null) {
            return;
        }

        messenger.broadcast(player, broadcast.components(), placeholders, BROADCAST_BOSSBAR_KEY);

        if (broadcast.commands().isEmpty()) {
            return;
        }

        for (Player recipient : Bukkit.getOnlinePlayers()) {
            Map<String, String> forRecipient = new HashMap<>(placeholders);
            players.formatDisplayName(forRecipient, "recipient", recipient);
            runCommands(player, recipient, broadcast.commands(), forRecipient);
        }
    }

    // Quit

    public void handleQuit(PlayerQuitEvent event) {
        if (!leaveEnabled()) {
            return;
        }

        event.quitMessage(null);
        broadcastLeave(event.getPlayer());
    }

    // Death

    public void handleDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();

        if (!deathEnabled() || config.death().disabledWorlds().contains(player.getWorld().getName())) {
            return;
        }

        DeathMessageResolver.Result result = deathResolver.resolve(player);

        Map<String, String> placeholders = new HashMap<>(result.placeholders());
        players.formatDisplayName(placeholders, "player", player);

        event.deathMessage(null);
        messenger.broadcast(player, configs.lang().get(result.langKey()), placeholders);
    }

    // Internal

    private boolean joinEnabled() {
        return config.enabled() && config.join().enabled();
    }

    private boolean leaveEnabled() {
        return config.enabled() && config.leave().enabled();
    }

    private boolean deathEnabled() {
        return config.enabled() && config.death().enabled();
    }

    private void runCommands(Player subject,
                             Player runner,
                             List<MessageComponents.CommandRun> commands,
                             Map<String, String> placeholders) {
        if (commands == null || commands.isEmpty()) {
            return;
        }

        for (MessageComponents.CommandRun run : commands) {
            String command = Placeholders.apply(subject, run.command(), placeholders);

            switch (run.runAs()) {
                case CONSOLE -> CommandExecution.asConsole(command);
                case PLAYER -> CommandExecution.asPlayer(runner, command);
            }
        }
    }

    private void broadcastLeave(Player player) {
        String template = GroupResolver.resolve(config.leave().broadcast(), groups.primaryGroup(player));

        if (template == null || template.isEmpty()) {
            return;
        }

        Map<String, String> placeholders = new HashMap<>();
        players.formatDisplayName(placeholders, "player", player);

        messenger.broadcast(player, List.of(template), placeholders);
    }
}