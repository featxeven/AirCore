package com.ftxeven.aircore.module.commands;

import com.ftxeven.aircore.command.player.PlayerLookup;
import com.ftxeven.aircore.core.action.SenderScope;
import com.ftxeven.aircore.core.command.argument.DurationUnits;
import com.ftxeven.aircore.core.command.argument.Targets.Selector;
import com.ftxeven.aircore.core.condition.ExprEvaluator;
import com.ftxeven.aircore.model.PlayerProfile;
import com.ftxeven.aircore.module.ModuleContext;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.ArgDef;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.ArgType;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.CommandDef;
import com.ftxeven.aircore.service.player.PlayerNames;
import com.ftxeven.aircore.core.message.MiniText;
import com.ftxeven.aircore.core.message.Placeholders;
import com.ftxeven.aircore.core.util.Scheduler;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// reads what a sender typed against a command's args, into the run: %arg_<name>%, plus _set for every arg,
// _ticks for DURATION and _realname/_uuid/_online/_count/_self for players
final class ArgParser {

    private static final Pattern DECIMAL = Pattern.compile("[+-]?(\\d+(\\.\\d+)?|\\.\\d+)");

    // everything but Read is a reason to stop
    sealed interface Result {

        record Read() implements Result {}

        // a required arg was left blank
        record TooFew() implements Result {}

        record NoPermission(String permission) implements Result {}

        // already final: the arg's own message, or the lang one for its type
        record Rejected(List<String> message,
                        Map<String, String> placeholders) implements Result {}
    }

    sealed interface Value {

        // every type that isn't a player, 'ticks' only for DURATION
        record Text(String text,
                    @Nullable Long ticks) implements Value {}

        // 'single' is null for a selector, or when the arg was not given
        record Players(PlayerNames.Name name,
                       List<UUID> ids,
                       @Nullable UUID single,
                       boolean online) implements Value {

            static final Players NONE = new Players(new PlayerNames.Name("", ""), List.of(), null, false);

            static Players group(String token,
                                 List<UUID> ids,
                                 boolean online) {
                return new Players(new PlayerNames.Name(token, token), ids, null, online);
            }
        }
    }

    // the text one arg is read from: what was typed, its default, or nothing
    private record Slot(ArgDef arg,
                        @Nullable String input,
                        boolean typed) {}

    private sealed interface Reading {}

    private sealed interface Settled extends Reading {}

    // value == null: the arg was not given
    private record Done(@Nullable Value value) implements Settled {}

    private record Refused(Result.Rejected why) implements Settled {}

    // blocks on the database, so it only runs off-thread
    private record Deferred(Supplier<Settled> lookup) implements Reading {}

    private final ModuleContext context;
    private final CommandMessages messages;
    private final DurationUnits durations;
    private final PlayerLookup lookup;

    ArgParser(ModuleContext context,
              CommandMessages messages,
              DurationUnits durations) {
        this.context = context;
        this.messages = messages;
        this.durations = durations;
        this.lookup = new PlayerLookup(context.services().profiles(), context.configs()::main);
    }

    // call on the sender's thread. A failed future means the database failed
    CompletableFuture<Result> parse(CommandDef def,
                                    SenderScope scope,
                                    String[] typed) {
        CommandSender sender = scope.sender();
        List<Slot> slots = new ArrayList<>(def.args().size());

        for (int i = 0; i < def.args().size(); i++) {
            ArgDef arg = def.args().get(i);
            String input = typedInput(arg, typed, i);

            if (input != null && arg.permission() != null && !sender.hasPermission(arg.permission())) {
                return done(new Result.NoPermission(arg.permission()));
            }

            if (input == null && arg.requiredFor(sender)) {
                return done(new Result.TooFew());
            }

            Slot slot = input != null ? new Slot(arg, input, true) : fallback(arg, scope);
            Selector selector = selectorOf(arg, slot.input());

            if (selector != null && !sender.hasPermission(def.selectorPermission(selector))) {
                return done(new Result.NoPermission(def.selectorPermission(selector)));
            }

            slots.add(slot);
        }

        List<Reading> readings = new ArrayList<>(slots.size());

        for (Slot slot : slots) {
            Reading reading = read(slot);

            if (reading instanceof Refused(Result.Rejected why)) {
                return done(why);
            }

            readings.add(reading);
        }

        return readings.stream().noneMatch(Deferred.class::isInstance)
                ? done(finish(slots, readings, scope))
                : CompletableFuture.supplyAsync(() -> finish(slots, readings, scope), Scheduler::runAsync);
    }

