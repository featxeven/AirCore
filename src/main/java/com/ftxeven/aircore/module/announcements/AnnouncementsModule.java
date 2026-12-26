package com.ftxeven.aircore.module.announcements;

import com.ftxeven.aircore.core.action.ActionList;
import com.ftxeven.aircore.core.action.SenderScope;
import com.ftxeven.aircore.core.action.TimedArgs;
import com.ftxeven.aircore.core.action.ActionArgs;
import com.ftxeven.aircore.model.PlayerProfile;
import com.ftxeven.aircore.module.ModuleContext;
import com.ftxeven.aircore.module.PluginModule;
import com.ftxeven.aircore.module.announcements.AnnouncementsConfig.Announcement;
import com.ftxeven.aircore.module.announcements.AnnouncementsConfig.Entry;
import com.ftxeven.aircore.module.announcements.AnnouncementsConfig.Schedule;
import com.ftxeven.aircore.core.util.Scheduler;
import com.ftxeven.aircore.core.util.WeightedRandom;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

public final class AnnouncementsModule implements PluginModule {

    // a word, or a "quoted text"
    private static final Pattern ARG = Pattern.compile("\"(.*?)(?:\"(?=\\s|$)|$)|(\\S+)");

    // what a run of an announcement's actions knows about it
    private record Fired(String key,
                         Announcement announcement,
                         Map<String, String> args) implements SenderScope.Extras {}

    private final ModuleContext context;
    private final AnnouncementsConfig config;
    private final PersistentBossBars bars;
    private final Map<String, ScheduledTask> timers = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> positions = new ConcurrentHashMap<>(); // ORDERED sequences

    public AnnouncementsModule(ModuleContext context) {
        this.context = context;
        this.config = context.configs().announcements();
        this.bars = new PersistentBossBars(context, this::receives, this::keepsBar);

        context.actions().register("announce", this::announce);
        context.actions().register(PersistentBossBars.ACTION, this::persist);
        context.actions().register("clear-bossbar", this::clear);
    }

    // Lifecycle

    @Override
    public void start() {
        config.announcements().forEach((key, announcement) -> {
            announcement.entries().forEach(entry -> {
                check(key, entry.actions());
                check(key, entry.once());
            });

            if (announcement.enabled()) {
                schedule(key, announcement);
            }
        });

        bars.prune();
    }

    @Override
    public void reload() {
        stop();
        positions.clear();
        start();
    }

    @Override
    public void stop() {
        timers.values().forEach(ScheduledTask::cancel);
        timers.clear();
    }

    @Override
    public void ready(Player player,
                      PlayerProfile profile,
                      boolean firstJoin) {
        bars.restore(player);
    }

    // API

    // false when there is no such announcement, or it is disabled
    public boolean trigger(String key,
                           List<String> args) {
        Announcement announcement = config.announcements().get(key);

        if (announcement == null) {
            if (config.disabledByFile().contains(key)) {
                context.logger().info("Announcement '" + key + "' is disabled via its config file, ignoring trigger");
            } else {
                context.logger().warning("Attempted to trigger unknown announcement '" + key + "'");
            }

            return false;
        }

        if (!announcement.enabled()) {
            return false;
        }

        Map<String, String> placeholders = new LinkedHashMap<>();

        for (int i = 0; i < args.size(); i++) {
            placeholders.put("announcement_arg_" + (i + 1), args.get(i));
        }

        Scheduler.runGlobal(() -> fire(key, announcement, placeholders));
        return true;
    }

    public static List<String> parseArgs(String[] tokens,
                                         int from) {
        return split(String.join(" ", Arrays.copyOfRange(tokens, Math.min(from, tokens.length), tokens.length)));
    }

    public Set<String> keys() {
        return config.keys();
    }

    public boolean isEnabled(String key) {
        Announcement announcement = config.announcements().get(key);

        return announcement != null && announcement.enabled();
    }

    public boolean isDisabledByFile(String key) {
        return config.disabledByFile().contains(key);
    }

    // Firing

    private void fire(String key,
                      Announcement announcement,
                      Map<String, String> args) {
        List<Entry> entries = announcement.entries();

        if (entries.isEmpty()) {
            return;
        }

        Fired fired = new Fired(key, announcement, args);

        switch (announcement.sequence()) {
            case ORDERED -> deliver(fired, entries.get(Math.floorMod(
                    positions.computeIfAbsent(key, ignored -> new AtomicInteger()).getAndIncrement(),
                    entries.size())));
            case RANDOM -> deliver(fired, WeightedRandom.pick(entries, Entry::weight));
            case CHAIN -> entries.forEach(entry -> {
                if (entry.offset() <= 0) {
                    deliver(fired, entry);
                } else {
                    Scheduler.runGlobalLater(() -> deliver(fired, entry), entry.offset() * 20L);
                }
            });
        }
    }

