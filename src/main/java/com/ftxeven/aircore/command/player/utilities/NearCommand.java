package com.ftxeven.aircore.command.player.utilities;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.config.MainConfig;
import com.ftxeven.aircore.core.command.argument.Targets.LiveTarget;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.core.util.Scheduler;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.regex.Pattern;

// "/near [radius] [player]"
public final class NearCommand extends BaseCommand {

    private static final String LANG = "utilities.near.";

    // digits with an optional sign and fraction, anything else typed is read as a player
    private static final Pattern NUMBER = Pattern.compile("[+-]?\\d+(\\.\\d+)?");
    // closer than this (squared) on the horizontal plane reads as "here" instead of a heading
    private static final double HERE_DISTANCE_SQUARED = 1.0D;
    // a candidate whose entity retires mid-search never reports back, so the search closes on its own
    private static final long SEARCH_TIMEOUT_TICKS = 40L;

    public NearCommand(Context ctx) {
        super(ctx, "near", othersAccess("near"));
    }

    @Override
    public Arity arity(CommandSender sender) {
        return Arity.between(
                sender instanceof Player ? 0 : 1,
                access().canTargetOthers(sender) ? 2 : 1
        );
    }

    @Override
    public void execute(Invocation invocation) {
        String radiusArg = null;
        String playerArg = null;

        // the two may come in either order
        for (String arg : invocation.args()) {
            if (radiusArg == null && NUMBER.matcher(arg).matches()) {
                radiusArg = arg;
            } else if (playerArg == null) {
                playerArg = arg;
            } else {
                sendUsage(invocation);
                return;
            }
        }

        CommandSender sender = invocation.sender();
        MainConfig.Near near = configs().main().utilityDefaults().near();
        OptionalDouble radius = resolveRadius(sender, near, radiusArg);

        if (radius.isEmpty()) {
            return;
        }

        targets().resolveLive(sender, playerArg, access(), target -> {
            if (target instanceof LiveTarget.Single single) {
                search(invocation, single, radius.getAsDouble(), near);
            }
        });
    }

    // Radius

    private OptionalDouble resolveRadius(CommandSender sender,
                                         MainConfig.Near near,
                                         @Nullable String typed) {
        if (typed == null) {
            return OptionalDouble.of(near.defaultRadius());
        }

        double radius = Double.parseDouble(typed);

        if (radius < near.minRadius()) {
            return refuseRadius(sender, "radius-too-small", "min", near.minRadius());
        }

        if (!near.radiusUnlimited() && radius > near.maxRadius()
                && !sender.hasPermission(Permissions.Bypass.NEAR_RADIUS)) {
            return refuseRadius(sender, "radius-too-large", "max", near.maxRadius());
        }

        return radius > near.hardMaxRadius()
                ? refuseRadius(sender, "radius-hard-limit", "max", near.hardMaxRadius())
                : OptionalDouble.of(radius);
    }

    private OptionalDouble refuseRadius(CommandSender sender,
                                        String error,
                                        String placeholder,
                                        Number limit) {
        feedback().send(sender, LANG + "errors." + error, Map.of(placeholder, String.valueOf(limit)));
        return OptionalDouble.empty();
    }

    // Search

    private void search(Invocation invocation,
                        LiveTarget.Single center,
                        double radius,
                        MainConfig.Near near) {
        CommandSender sender = invocation.sender();
        Player player = center.player();

        // who the sender can see is their own state, so it is read here on their thread
        List<Player> candidates = Bukkit.getOnlinePlayers().stream()
                .map(Player.class::cast)
                .filter(online -> !online.getUniqueId().equals(player.getUniqueId()))
                .filter(online -> !near.hide().vanished()
                        || !(sender instanceof Player viewer)
                        || viewer.canSee(online))
                .toList();

        // the origin is read on the center's own thread, then every candidate reports from theirs
        Scheduler.runEntity(player, () -> {
            if (blockedByWorldRestriction(sender, player, center.self(), MainConfig.RestrictedFeature.NEAR)) {
                return;
            }

            completeCooldown(invocation);
            collect(player.getLocation(), radius, near, candidates, hits ->
                    Scheduler.runTargetAware(sender, () -> report(sender, center, radius, near, hits)));
        });
    }

