package com.ftxeven.aircore.module.commands;

import com.ftxeven.aircore.command.player.PlayerTargetResolver;
import com.ftxeven.aircore.command.player.Selectors;
import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.core.command.DurationUnits;
import com.ftxeven.aircore.core.condition.ExprEvaluator;
import com.ftxeven.aircore.model.PlayerProfile;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.ArgDef;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.ArgType;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.CommandDef;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.SelectorKind;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.service.PlayerService;
import com.ftxeven.aircore.util.MiniText;
import com.ftxeven.aircore.util.Placeholders;
import com.ftxeven.aircore.util.Scheduler;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import java.util.regex.Pattern;

// Reads what a sender typed against a command's args. What needs the sender's own thread (permissions, placeholder
// defaults) is settled first, then the rest runs inline or, when it needs the database, off-thread
final class ArgParser {

    private static final Pattern DECIMAL = Pattern.compile("[+-]?(\\d+(\\.\\d+)?|\\.\\d+)");
    private static final Done UNSET = new Done(null);

    // everything but Parsed is a reason to stop; the executor turns it into a message
    sealed interface Result {

        // placeholders: every %arg_*% value for messages (typed text has its tags escaped)
        // raw: the same values untouched, for commands and conditions
        // members: who each player arg matched, for 'each'
        record Parsed(Map<String, String> placeholders,
                      Map<String, String> raw,
                      Map<String, List<UUID>> members) implements Result {

            public Parsed {
                placeholders = Map.copyOf(placeholders);
                raw = Map.copyOf(raw);
                members = Map.copyOf(members);
            }

            // empty for an arg that isn't a player arg, or wasn't given
            List<UUID> players(String arg) {
                return members.getOrDefault(arg.toLowerCase(Locale.ROOT), List.of());
            }
        }

        record TooFew() implements Result {}

        record TooMany() implements Result {}

        record NoPermission(String permission) implements Result {}

        // already final: the arg's own message, or the lang default for its type
        record Rejected(List<String> message,
                        Map<String, String> placeholders) implements Result {}
    }

    sealed interface Value {

        // text covers every type that isn't a player; ticks only for DURATION
        record Text(String text,
                    @Nullable Long ticks) implements Value {}

        record Single(PlayerTargetResolver.Target target) implements Value {}

        // an ALL or SERVER match
        record Group(String token,
                     List<UUID> uuids,
                     boolean online) implements Value {}
    }

    // the text one arg is read from: what was typed, its default, or nothing
    private record Slot(ArgDef arg,
                        @Nullable String input,
                        boolean fromDefault) {

        boolean typed() {
            return input != null && !fromDefault;
        }
    }

    private sealed interface Outcome {}

    private sealed interface Settled extends Outcome {}

    // value == null: the arg was not given
    private record Done(@Nullable Value value) implements Settled {}

    private record Rejection(Result.Rejected result) implements Settled {}

    // blocks on the database, so it only runs off-thread
    private record Deferred(Supplier<Settled> lookup) implements Outcome {}

    private final ConfigManager configs;
    private final PlayerService players;
    private final PlayerTargetResolver resolver;
    private final Selectors selectors;
    private final DurationUnits durations;

    ArgParser(ConfigManager configs,
              PlayerService players,
              PlayerTargetResolver resolver,
              Selectors selectors,
              DurationUnits durations) {
        this.configs = configs;
        this.players = players;
        this.resolver = resolver;
        this.selectors = selectors;
        this.durations = durations;
    }

    // call on the sender's thread and continue with Scheduler.continueOn. 'placeholders' is what the sender's defaults
    // can use (%player%, %player_realname%...). A failed future means the database failed
    CompletableFuture<Result> parse(CommandDef def,
                                    CommandSender sender,
                                    String[] typed,
                                    Map<String, String> placeholders) {
        List<ArgDef> defs = def.args();

        if (typed.length < minArgs(defs, sender)) {
            return done(new Result.TooFew());
        }

        if (typed.length > defs.size() && !endsWithText(defs) && configs.main().general().strictArgs()) {
            return done(new Result.TooMany());
        }

        List<Slot> slots = new ArrayList<>(defs.size());

        for (int i = 0; i < defs.size(); i++) {
            ArgDef arg = defs.get(i);
            String input = typedInput(arg, typed, i);

            if (input != null && arg.permission() != null && !sender.hasPermission(arg.permission())) {
                return done(new Result.NoPermission(arg.permission()));
            }

            if (input == null && required(arg, sender)) {
                return done(new Result.TooFew());
            }

            Slot slot = input != null
                    ? new Slot(arg, input, false)
                    : defaultSlot(arg, sender, placeholders);
            Result denied = selectorAccess(def, slot, sender);

            if (denied != null) {
                return done(denied);
            }

            slots.add(slot);
        }

        List<Outcome> outcomes = new ArrayList<>(slots.size());
        boolean deferred = false;

        for (Slot slot : slots) {
            Outcome outcome = resolve(slot);

            if (outcome instanceof Rejection rejection) {
                return done(rejection.result());
            }

            deferred |= outcome instanceof Deferred;
            outcomes.add(outcome);
        }

        if (!deferred) {
            return done(settle(slots, outcomes, sender));
        }

        CompletableFuture<Result> future = new CompletableFuture<>();

        Scheduler.runAsync(() -> {
            try {
                future.complete(settle(slots, outcomes, sender));
            } catch (RuntimeException e) {
                future.completeExceptionally(e);
            }
        });

        return future;
    }

