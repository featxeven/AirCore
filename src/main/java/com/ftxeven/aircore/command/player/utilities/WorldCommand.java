package com.ftxeven.aircore.command.player.utilities;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.core.command.argument.DurationUnits;
import com.ftxeven.aircore.core.util.Scheduler;
import com.ftxeven.aircore.util.TimeFormatter;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.*;

// "/time <set|add> <time> [world]" and "/weather <clear|rain|thunder> [world]"
public final class WorldCommand extends BaseCommand {

    private static final Map<String, Long> KEYWORDS = Map.of(
            "day", 1000L,
            "noon", 6000L,
            "night", 13000L,
            "midnight", 18000L
    );

    private final boolean time;

    private WorldCommand(Context ctx,
                         String key,
                         boolean time) {
        super(ctx, key);
        this.time = time;
    }

    public static WorldCommand time(Context ctx) {
        return new WorldCommand(ctx, "time", true);
    }

    public static WorldCommand weather(Context ctx) {
        return new WorldCommand(ctx, "weather", false);
    }

    // a keyword such as "noon" (not for amounts being added) or a duration
    static OptionalLong parseTime(DurationUnits durations,
                                  String raw,
                                  boolean delta,
                                  String filter) {
        Long keyword = delta ? null : KEYWORDS.get(raw.toLowerCase(Locale.ROOT));
        return keyword != null ? OptionalLong.of(keyword) : durations.parse(raw, filter);
    }

    @Override
    public Arity arity(CommandSender sender) {
        int leading = time ? 2 : 1;
        return Arity.between(sender instanceof Player ? leading : leading + 1, leading + 1);
    }

    @Override
    public void execute(Invocation invocation) {
        String action = action(invocation.args());

        if (action.isEmpty()) {
            sendUsage(invocation);
            return;
        }

        String named = invocation.arg(time ? 2 : 1);
        World world = named == null ? invocation.player().getWorld() : Bukkit.getWorld(named);

        if (world == null) {
            feedback().send(invocation.sender(), "errors.general.world-not-found",
                    Map.of("world", escapeUserInput(named)));
        } else if (time) {
            setTime(invocation, world, action);
        } else {
            setWeather(invocation, world, action);
        }
    }

    private void setTime(Invocation invocation,
                         World world,
                         String action) {
        boolean add = action.equals("add");
        OptionalLong parsed = parseTime(durations(), invocation.args()[1], add,
                spec().sourceParam(2, "DURATION_UNITS"));

        if (parsed.isEmpty()) {
            feedback().send(invocation.sender(), "errors.general.invalid-time");
            return;
        }

        long ticks = parsed.getAsLong();
        Map<String, String> placeholders = Map.of(
                "time", add
                        ? TimeFormatter.ticks(ticks, configs().main().formatting(), configs().lang())
                        : TimeFormatter.clock(ticks, configs().main().formatting()),
                "ticks", TimeFormatter.tickCount(ticks, configs().lang())
        );

        apply(invocation, world, "utilities.time.world." + action, placeholders,
                add ? () -> world.setFullTime(world.getFullTime() + ticks) : () -> world.setTime(ticks));
    }

    private void setWeather(Invocation invocation,
                            World world,
                            String action) {
        Map<String, String> placeholders =
                Map.of("weather", feedback().text("utilities.weather.values." + action));

        apply(invocation, world, "utilities.weather.world.set", placeholders, () -> {
            world.setStorm(!action.equals("clear"));
            world.setThundering(action.equals("thunder"));
        });
    }

    // changes the world on the global thread, then reports back to the sender
    private void apply(Invocation invocation,
                       World world,
                       String langKey,
                       Map<String, String> values,
                       Runnable change) {
        CommandSender sender = invocation.sender();
        boolean named = invocation.arg(time ? 2 : 1) != null;
        Map<String, String> placeholders = new LinkedHashMap<>(values);
        placeholders.put("world", world.getName());

        Scheduler.runGlobal(() -> {
            try {
                change.run();
            } catch (IllegalArgumentException e) { // a world without a clock
                Scheduler.runTargetAware(sender,
                        () -> feedback().send(sender, "errors.general.world-no-clock", placeholders));
                return;
            }

            Scheduler.runTargetAware(sender, () -> {
                completeCooldown(invocation);
                feedback().send(sender, named ? langKey + "-in" : langKey, placeholders);
            });
        });
    }
}