    // null when input isn't a valid value for arg. A DURATION default is a number of seconds, typed ones use units.
    // Players and worlds need the server, so they're not read here
    static @Nullable Value.Text readText(ArgDef arg,
                                         String input,
                                         DurationUnits durations,
                                         boolean fromDefault) {
        return switch (arg.type()) {
            case STRING -> input.indexOf(' ') < 0 && inRange(arg, input.length()) ? text(input) : null;
            case TEXT -> inRange(arg, input.length()) ? text(input) : null;
            case INTEGER -> readInteger(arg, input);
            case DOUBLE -> readDecimal(arg, input);
            case BOOLEAN -> switch (input.toLowerCase(Locale.ROOT)) {
                case "true", "yes", "on" -> text("true");
                case "false", "no", "off" -> text("false");
                default -> null;
            };
            case CHOICE -> arg.values().stream()
                    .filter(input::equalsIgnoreCase)
                    .findFirst()
                    .map(ArgParser::text)
                    .orElse(null);
            case DURATION -> readDuration(arg, input, durations, fromDefault);
            case ONLINE_PLAYER, DATABASE_PLAYER, WORLD -> null;
        };
    }

    // Reading

    private static @Nullable String typedInput(ArgDef arg,
                                               String[] typed,
                                               int index) {
        if (index >= typed.length) {
            return null;
        }

        String input = arg.type() == ArgType.TEXT
                ? String.join(" ", Arrays.asList(typed).subList(index, typed.length))
                : typed[index];

        return input.isBlank() ? null : input;
    }

    private static Slot fallback(ArgDef arg,
                                 SenderScope scope) {
        String value = arg.defaultValue() == null ? "" : scope.resolve(arg.defaultValue());

        return new Slot(arg, value.isBlank() ? null : value, false);
    }

    private @Nullable Selector selectorOf(ArgDef arg,
                                          @Nullable String input) {
        if (input == null || !arg.type().isPlayer()) {
            return null;
        }

        return arg.selectors().stream()
                .filter(selector -> context.targets().matches(selector, input))
                .findFirst()
                .orElse(null);
    }

    private Reading read(Slot slot) {
        ArgDef arg = slot.arg();
        String input = slot.input();

        if (input == null) {
            return new Done(null);
        }

        return switch (arg.type()) {
            case ONLINE_PLAYER, DATABASE_PLAYER -> player(arg, input);
            case WORLD -> {
                World world = Bukkit.getWorld(input);
                yield world != null ? new Done(new Value.Text(world.getName(), null)) : reject(arg, input);
            }
            default -> {
                Value.Text text = readText(arg, input, durations, !slot.typed());
                yield text != null ? new Done(text) : reject(arg, input);
            }
        };
    }

    private Reading player(ArgDef arg,
                           String input) {
        Selector selector = selectorOf(arg, input);

        if (selector == Selector.ALL) {
            List<UUID> everyone = Bukkit.getOnlinePlayers().stream()
                    .map(Player::getUniqueId)
                    .toList();

            return everyone.isEmpty()
                    ? new Refused(new Result.Rejected(messages.noPlayersOnline(), Map.of()))
                    : new Done(Value.Players.group(input, everyone, true));
        }

        if (selector == Selector.SERVER) {
            return new Deferred(() -> new Done(Value.Players.group(
                    input, List.copyOf(context.services().profiles().allUuids()), false)));
        }

        Player online = lookup.online(input).orElse(null);

        if (online != null) {
            UUID uuid = online.getUniqueId();

            return new Done(single(uuid, online.getName(), context.services().profiles().peek(uuid)));
        }

        if (arg.type() != ArgType.DATABASE_PLAYER) {
            return reject(arg, input);
        }

        return new Deferred(() -> lookup.find(input)
                .<Settled>map(known -> new Done(single(
                        known.uuid(), known.name(), context.services().profiles().find(known.uuid()))))
                .orElseGet(() -> reject(arg, input)));
    }

    private Value.Players single(UUID uuid,
                                 String name,
                                 Optional<PlayerProfile> profile) {
        PlayerNames.Name shown = profile
                .map(context.services().names()::of)
                .orElseGet(() -> new PlayerNames.Name(name, name));

        return new Value.Players(shown, List.of(uuid), uuid, Bukkit.getPlayer(uuid) != null);
    }

    private static Value.Text text(String value) {
        return new Value.Text(value, null);
    }

