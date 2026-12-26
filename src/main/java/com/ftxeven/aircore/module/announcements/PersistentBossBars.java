package com.ftxeven.aircore.module.announcements;

import com.ftxeven.aircore.core.action.ActionEngine;
import com.ftxeven.aircore.core.action.ActionList;
import com.ftxeven.aircore.core.action.ActionScope;
import com.ftxeven.aircore.core.action.TimedArgs;
import com.ftxeven.aircore.core.condition.ConditionEvaluator;
import com.ftxeven.aircore.core.message.MessageTag;
import com.ftxeven.aircore.core.message.Messenger;
import com.ftxeven.aircore.database.repository.PersistentBossbarRepository;
import com.ftxeven.aircore.database.repository.PersistentBossbarRepository.State;
import com.ftxeven.aircore.module.ModuleContext;
import com.ftxeven.aircore.module.announcements.AnnouncementsConfig.Announcement;
import com.ftxeven.aircore.core.message.Placeholders;
import com.ftxeven.aircore.core.util.Scheduler;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import java.util.logging.Logger;

// boss bars that outlast the firing that made them: stored, and shown again to whoever joins
final class PersistentBossBars {

    static final String ACTION = "persist-bossbar";

    private final PersistentBossbarRepository repository;
    private final Messenger messenger;
    private final ConditionEvaluator conditions;
    private final Logger logger;
    private final BiPredicate<Player, Boolean> receives; // player, forced
    private final Predicate<String> kept; // whether the config still has a bar of this key

    PersistentBossBars(ModuleContext context,
                       BiPredicate<Player, Boolean> receives,
                       Predicate<String> kept) {
        this.repository = context.plugin().database().persistentBossbar();
        this.messenger = context.messenger();
        this.conditions = context.conditions();
        this.logger = context.logger();
        this.receives = receives;
        this.kept = kept;
    }

    // whether any entry of 'announcement' stores a bar
    static boolean usedBy(Announcement announcement) {
        List<ActionList.Node> nodes = new ArrayList<>();
        announcement.entries().forEach(entry -> entry.once().walk(nodes::add));

        return nodes.stream().anyMatch(node -> node instanceof ActionList.Line(String raw) && stores(raw));
    }

    void persist(String key,
                 Announcement announcement,
                 Map<String, String> placeholders,
                 TimedArgs args,
                 ActionScope scope) {
        State state = new State(
                key,
                args.text(),
                (int) args.number("duration", scope, 0), // 0 = until cleared
                args.get("color", "WHITE"),
                args.get("overlay", "PROGRESS"),
                Boolean.parseBoolean(args.get("countdown", "false")),
                args.number("progress", scope, 1.0),
                System.currentTimeMillis(),
                placeholders,
                true,
                announcement.force(),
                announcement.conditions());

        Scheduler.runAsync(() -> repository.save(state));
        Bukkit.getOnlinePlayers().forEach(player -> Scheduler.runEntity(player, () -> show(player, state)));
    }

    void clear(String key) {
        Scheduler.runAsync(() -> repository.clear(key));
        Bukkit.getOnlinePlayers().forEach(player ->
                Scheduler.runEntity(player, () -> messenger.bossBars().hide(player.getUniqueId(), key)));
    }

    void restore(Player player) {
        Scheduler.runAsync(() -> {
            List<State> live = live();

            if (!live.isEmpty()) {
                Scheduler.runEntity(player, () -> live.forEach(state -> show(player, state)));
            }
        });
    }

    // drops what ran out or is no longer configured
    void prune() {
        Scheduler.runAsync(this::live);
    }

    // Internals

    // the stored bars still worth showing, dropping the rest. Blocking
    private List<State> live() {
        long now = System.currentTimeMillis();
        List<State> live = new ArrayList<>();

        for (State state : repository.findAll()) {
            if (kept.test(state.key()) && !Timing.of(state, now).expired()) {
                live.add(state);
            } else {
                repository.clear(state.key());
            }
        }

        return live;
    }

    // player's own thread. The announcement's key is the bar's slot
    private void show(Player player,
                      State state) {
        Timing timing = Timing.of(state, System.currentTimeMillis());

        if (!player.isOnline()
                || timing.expired()
                || !receives.test(player, state.force())
                || !conditions.evaluate(state.conditions(), Placeholders.resolver(player, state.placeholders()))) {
            return;
        }

        boolean countdown = state.countdown() && !timing.infinite();

        messenger.bossBars().show(player, state.key(), new MessageTag.BossBar(
                Placeholders.apply(player, Placeholders.expandReferences(state.text()), state.placeholders()),
                timing.remainingTicks(),
                MessageTag.BossBar.readColor(state.color(), logger),
                MessageTag.BossBar.readOverlay(state.overlay(), logger),
                countdown ? timing.progress(state.initialProgress()) : (float) state.initialProgress(),
                countdown));
    }

    private static boolean stores(String raw) {
        ActionEngine.Call call = ActionEngine.Call.target(raw);

        return call != null && call.key().equals(ACTION);
    }

    // where a stored bar is in its life
    private record Timing(boolean infinite,
                          long totalTicks,
                          long elapsedTicks) {

        static Timing of(State state,
                         long now) {
            return new Timing(
                    state.durationSeconds() <= 0,
                    state.durationSeconds() * 20L,
                    Math.max(0, (now - state.startedAtEpochMillis()) / 50));
        }

        boolean expired() {
            return !infinite && elapsedTicks >= totalTicks;
        }

        long remainingTicks() {
            return infinite ? 0 : totalTicks - elapsedTicks;
        }

        float progress(double initial) {
            return (float) (infinite
                    ? initial
                    : Math.max(0, initial * (1 - (double) elapsedTicks / totalTicks)));
        }
    }
}