    // Arity

    // the console has no placeholders, so it has to type an arg whose default is one
    private static boolean required(ArgDef arg,
                                    CommandSender sender) {
        if (!arg.optional()) {
            return true;
        }

        return arg.defaultValue() != null
                && !(sender instanceof Player)
                && arg.defaultValue().indexOf('%') >= 0;
    }

    private static int minArgs(List<ArgDef> defs,
                               CommandSender sender) {
        for (int i = defs.size() - 1; i >= 0; i--) {
            if (required(defs.get(i), sender)) {
                return i + 1;
            }
        }

        return 0;
    }

    private static boolean endsWithText(List<ArgDef> defs) {
        return !defs.isEmpty() && defs.getLast().type() == ArgType.TEXT;
    }

    // TEXT takes the rest of the line; null when nothing (or only blanks) was typed for the arg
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

    private static Slot defaultSlot(ArgDef arg,
                                    CommandSender sender,
                                    Map<String, String> placeholders) {
        String fallback = arg.defaultValue() == null
                ? ""
                : Placeholders.apply(sender, arg.defaultValue(), placeholders);

        return fallback.isBlank()
                ? new Slot(arg, null, false)
                : new Slot(arg, fallback, true);
    }

    // Selectors

    private @Nullable SelectorKind selectorOf(ArgDef arg,
                                              String input) {
        if (!arg.type().isPlayer()) {
            return null;
        }

        for (SelectorKind kind : arg.selectors()) {
            if (selectors.matches(kind.key(), input)) {
                return kind;
            }
        }

        return null;
    }

    private @Nullable Result selectorAccess(CommandDef def,
                                            Slot slot,
                                            CommandSender sender) {
        if (slot.input() == null) {
            return null;
        }

        SelectorKind selector = selectorOf(slot.arg(), slot.input());

        if (selector == null) {
            return null;
        }

        String permission = selector == SelectorKind.ALL
                ? Permissions.Command.all(def.path())
                : Permissions.Command.server(def.path());

        return sender.hasPermission(permission)
                ? null
                : new Result.NoPermission(permission);
    }

    // Resolving

    private Outcome resolve(Slot slot) {
        ArgDef arg = slot.arg();
        String input = slot.input();

        if (input == null) {
            return UNSET;
        }

        return switch (arg.type()) {
            case ONLINE_PLAYER, DATABASE_PLAYER -> player(arg, input);
            case WORLD -> world(arg, input);
            default -> {
                Value.Text text = readText(arg, input, durations, slot.fromDefault());

                yield text != null ? new Done(text) : reject(arg, input);
            }
        };
    }

    private Outcome player(ArgDef arg,
                           String input) {
        SelectorKind selector = selectorOf(arg, input);

        if (selector == SelectorKind.ALL) {
            List<UUID> everyone = Bukkit.getOnlinePlayers().stream()
                    .map(Player::getUniqueId)
                    .toList();

            return everyone.isEmpty()
                    ? new Rejection(new Result.Rejected(configs.lang().get("errors.access.no-players-online"), Map.of()))
                    : new Done(new Value.Group(input, everyone, true));
        }

        if (selector == SelectorKind.SERVER) {
            return new Deferred(() -> new Done(new Value.Group(input, List.copyOf(players.allUuids()), false)));
        }

        Optional<PlayerTargetResolver.Target> online = resolver.online(input);

        if (online.isPresent()) {
            return new Done(new Value.Single(online.get()));
        }

        if (arg.type() != ArgType.DATABASE_PLAYER) {
            return reject(arg, input);
        }

        return new Deferred(() -> resolver.offline(input)
                .<Settled>map(target -> new Done(new Value.Single(target)))
                .orElseGet(() -> reject(arg, input)));
    }

    private Outcome world(ArgDef arg,
                          String input) {
        World world = Bukkit.getWorld(input);

        return world != null
                ? new Done(new Value.Text(world.getName(), null))
                : reject(arg, input);
    }

    // Typed values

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

    // Rejections

