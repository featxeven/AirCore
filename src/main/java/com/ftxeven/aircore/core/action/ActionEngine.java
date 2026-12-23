package com.ftxeven.aircore.core.action;

import com.ftxeven.aircore.core.condition.ConditionEvaluator;
import com.ftxeven.aircore.core.gui.render.Lines;
import com.ftxeven.aircore.util.Scheduler;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;

// every '[key]' there is for one kind of run, and how lines of them run: flags decide which lines apply,
// [requirement] can stop the rest, [delay] runs a line later, and an awaited action holds up the lines after it
public final class ActionEngine<C extends ActionScope> {

    private static final String REQUIREMENT = "requirement";
    private static final String DELAY = "delay";
    private static final Pattern TICKS = Pattern.compile("-?\\d{1,18}");
    private static final CompletableFuture<Boolean> PROCEED = CompletableFuture.completedFuture(true);
    private static final CompletableFuture<Boolean> STOP = CompletableFuture.completedFuture(false);
    private static final Line INVALID = new Line("", "");

    private final Map<String, ActionHandler<? super C>> actions = new ConcurrentHashMap<>();
    private final Map<String, Line> parsed = new ConcurrentHashMap<>();
    private final ConditionEvaluator conditions;
    private final Logger logger;

    public ActionEngine(ConditionEvaluator conditions,
                        Logger logger) {
        this.conditions = conditions;
        this.logger = logger;
    }

    // Registration

    public void register(String key,
                         ActionHandler<? super C> action) {
        actions.put(key, action);
    }

    public @Nullable ActionHandler<? super C> resolve(String key) {
        return actions.get(key);
    }

    public boolean knows(String key) {
        return key.equals(REQUIREMENT) || key.equals(DELAY) || actions.containsKey(key);
    }

    // Running

    // 'lines' in order. A failed one is logged and the rest still run. Completes on the sender's thread
    public CompletableFuture<Void> run(List<String> lines,
                                       C context) {
        Function<String, String> flags = snapshot(context);
        List<String> applied = lines.stream()
                .map(line -> Lines.apply(line, flags))
                .flatMap(Optional::stream)
                .toList();
        CompletableFuture<Void> done = new CompletableFuture<>();

        runFrom(applied, 0, context, done);
        return done;
    }

    // one line, for a caller that walks its own structure. Completes on the sender's thread, with false when what
    // follows is to be skipped, and fails when the action does
    public CompletableFuture<Boolean> step(String line,
                                           C context) {
        CompletableFuture<Boolean> step = Lines.apply(line, snapshot(context))
                .map(applied -> perform(applied, context))
                .orElse(PROCEED);

        if (step.isDone()) {
            return step;
        }

        CompletableFuture<Boolean> back = new CompletableFuture<>();

        Scheduler.continueOn(context.sender(), step, (proceed, error) -> {
            if (error != null) {
                back.completeExceptionally(error);
            } else {
                back.complete(proceed);
            }
        });

        return back;
    }

    // Internals

    private void runFrom(List<String> lines,
                         int from,
                         C context,
                         CompletableFuture<Void> done) {
        for (int i = from; i < lines.size(); i++) {
            String line = lines.get(i);
            CompletableFuture<Boolean> step = perform(line, context).exceptionally(failure -> {
                logger.log(Level.WARNING, "Action '" + line + "' failed on " + context.origin(), failure);
                return true;
            });

            if (!step.isDone()) {
                int next = i + 1;

                Scheduler.continueOn(context.sender(), step, (proceed, error) -> {
                    if (Boolean.FALSE.equals(proceed)) {
                        done.complete(null);
                    } else {
                        runFrom(lines, next, context, done);
                    }
                });
                return;
            }

            if (!step.join()) {
                break;
            }
        }

        done.complete(null);
    }

    private CompletableFuture<Boolean> perform(String raw,
                                               C context) {
        Line line = parsed.computeIfAbsent(raw, this::parse);

        return switch (line.key()) {
            case "" -> PROCEED;
            case REQUIREMENT ->
                    conditions.evaluate(line.args(), context.placeholderResolver()) ? PROCEED : STOP;
            case DELAY -> {
                delay(line.args(), context);
                yield PROCEED;
            }
            default -> invoke(line, context);
        };
    }

    private CompletableFuture<Boolean> invoke(Line line,
                                              C context) {
        ActionHandler<? super C> action = actions.get(line.key());

        if (action == null) {
            logger.warning("Unknown action '[" + line.key() + "]' on " + context.origin());
            return PROCEED;
        }

        try {
            return action.start(context, line.args()).thenApply(ignored -> true);
        } catch (Exception e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    private Line parse(String raw) {
        Line line = Line.read(raw);

        if (line == null) {
            logger.warning("Malformed action '" + raw + "' - expected it to start with '[key]'");
            return INVALID;
        }

        return line;
    }

    // [delay] ticks [action]
    private void delay(String args,
                       C context) {
        int space = args.indexOf(' ');
        String ticks = space < 0 ? "" : args.substring(0, space);

        if (!TICKS.matcher(ticks).matches()) {
            logger.warning("Malformed [delay] action on " + context.origin() + " - expected 'ticks [action]'");
            return;
        }

        List<String> later = List.of(args.substring(space + 1).trim());
        Runnable task = () -> run(later, context).thenRun(context::onSettled);
        long wait = Math.max(1, Long.parseLong(ticks));

        if (context.sender() instanceof Player player) {
            Scheduler.runEntityLater(player, task, wait);
        } else {
            Scheduler.runGlobalLater(task, wait);
        }
    }

    // each flag is asked once per run
    private Function<String, String> snapshot(C context) {
        Function<String, String> resolver = context.flagResolver();
        Map<String, String> cache = new HashMap<>();

        return key -> cache.computeIfAbsent(key, k -> resolver.apply(context.resolve(k)));
    }

    // Types

    public record Line(String key,
                       String args) {

        // the action a line ends up running, behind its flags and '[delay] N'. For checking a file as it loads
        public static @Nullable Line target(String raw) {
            String rest = raw.strip();

            while (rest.startsWith("=") || rest.startsWith("!=")) {
                int space = rest.indexOf(' ');

                if (space < 0) {
                    return null;
                }

                rest = rest.substring(space + 1).stripLeading();
            }

            Line line = read(rest);

            if (line == null || !line.key().equals(DELAY)) {
                return line;
            }

            int space = line.args().indexOf(' ');

            return space < 0 ? null : target(line.args().substring(space + 1));
        }

        // null when it isn't '[key] ...'
        private static @Nullable Line read(String raw) {
            String trimmed = raw.trim();
            int close = trimmed.startsWith("[") ? trimmed.indexOf(']') : -1;

            return close < 0
                    ? null
                    : new Line(
                    trimmed.substring(1, close).trim().toLowerCase(Locale.ROOT),
                    trimmed.substring(close + 1).trim());
        }
    }
}