    private static @Nullable Value.Text readInteger(ArgDef arg,
                                                    String input) {
        try {
            int value = Integer.parseInt(input);

            return inRange(arg, value) ? text(String.valueOf(value)) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static @Nullable Value.Text readDecimal(ArgDef arg,
                                                    String input) {
        if (!DECIMAL.matcher(input).matches()) {
            return null;
        }

        BigDecimal value = new BigDecimal(input);
        double approximate = value.doubleValue();

        return Double.isFinite(approximate) && inRange(arg, approximate)
                ? text(value.stripTrailingZeros().toPlainString())
                : null;
    }

    private static @Nullable Value.Text readDuration(ArgDef arg,
                                                     String input,
                                                     DurationUnits durations,
                                                     boolean fromDefault) {
        long ticks;

        if (fromDefault) {
            if (!DECIMAL.matcher(input).matches()) {
                return null;
            }

            ticks = Math.round(Double.parseDouble(input) * DurationUnits.TICKS_PER_SECOND);
        } else {
            OptionalLong parsed = durations.parse(input, "");

            if (parsed.isEmpty()) {
                return null;
            }

            ticks = parsed.getAsLong();
        }

        // min and max are checked on the exact time, before it is rounded up to whole seconds
        if (ticks < 0 || !inRange(arg, (double) ticks / DurationUnits.TICKS_PER_SECOND)) {
            return null;
        }

        return new Value.Text(String.valueOf(Math.ceilDiv(ticks, DurationUnits.TICKS_PER_SECOND)), ticks);
    }

    private static boolean inRange(ArgDef arg,
                                   double value) {
        return (arg.min() == null || value >= arg.min())
                && (arg.max() == null || value <= arg.max());
    }

    private Refused reject(ArgDef arg,
                           String input) {
        String shown = MiniText.mini().escapeTags(input);
        Map<String, String> placeholders = new LinkedHashMap<>();

        placeholders.put("input", shown);
        placeholders.put("value", shown);
        placeholders.put("player", shown);
        placeholders.put("world", shown);
        placeholders.put("param", arg.name());
        placeholders.put("min", number(arg.min()));
        placeholders.put("max", number(arg.max()));

        return new Refused(new Result.Rejected(messages.argError(arg), placeholders));
    }

    private static String number(@Nullable Double value) {
        return value == null ? "" : ExprEvaluator.formatNumber(value);
    }

    // Writing

    // runs the lookups, then writes every arg into the run
    private Result finish(List<Slot> slots,
                          List<Reading> readings,
                          SenderScope scope) {
        List<Value> values = new ArrayList<>(readings.size());

        for (Reading reading : readings) {
            Settled settled = reading instanceof Deferred later ? later.lookup().get() : (Settled) reading;

            switch (settled) {
                case Refused refused -> {
                    return refused.why();
                }
                case Done done -> values.add(done.value());
            }
        }

        for (int i = 0; i < slots.size(); i++) {
            write(scope, slots.get(i), values.get(i));
        }

        scope.extras(new ArgPlaceholders(scope));

        return new Result.Read();
    }

    private static void write(SenderScope scope,
                              Slot slot,
                              @Nullable Value value) {
        ArgDef arg = slot.arg();
        String key = "arg_" + arg.name();
        Value written = value == null && arg.type().isPlayer() ? Value.Players.NONE : value;

        scope.put(key + "_set", String.valueOf(slot.typed()));

        switch (written) {
            case null -> {
                scope.put(key, "");

                if (arg.type() == ArgType.DURATION) {
                    scope.put(key + "_ticks", "");
                }
            }
            case Value.Text text -> {
                if (arg.type().isText()) {
                    scope.putTyped(key, text.text());
                } else {
                    scope.put(key, text.text());
                }

                if (text.ticks() != null) {
                    scope.put(key + "_ticks", String.valueOf(text.ticks()));
                }
            }
            case Value.Players players -> {
                UUID single = players.single();
                boolean self = scope.sender() instanceof Player viewer && viewer.getUniqueId().equals(single);

                scope.put(values -> players.name().writeTo(values, key))
                        .put(key + "_uuid", single != null ? single.toString() : "")
                        .put(key + "_online", String.valueOf(players.online()))
                        .put(key + "_count", String.valueOf(players.ids().size()))
                        .put(key + "_self", String.valueOf(self))
                        .members(arg.name(), players.ids());
            }
        }
    }

    private static CompletableFuture<Result> done(Result result) {
        return CompletableFuture.completedFuture(result);
    }

    // %arg_<name>:<papi>%, a PlaceholderAPI placeholder read for the one player an arg matched
    private record ArgPlaceholders(SenderScope scope) implements SenderScope.Extras {

        private static final String TOKEN = "arg_([^%:\\s]+):([^%]*)";
        private static final Pattern KEY = Pattern.compile(TOKEN);
        private static final Pattern WRITTEN = Pattern.compile("%" + TOKEN + "%");

        @Override
        public String expand(String text) {
            return WRITTEN.matcher(text).replaceAll(match ->
                    Matcher.quoteReplacement(read(match.group(1), match.group(2))));
        }

        @Override
        public @Nullable String placeholder(String key) {
            Matcher match = KEY.matcher(key);

            return match.matches() ? read(match.group(1), match.group(2)) : null;
        }

        // empty unless the arg matched exactly one player
        private String read(String arg,
                            String placeholder) {
            List<UUID> ids = scope.members(arg);

            if (ids.size() != 1) {
                return "";
            }

            UUID uuid = ids.getFirst();
            Player online = Bukkit.getPlayer(uuid);

            return Placeholders.papi(online != null ? online : Bukkit.getOfflinePlayer(uuid), "%" + placeholder + "%");
        }
    }
}