    private void deliver(Fired fired,
                         Entry entry) {
        context.actions().run(entry.once(), scope(Bukkit.getConsoleSender(), fired));

        if (entry.actions().isEmpty()) {
            return;
        }

        Announcement announcement = fired.announcement();

        for (Player player : Bukkit.getOnlinePlayers()) {
            if (!receives(player, announcement.force())) {
                continue;
            }

            Scheduler.runEntity(player, () -> {
                SenderScope scope = scope(player, fired);

                if (context.conditions().evaluate(announcement.conditions(), scope.placeholderResolver())) {
                    context.actions().run(entry.actions(), scope);
                }
            });
        }
    }

    private SenderScope scope(CommandSender sender,
                              Fired fired) {
        return context.scope(sender, "announcement '" + fired.key() + "'")
                .put(fired.args())
                .bossBar(fired.key())
                .extras(fired);
    }

    private boolean receives(Player player,
                             boolean forced) {
        return forced || context.services().profiles().peek(player.getUniqueId())
                .map(profile -> profile.toggles().announce())
                .orElse(true);
    }

    // Scheduling

    private void schedule(String key,
                          Announcement announcement) {
        Schedule schedule = announcement.schedule();
        Runnable run = () -> fire(key, announcement, Map.of());

        switch (schedule.type()) {
            case INTERVAL -> timers.put(key, Scheduler.runGlobalTimer(
                    run,
                    Math.max(1, schedule.delay() * 20L),
                    Math.max(1, schedule.interval()) * 20L));
            case CRON -> cron(key, schedule, run,
                    ZonedDateTime.now(context.configs().main().formatting().timezone()));
            case STARTUP -> Scheduler.runGlobal(run);
            case MANUAL -> {
                // only 'trigger'
            }
        }
    }

    // searches from 'after', as a timer that runs early must not find the same time again
    private void cron(String key,
                      Schedule schedule,
                      Runnable run,
                      ZonedDateTime after) {
        ZonedDateTime now = ZonedDateTime.now(after.getZone());
        ZonedDateTime next = schedule.next(now.isAfter(after) ? now : after);

        if (next == null) {
            context.logger().warning("Announcement '" + key + "' has no CRON time to fire at "
                    + "(check 'times' and 'dates'), leaving it unscheduled");
            return;
        }

        timers.put(key, Scheduler.runGlobalLater(() -> {
            run.run();
            cron(key, schedule, run, next);
        }, Math.max(1, Duration.between(now, next).toMillis() / 50)));
    }

    // Actions

    // [announce] id:<announcement> "arg" "arg". Split before placeholders, so typed text can't replace the id
    private void announce(SenderScope scope,
                          String raw) {
        List<String> tokens = new ArrayList<>(split(raw));
        String id = tokens.stream()
                .filter(token -> token.startsWith("id:"))
                .findFirst()
                .orElse(null);

        if (id == null) {
            context.logger().warning("[announce] on " + scope.origin() + " requires 'id:<announcement>'");
            return;
        }

        tokens.remove(id);
        trigger(scope.resolve(ActionArgs.unquote(id.substring(3))).trim(),
                tokens.stream().map(scope::render).toList());
    }

    // [persist-bossbar] 'text' <duration:#> <color:X> <overlay:X> <progress:#> <countdown:BOOL>
    private void persist(SenderScope scope,
                         String raw) {
        if (!(scope.extras() instanceof Fired fired) || scope.sender() instanceof Player) {
            context.logger().warning("[persist-bossbar] only works under 'once' of an announcement, found on "
                    + scope.origin());
            return;
        }

        bars.persist(fired.key(), fired.announcement(), fired.args(), TimedArgs.read(raw), scope);
    }

    // [clear-bossbar] [announcement], its own when left out
    private void clear(SenderScope scope,
                       String raw) {
        String key = raw.isBlank() && scope.extras() instanceof Fired fired
                ? fired.key()
                : scope.resolve(raw).trim();

        if (key.isEmpty()) {
            context.logger().warning("[clear-bossbar] on " + scope.origin() + " needs the announcement's name");
            return;
        }

        bars.clear(key);
    }

    // Internals

    private boolean keepsBar(String key) {
        Announcement announcement = config.announcements().get(key);

        return announcement != null && announcement.enabled() && PersistentBossBars.usedBy(announcement);
    }

    private void check(String key,
                       ActionList actions) {
        context.actions().check(actions, error ->
                context.logger().warning("Announcement '" + key + "': " + error));
    }

    private static List<String> split(String text) {
        return ARG.matcher(text).results()
                .map(match -> match.group(1) != null ? match.group(1) : match.group(2))
                .toList();
    }
}