    // 'done' runs once: when everyone has reported, or at the timeout
    private void collect(Location origin,
                         double radius,
                         MainConfig.Near near,
                         List<Player> candidates,
                         Consumer<List<Hit>> done) {
        Queue<Hit> hits = new ConcurrentLinkedQueue<>();
        AtomicInteger pending = new AtomicInteger(candidates.size());
        AtomicBoolean finished = new AtomicBoolean();
        Runnable finish = () -> {
            if (finished.compareAndSet(false, true)) {
                done.accept(List.copyOf(hits));
            }
        };

        if (candidates.isEmpty()) {
            finish.run();
            return;
        }

        Scheduler.runGlobalLater(finish, SEARCH_TIMEOUT_TICKS);

        eachLive(candidates, candidate -> {
            try {
                measure(candidate, origin, radius, near).ifPresent(hits::add);
            } finally {
                if (pending.decrementAndGet() == 0) {
                    finish.run();
                }
            }
        });
    }

    // runs on the candidate's own thread
    private Optional<Hit> measure(Player candidate,
                                  Location origin,
                                  double radius,
                                  MainConfig.Near near) {
        Location at = candidate.getLocation();

        if (!Objects.equals(at.getWorld(), origin.getWorld())) {
            return Optional.empty();
        }

        double dx = at.getX() - origin.getX();
        double dz = at.getZ() - origin.getZ();
        double dy = near.ignoreHeight() ? 0.0D : at.getY() - origin.getY();
        double distanceSquared = dx * dx + dy * dy + dz * dz;

        if (distanceSquared > radius * radius
                || near.hide().spectators() && candidate.getGameMode() == GameMode.SPECTATOR
                || candidate.hasPermission(Permissions.Bypass.NEAR_HIDDEN)) {
            return Optional.empty();
        }

        boolean afk = modules().afk().isAfk(candidate.getUniqueId());

        if (afk && near.hide().afk()) {
            return Optional.empty();
        }

        boolean here = dx * dx + dz * dz < HERE_DISTANCE_SQUARED;

        return Optional.of(new Hit(candidate, Math.sqrt(distanceSquared), Headings.bearingTo(dx, dz), here, afk));
    }

    // Output

    private void report(CommandSender sender,
                        LiveTarget.Single center,
                        double radius,
                        MainConfig.Near near,
                        List<Hit> hits) {
        String suffix = center.self() ? "" : "-other";
        Map<String, String> placeholders = center.self()
                ? new LinkedHashMap<>()
                : feedback().targetPlaceholders(center.player());
        placeholders.put("radius", BigDecimal.valueOf(radius).stripTrailingZeros().toPlainString());
        placeholders.put("count", String.valueOf(hits.size()));

        if (hits.isEmpty()) {
            feedback().send(sender, LANG + "list.empty" + suffix, placeholders);
            return;
        }

        int shown = near.resultsUnlimited() ? hits.size() : Math.min(hits.size(), near.maxResults());
        StringJoiner entries = new StringJoiner(feedback().text(LANG + "list.separator"));
        hits.stream()
                .sorted(order(near.sort()))
                .limit(shown)
                .forEach(hit -> entries.add(entry(sender, hit, near)));

        if (shown < hits.size()) {
            entries.add(feedback().render(sender, LANG + "list.more",
                    Map.of("remaining", String.valueOf(hits.size() - shown))));
        }

        placeholders.put("players", entries.toString());
        feedback().send(sender, LANG + "list.header" + suffix, placeholders);
    }

    private String entry(CommandSender viewer,
                         Hit hit,
                         MainConfig.Near near) {
        Map<String, String> placeholders = new LinkedHashMap<>();
        services().names().cached(hit.player()).writeTo(placeholders, "player");
        placeholders.put("distance",
                String.format(Locale.ROOT, "%." + near.distanceDecimals() + "f", hit.distance()));
        placeholders.put("direction", feedback().text(hit.here()
                ? LANG + "values.here"
                : "utilities.compass.values." + Headings.key(hit.bearing())));

        return feedback().render(viewer, LANG + (hit.afk() ? "list.entry-afk" : "list.entry"), placeholders);
    }

    private static Comparator<Hit> order(MainConfig.NearSort sort) {
        Comparator<Hit> byName = Comparator.comparing(
                hit -> hit.player().getName(),
                String.CASE_INSENSITIVE_ORDER
        );

        return switch (sort) {
            case DISTANCE -> Comparator.comparingDouble(Hit::distance).thenComparing(byName);
            case NAME -> byName;
        };
    }

    // Types

    private record Hit(Player player,
                       double distance,
                       double bearing,
                       boolean here,
                       boolean afk) {}
}