package com.ftxeven.aircore.command.player.utilities;

import com.ftxeven.aircore.config.MainConfig.RestrictedFeature;
import com.ftxeven.aircore.model.PlayerProfile;
import com.ftxeven.aircore.service.player.ProfileService;
import com.ftxeven.aircore.util.TimeFormatter;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;

// "/playertime <set|add|reset>" and "/playerweather <clear|thunder|reset>": what one player sees
public final class PersonalCommand extends SettingCommand {

    private static final String RESET = "reset";
    private static final long DAY_TICKS = 24000L;

    private final boolean time;

    private PersonalCommand(Context ctx,
                            String key,
                            boolean time) {
        super(ctx, key);
        this.time = time;
    }

    public static PersonalCommand time(Context ctx) {
        return new PersonalCommand(ctx, "playertime", true);
    }

    public static PersonalCommand weather(Context ctx) {
        return new PersonalCommand(ctx, "playerweather", false);
    }

    @Override
    public Arity arity(CommandSender sender,
                       String[] args) {
        return arityWithTarget(sender, time && !action(args).equals(RESET) ? 2 : 1);
    }

    @Override
    protected Optional<Change> read(Invocation invocation) {
        String action = action(invocation.args());

        if (action.isEmpty()) {
            sendUsage(invocation);
            return Optional.empty();
        }

        return time ? readTime(invocation, action) : Optional.of(readWeather(invocation, action));
    }

    private Optional<Change> readTime(Invocation invocation,
                                      String action) {
        boolean reset = action.equals(RESET);
        boolean add = action.equals("add");
        OptionalLong parsed = reset
                ? OptionalLong.of(0)
                : WorldCommand.parseTime(durations(), invocation.args()[1], add,
                spec().sourceParam(2, "DURATION_UNITS"));

        if (parsed.isEmpty()) {
            feedback().send(invocation.sender(), "errors.general.invalid-time");
            return Optional.empty();
        }

        long ticks = parsed.getAsLong();

        return Optional.of(personal(
                invocation.arg(reset ? 1 : 2),
                "utilities.time.player." + action,
                reset ? null : RestrictedFeature.CUSTOM_TIME,
                reset ? Map.of() : timePlaceholders(add, ticks),
                PlayerProfile::playerTime,
                (online, previous) -> reset ? null : nextTime(online, previous, add, ticks),
                (player, value) -> {
                    if (value == null) {
                        player.resetPlayerTime();
                    } else {
                        player.setPlayerTime(value, false);
                    }
                },
                ProfileService.Setting.PLAYER_TIME
        ));
    }

    private Change readWeather(Invocation invocation,
                               String action) {
        boolean reset = action.equals(RESET);
        PlayerProfile.PersonalWeather weather = reset ? null
                : action.equals("clear")
                  ? PlayerProfile.PersonalWeather.CLEAR
                  : PlayerProfile.PersonalWeather.THUNDER;

        return personal(
                invocation.arg(1),
                "utilities.weather.player." + (reset ? RESET : "set"),
                reset ? null : RestrictedFeature.CUSTOM_WEATHER,
                reset ? Map.of() : Map.of("weather", feedback().text("utilities.weather.values." + action)),
                PlayerProfile::playerWeather,
                (online, previous) -> weather,
                (player, value) -> {
                    if (value == null) {
                        player.resetPlayerWeather();
                    } else {
                        player.setPlayerWeather(value.toBukkit());
                    }
                },
                ProfileService.Setting.PLAYER_WEATHER
        );
    }

    // 'next' gives the new value, null to reset. It only reads the previous one when it has to
    private <T> Change personal(@Nullable String typed,
                                String lang,
                                @Nullable RestrictedFeature restriction,
                                Map<String, String> placeholders,
                                Function<PlayerProfile, T> current,
                                BiFunction<Player, Supplier<T>, T> next,
                                BiConsumer<Player, T> show,
                                ProfileService.Setting<T> setting) {
        Editor editor = (uuid, online, stored) -> {
            T previous = stored == null ? null : current.apply(stored);
            T value = next.apply(online, () -> previous);

            return new Edit(!Objects.equals(previous, value), () -> {
                if (online != null) {
                    show.accept(online, value);
                }

                services().profiles().set(uuid, setting, value);
                return true;
            }, placeholders);
        };

        return new Change(typed, lang, restriction, null, placeholders, editor,
                uuid -> services().profiles().set(uuid, setting, next.apply(null,
                        () -> services().profiles().find(uuid).map(current).orElse(null))));
    }

    private static int nextTime(@Nullable Player online,
                                Supplier<Integer> previous,
                                boolean add,
                                long ticks) {
        long base = 0;

        if (add && online != null) {
            base = online.getPlayerTime();
        } else if (add) {
            Integer stored = previous.get();
            base = stored == null ? 0 : stored;
        }

        return (int) Math.floorMod(base + ticks, DAY_TICKS);
    }

    private Map<String, String> timePlaceholders(boolean add,
                                                 long ticks) {
        long shown = add ? ticks : Math.floorMod(ticks, DAY_TICKS);

        return Map.of(
                "time", add
                        ? TimeFormatter.ticks(shown, configs().main().formatting(), configs().lang())
                        : TimeFormatter.clock(shown, configs().main().formatting()),
                "ticks", TimeFormatter.tickCount(shown, configs().lang())
        );
    }
}