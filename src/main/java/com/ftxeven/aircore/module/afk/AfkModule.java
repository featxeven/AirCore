package com.ftxeven.aircore.module.afk;

import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.config.MainConfig;
import com.ftxeven.aircore.core.command.DynamicCommand;
import com.ftxeven.aircore.model.Position;
import com.ftxeven.aircore.module.Activity;
import com.ftxeven.aircore.module.Activity.Rules;
import com.ftxeven.aircore.module.Activity.Trigger;
import com.ftxeven.aircore.module.NameValidator;
import com.ftxeven.aircore.module.Positions;
import com.ftxeven.aircore.module.afk.AfkConfig.General;
import com.ftxeven.aircore.module.afk.AfkConfig.Notice;
import com.ftxeven.aircore.module.afk.AfkConfig.NotifyAction;
import com.ftxeven.aircore.module.afk.AfkConfig.Reason;
import com.ftxeven.aircore.module.chat.filter.ProfanityFilter;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.service.PlayerService;
import com.ftxeven.aircore.service.ServiceManager;
import com.ftxeven.aircore.util.Cooldowns;
import com.ftxeven.aircore.util.Messenger;
import com.ftxeven.aircore.util.MiniText;
import com.ftxeven.aircore.util.Scheduler;
import com.ftxeven.aircore.util.TimeFormatter;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class AfkModule {

    private final ConfigManager configs;
    private final Messenger messenger;
    private final PlayerService players;
    private final ProfanityFilter profanity;
    private final AfkActionRunner actions;

    private final Map<UUID, AfkSession> sessions = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastActivityMillis = new ConcurrentHashMap<>();
    private final Map<UUID, ScheduledTask> idleChecks = new ConcurrentHashMap<>();

    // where a player last counted as active
    private final Map<UUID, Position> anchors = new ConcurrentHashMap<>();

    // initiator -> (target -> last notice)
    private final Map<UUID, Cooldowns<UUID>> notified = new ConcurrentHashMap<>();

    public sealed interface ToggleResult {

        record Enabled() implements ToggleResult {}

        record Disabled() implements ToggleResult {}

        record Restricted(String world) implements ToggleResult {}
    }

    public sealed interface ReasonVerdict {

        record Accepted() implements ReasonVerdict {}

        record TooLong(int length, int max) implements ReasonVerdict {}

        record Disallowed() implements ReasonVerdict {}
    }

    public AfkModule(JavaPlugin plugin,
                     ConfigManager configs,
                     Messenger messenger,
                     ServiceManager services) {
        this.configs = configs;
        this.messenger = messenger;
        this.players = services.players();
        this.profanity = services.profanity();
        this.actions = new AfkActionRunner(plugin.getLogger(), configs, messenger);
    }

    public ToggleResult toggle(Player player,
                               @Nullable String reason) {
        if (isAfk(player.getUniqueId())) {
            endAfk(player);
            return new ToggleResult.Disabled();
        }

        if (players.isFeatureRestricted(player, MainConfig.RestrictedFeature.AFK)) {
            return new ToggleResult.Restricted(player.getWorld().getName());
        }

        beginAfk(player, reason, false);

        return new ToggleResult.Enabled();
    }

    public ReasonVerdict validateReason(Player player,
                                        String reason) {
        Reason settings = configs.afk().reason();

        if (settings.maxLength() > 0 && reason.length() > settings.maxLength()) {
            return new ReasonVerdict.TooLong(reason.length(), settings.maxLength());
        }

        String wordsFile = configs.chat().filters().profanity().wordsFile();
        boolean disallowed = NameValidator.isBlacklisted(
                player,
                Permissions.Bypass.AFK_BLACKLIST,
                settings.blacklist(),
                reason)
                || profanity.containsExtendedProfanity(
                player,
                settings.extendProfanityWords(),
                wordsFile,
                reason);

        return disallowed
                ? new ReasonVerdict.Disallowed()
                : new ReasonVerdict.Accepted();
    }

    public boolean isAfk(UUID uuid) {
        return sessions.containsKey(uuid);
    }

    public boolean isAuto(UUID uuid) {
        AfkSession session = sessions.get(uuid);

        return session != null && session.auto();
    }

    public int count() {
        return sessions.size();
    }

    public Optional<String> reason(UUID uuid) {
        return Optional.ofNullable(sessions.get(uuid))
                .map(this::resolveReason);
    }

    public Optional<Instant> since(UUID uuid) {
        return Optional.ofNullable(sessions.get(uuid))
                .map(AfkSession::since);
    }

    public Optional<Duration> duration(UUID uuid) {
        return since(uuid)
                .map(start -> Duration.between(start, Instant.now()));
    }

    // tells a player who interacted with an afk target that the target is away
    public boolean notifyIfAfk(CommandSender initiator,
                               UUID targetUuid,
                               NotifyAction action) {
        Notice notice = configs.afk().notice();

        if (!notice.applies(action)) {
            return false;
        }

        AfkSession session = sessions.get(targetUuid);

        if (session == null) {
            return false;
        }

        if (initiator instanceof Player player) {
            UUID initiatorUuid = player.getUniqueId();

            if (initiatorUuid.equals(targetUuid)) {
                return false;
            }

            Cooldowns<UUID> cooldown = notified.computeIfAbsent(
                    initiatorUuid,
                    ignored -> new Cooldowns<>());

            if (cooldown.checkAndStart(targetUuid, notice.cooldown()) > 0) {
                return false;
            }
        }

        messenger.send(
                initiator,
                configs.lang().get("afk.interaction"),
                placeholders(targetUuid, session));

        return true;
    }

    // Activity triggers

    public void handleMove(PlayerMoveEvent event) {
        Rules rules = configs.afk().activity();

        if (!rules.tracksMovement()) {
            return;
        }

        Player player = event.getPlayer();
        Position anchor = anchors.computeIfAbsent(
                player.getUniqueId(),
                ignored -> Positions.of(event.getFrom()));

        if (rules.movement(anchor, Positions.of(event.getTo())) != null) {
            onActivity(player);
        }
    }

    // being moved by something else isn't activity
    public void handleTeleport(PlayerTeleportEvent event) {
        anchors.remove(event.getPlayer().getUniqueId());
    }

    public void handleInteract(PlayerInteractEvent event) {
        if (configs.afk().activity().has(Trigger.INTERACT) && Activity.isInteraction(event)) {
            onActivity(event.getPlayer());
        }
    }

    public void handleInteractEntity(PlayerInteractEntityEvent event) {
        if (configs.afk().activity().has(Trigger.INTERACT)) {
            onActivity(event.getPlayer());
        }
    }

    public void handleInventoryClick(InventoryClickEvent event) {
        if (configs.afk().activity().has(Trigger.INVENTORY)
                && event.getWhoClicked() instanceof Player player) {
            onActivity(player);
        }
    }

    public void handleChatActivity(Player player) {
        if (configs.afk().activity().has(Trigger.CHAT)) {
            onActivity(player);
        }
    }

    public void handleCommandPreprocess(PlayerCommandPreprocessEvent event) {
        if (configs.afk().activity().has(Trigger.COMMAND) && !isAfkCommand(event.getMessage())) {
            onActivity(event.getPlayer()); // /afk itself never counts
        }
    }

    // Lifecycle

    public void handleJoin(Player player) {
        UUID uuid = player.getUniqueId();

        lastActivityMillis.put(uuid, System.currentTimeMillis());

        Scheduler.runEntityTimer(player, () -> checkIdle(player), 20L, 20L)
                .ifPresent(task -> idleChecks.put(uuid, task));
    }

    public void handleQuit(UUID uuid) {
        AfkSession session = sessions.remove(uuid);

        if (session != null) {
            actions.cancel(session.scheduledActions());
        }

        ScheduledTask idleCheck = idleChecks.remove(uuid);

        if (idleCheck != null) {
            idleCheck.cancel();
        }

        lastActivityMillis.remove(uuid);
        anchors.remove(uuid);
        notified.remove(uuid);
    }

    public void handleWorldChange(Player player) {
        if (isAfk(player.getUniqueId())
                && players.isFeatureRestricted(player, MainConfig.RestrictedFeature.AFK)) {
            endAfk(player);
        }
    }

    // Internal

    private void onActivity(Player player) {
        UUID uuid = player.getUniqueId();

        markActive(uuid);

        if (sessions.containsKey(uuid)) {
            endAfk(player);
        }
    }

    private void markActive(UUID uuid) {
        lastActivityMillis.put(uuid, System.currentTimeMillis());
        anchors.remove(uuid);
    }

    private void beginAfk(Player player, @Nullable String reason, boolean auto) {
        UUID uuid = player.getUniqueId();
        List<ScheduledTask> scheduled = actions.schedule(player, () -> placeholdersFor(uuid));
        AfkSession session = new AfkSession(Instant.now(), reason, auto, scheduled);

        sessions.put(uuid, session);
        anchors.remove(uuid);

        announce(player, "afk.enabled", placeholders(uuid, session));
    }

    private void endAfk(Player player) {
        UUID uuid = player.getUniqueId();
        AfkSession session = sessions.remove(uuid);

        if (session == null) {
            return;
        }

        actions.cancel(session.scheduledActions());
        markActive(uuid);

        announce(player, "afk.disabled", placeholders(uuid, session));
    }

    private void announce(Player player,
                          String langKey,
                          Map<String, String> placeholders) {
        List<String> lines = configs.lang().get(langKey);

        if (configs.afk().general().broadcast()) {
            messenger.broadcast(lines, placeholders);
        } else {
            messenger.send(player, lines, placeholders);
        }
    }

    private void checkIdle(Player player) {
        General settings = configs.afk().general();
        UUID uuid = player.getUniqueId();

        if (!settings.idleEnabled() || sessions.containsKey(uuid)) {
            return;
        }

        long now = System.currentTimeMillis();
        boolean exempt = player.hasPermission(Permissions.Bypass.AFK_IDLE)
                || players.isFeatureRestricted(player, MainConfig.RestrictedFeature.AFK);

        if (exempt) {
            lastActivityMillis.put(uuid, now); // time spent exempt doesn't count against them later
            return;
        }

        Long last = lastActivityMillis.putIfAbsent(uuid, now);

        if (last != null && now - last >= settings.idleTimeout() * 1000L) {
            beginAfk(player, null, true);
        }
    }

    private @Nullable Map<String, String> placeholdersFor(UUID uuid) {
        AfkSession session = sessions.get(uuid);

        return session != null ? placeholders(uuid, session) : null;
    }

    private Map<String, String> placeholders(UUID uuid,
                                             AfkSession session) {
        Map<String, String> placeholders = new LinkedHashMap<>();
        Duration elapsed = Duration.between(session.since(), Instant.now());
        String duration = TimeFormatter.duration(
                elapsed,
                configs.main().formatting(),
                configs.lang());

        players.formatDisplayName(placeholders, "player", uuid);
        placeholders.put("reason", resolveReason(session));
        placeholders.put("duration", duration);
        placeholders.put("duration_raw", String.valueOf(Math.max(0, elapsed.getSeconds())));

        return placeholders;
    }

    private String resolveReason(AfkSession session) {
        String reason = session.reason();

        if (reason == null || reason.isBlank() || !configs.afk().reason().enabled()) {
            return configs.lang().get("placeholders.no-reason").getFirst();
        }

        return MiniText.mini().escapeTags(reason);
    }

    private boolean isAfkCommand(String rawMessage) {
        String withoutSlash = rawMessage.startsWith("/") ? rawMessage.substring(1) : rawMessage;
        int spaceIndex = withoutSlash.indexOf(' ');
        String label = spaceIndex >= 0 ? withoutSlash.substring(0, spaceIndex) : withoutSlash;
        DynamicCommand afkCommand = configs.commands().findCommandOrDisabled("afk");

        if (label.equalsIgnoreCase(afkCommand.name())) {
            return true;
        }

        for (String alias : afkCommand.aliases()) {
            if (label.equalsIgnoreCase(alias)) {
                return true;
            }
        }

        return false;
    }
}