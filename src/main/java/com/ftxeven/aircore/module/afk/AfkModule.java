package com.ftxeven.aircore.module.afk;

import com.ftxeven.aircore.config.MainConfig;
import com.ftxeven.aircore.model.Position;
import com.ftxeven.aircore.module.ActivityRules;
import com.ftxeven.aircore.module.ModuleContext;
import com.ftxeven.aircore.module.PluginModule;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.service.Outcome;
import com.ftxeven.aircore.util.Cooldowns;
import com.ftxeven.aircore.util.Scheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

// who is away: set by /afk or by sitting idle, ended by activity
public final class AfkModule implements PluginModule, Listener {

    // 'reason' is empty when none was given
    public record Session(Instant since,
                          String reason,
                          boolean auto) {

        public long seconds() {
            return Math.max(0, Duration.between(since, Instant.now()).getSeconds());
        }
    }

    private final ModuleContext context;
    private final AfkConfig config;
    private final AfkMessages messages;
    private final Map<UUID, State> states = new ConcurrentHashMap<>();

    public AfkModule(ModuleContext context) {
        this.context = context;
        this.config = context.configs().afk();
        this.messages = new AfkMessages(context);
    }

    // Lifecycle

    @Override
    public void start() {
        config.steps().forEach(step -> context.actions().check(step.actions(), problem ->
                context.logger().warning("AFK actions-after " + step.seconds() + "s: " + problem)));
    }

    @Override
    public void reload() {
        start();
    }

    // Players

    @Override
    public void join(Player player) {
        State state = state(player.getUniqueId());

        Scheduler.runEntityTimer(player, () -> tick(player, state), 20L, 20L)
                .ifPresent(timer -> state.timer = timer);
    }

    @Override
    public void quit(Player player) {
        State state = states.remove(player.getUniqueId());
        ScheduledTask timer = state != null ? state.timer : null;

        if (timer != null) {
            timer.cancel();
        }
    }

    // API

    // true when they are now afk, false when they are back
    public Outcome<Boolean> toggle(Player player,
                                   @Nullable String reason) {
        if (isAfk(player.getUniqueId())) {
            end(player);
            return Outcome.success(false);
        }

        if (restricted(player)) {
            return Outcome.denied(AfkMessages.restricted(player.getWorld().getName()));
        }

        Outcome<String> checked = reason == null || reason.isBlank() || !config.reason().enabled()
                ? Outcome.success("")
                : config.reason().rules().check(
                reason,
                player,
                Permissions.Bypass.AFK_BLACKLIST,
                context.services().profanity(),
                AfkMessages.REASON_ERRORS);

        return switch (checked) {
            case Outcome.Denied<String> denied -> denied.as();
            case Outcome.Ok<String>(String text) -> {
                begin(player, text, false);
                yield Outcome.success(true);
            }
        };
    }

    public Optional<Session> session(UUID uuid) {
        State state = states.get(uuid);

        return Optional.ofNullable(state != null ? state.afk : null);
    }

    public boolean isAfk(UUID uuid) {
        return session(uuid).isPresent();
    }

    // the reason as it is shown
    public Optional<String> reason(UUID uuid) {
        return session(uuid).map(messages::reason);
    }

    public long count() {
        return states.values().stream()
                .filter(state -> state.afk != null)
                .count();
    }

    // tells whoever reaches out to an afk player that they are away
    public void notifyIfAfk(CommandSender initiator,
                            UUID target,
                            AfkConfig.NotifyAction action) {
        AfkConfig.Notice notice = config.notice();
        Session session = session(target).orElse(null);

        if (session == null || !notice.applies(action)) {
            return;
        }

        if (initiator instanceof Player player
                && (player.getUniqueId().equals(target)
                || state(player.getUniqueId()).told.checkAndStart(target, notice.cooldown()) > 0)) {
            return;
        }

        messages.interaction(initiator, target, session);
    }

    // Activity