    private Rejection reject(ArgDef arg,
                             String input) {
        List<String> message = arg.message() != null
                ? arg.message()
                : configs.lang().get(defaultKey(arg.type()));
        String shown = MiniText.mini().escapeTags(input);
        Map<String, String> placeholders = new LinkedHashMap<>();

        placeholders.put("input", shown);
        placeholders.put("value", shown);
        placeholders.put("player", shown);
        placeholders.put("world", shown);
        placeholders.put("param", arg.name());
        placeholders.put("min", number(arg.min()));
        placeholders.put("max", number(arg.max()));

        return new Rejection(new Result.Rejected(message, placeholders));
    }

    private static String defaultKey(ArgType type) {
        return switch (type) {
            case INTEGER, DOUBLE -> "errors.general.invalid-amount";
            case ONLINE_PLAYER -> "errors.access.player-not-found";
            case DATABASE_PLAYER -> "errors.access.player-never-joined";
            case WORLD -> "errors.general.world-not-found";
            case STRING, TEXT, BOOLEAN, CHOICE, DURATION -> "errors.access.invalid-param-value";
        };
    }

    private static String number(@Nullable Double value) {
        return value == null ? "" : ExprEvaluator.formatNumber(value);
    }

    // Result

    private Result settle(List<Slot> slots,
                          List<Outcome> outcomes,
                          CommandSender sender) {
        List<Value> values = new ArrayList<>(outcomes.size());

        for (Outcome outcome : outcomes) {
            Settled settled = switch (outcome) {
                case Settled ready -> ready;
                case Deferred pending -> pending.lookup().get();
            };

            switch (settled) {
                case Rejection rejection -> {
                    return rejection.result();
                }
                case Done done -> values.add(done.value());
            }
        }

        return bind(slots, values, sender);
    }

    // %arg_<name>%, plus _set for every arg, _ticks for DURATION and _realname/_uuid/_online/_count/_self for players
    private Result.Parsed bind(List<Slot> slots,
                               List<Value> values,
                               CommandSender sender) {
        Map<String, String> shown = new LinkedHashMap<>();
        Map<String, String> raw = new LinkedHashMap<>();
        Map<String, List<UUID>> members = new HashMap<>();
        BiConsumer<String, String> both = (key, value) -> {
            shown.put(key, value);
            raw.put(key, value);
        };

        for (int i = 0; i < slots.size(); i++) {
            Slot slot = slots.get(i);
            ArgDef arg = slot.arg();
            String key = "arg_" + arg.name();

            both.accept(key + "_set", String.valueOf(slot.typed()));

            switch (values.get(i)) {
                case null -> {
                    if (arg.type().isPlayer()) {
                        names(shown, raw, key, "", "");
                        playerFields(both, key, "", false, 0, false);
                    } else {
                        both.accept(key, "");
                    }

                    if (arg.type() == ArgType.DURATION) {
                        both.accept(key + "_ticks", "");
                    }
                }
                case Value.Text text -> {
                    raw.put(key, text.text());
                    shown.put(key, arg.type().isText() ? MiniText.mini().escapeTags(text.text()) : text.text());

                    if (text.ticks() != null) {
                        both.accept(key + "_ticks", String.valueOf(text.ticks()));
                    }
                }
                case Value.Single single -> {
                    PlayerProfile profile = single.target().profile();
                    UUID uuid = single.target().uuid();

                    names(shown, raw, key, players.displayName(profile), profile.name());
                    playerFields(
                            both,
                            key,
                            uuid.toString(),
                            Bukkit.getPlayer(uuid) != null,
                            1,
                            sender instanceof Player player && player.getUniqueId().equals(uuid));
                    members.put(arg.name().toLowerCase(Locale.ROOT), List.of(uuid));
                }
                case Value.Group group -> {
                    names(shown, raw, key, group.token(), group.token());
                    playerFields(both, key, "", group.online(), group.uuids().size(), false);
                    members.put(arg.name().toLowerCase(Locale.ROOT), group.uuids());
                }
            }
        }

        return new Result.Parsed(shown, raw, members);
    }

    // %arg_<name>% and %arg_<name>_realname%, in both maps
    private void names(Map<String, String> shown,
                       Map<String, String> raw,
                       String key,
                       String display,
                       String realName) {
        players.formatDisplayName(shown, key, display, realName);
        players.formatDisplayName(raw, key, display, realName);
    }

    private static void playerFields(BiConsumer<String, String> out,
                                     String key,
                                     String uuid,
                                     boolean online,
                                     int count,
                                     boolean self) {
        out.accept(key + "_uuid", uuid);
        out.accept(key + "_online", String.valueOf(online));
        out.accept(key + "_count", String.valueOf(count));
        out.accept(key + "_self", String.valueOf(self));
    }

    private static CompletableFuture<Result> done(Result result) {
        return CompletableFuture.completedFuture(result);
    }
}