    @Override
    public void activity(Player player,
                         ActivityRules.Trigger trigger) {
        if (config.activity().has(trigger)) {
            wake(player);
        }
    }

    // /afk itself never counts
    @Override
    public void command(Player player,
                        String label) {
        if (!context.configs().commands().spec("afk").matches(label)) {
            PluginModule.super.command(player, label);
        }
    }

    @Override
    public void moved(PlayerMoveEvent event) {
        ActivityRules rules = config.activity();

        if (!rules.tracksMovement()) {
            return;
        }

        State state = state(event.getPlayer().getUniqueId());
        Position anchor = state.anchor;

        if (anchor == null) {
            anchor = Position.of(event.getFrom());
            state.anchor = anchor;
        }

        if (rules.movement(anchor, Position.of(event.getTo())) != null) {
            wake(event.getPlayer());
        }
    }

    // being moved by something else isn't activity
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        State state = states.get(event.getPlayer().getUniqueId());

        if (state != null) {
            state.anchor = null;
        }
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        Player player = event.getPlayer();

        if (isAfk(player.getUniqueId()) && restricted(player)) {
            end(player);
        }
    }

    // Internals

    // every second, on the player's thread
    private void tick(Player player,
                      State state) {
        Session session = state.afk;

        if (session != null) {
            runDueSteps(player, state, session);
            return;
        }

        int timeout = config.general().idleTimeout();

        if (timeout <= 0) {
            return;
        }

        long now = System.currentTimeMillis();

        if (player.hasPermission(Permissions.Bypass.AFK_IDLE) || restricted(player)) {
            state.lastActive = now; // time spent exempt doesn't count against them later
        } else if (now - state.lastActive >= timeout * 1000L) {
            begin(player, "", true);
        }
    }

    private void wake(Player player) {
        State state = state(player.getUniqueId());
        state.lastActive = System.currentTimeMillis();
        state.anchor = null;

        if (state.afk != null) {
            end(player);
        }
    }

    private void begin(Player player,
                       String reason,
                       boolean auto) {
        State state = state(player.getUniqueId());
        Session session = new Session(Instant.now(), reason, auto);

        state.nextStep = 0;
        state.anchor = null;
        state.afk = session;

        messages.enabled(player, session);
        runDueSteps(player, state, session);
    }

    private void end(Player player) {
        State state = state(player.getUniqueId());
        Session session = state.afk;

        if (session == null) {
            return;
        }

        state.afk = null;
        state.anchor = null;
        state.lastActive = System.currentTimeMillis();

        messages.disabled(player, session);
    }

    private void runDueSteps(Player player,
                             State state,
                             Session session) {
        if (player.hasPermission(Permissions.Bypass.AFK_ACTIONS)) {
            return;
        }

        List<AfkConfig.Step> steps = config.steps();
        long elapsed = session.seconds();

        // a step may itself end the session
        while (state.afk == session
                && state.nextStep < steps.size()
                && steps.get(state.nextStep).seconds() <= elapsed) {
            run(player, session, steps.get(state.nextStep++));
        }
    }

    private void run(Player player,
                     Session session,
                     AfkConfig.Step step) {
        context.actions().run(step.actions(), context.scope(player, "afk step " + step.seconds() + "s")
                .put(values -> messages.writeTime(values, session))
                .putTyped("reason", messages.plainReason(session))
                .bossBar("afk:" + step.seconds()));
    }

    private boolean restricted(Player player) {
        return context.services().applier().restricts(player, player, MainConfig.RestrictedFeature.AFK);
    }

    private State state(UUID uuid) {
        return states.computeIfAbsent(uuid, ignored -> new State());
    }

    // Types

    // everything kept about one online player
    private static final class State {

        private final Cooldowns<UUID> told = new Cooldowns<>(); // afk players they were told about
        private volatile long lastActive = System.currentTimeMillis();
        private volatile @Nullable Position anchor; // where they last counted as active
        private volatile @Nullable Session afk;
        private volatile @Nullable ScheduledTask timer;
        private int nextStep;
    }
}