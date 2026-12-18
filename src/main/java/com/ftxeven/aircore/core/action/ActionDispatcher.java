package com.ftxeven.aircore.core.action;

import com.ftxeven.aircore.core.condition.ConditionEvaluator;
import com.ftxeven.aircore.core.condition.FlagGate;
import com.ftxeven.aircore.util.Scheduler;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.logging.Level;

public final class ActionDispatcher<C extends ActionContext> {

    private static final String CONFIRM_PREFIX = "confirm:";
    private static final CompletableFuture<Boolean> PROCEED = CompletableFuture.completedFuture(true);
    private static final CompletableFuture<Boolean> STOP = CompletableFuture.completedFuture(false);

    private final ActionRegistry<C> registry;
    private final ActionParser parser;
    private final ConditionEvaluator conditions;
    private final FlagGate flags;

    public ActionDispatcher(ActionRegistry<C> registry,
                            ActionParser parser,
                            ConditionEvaluator conditions,
                            FlagGate flags) {
        this.registry = registry;
        this.parser = parser;
        this.conditions = conditions;
        this.flags = flags;
    }

    // Completes once every line has run (waiting for the ones that take a while): with false when a [requirement]
    // stopped the list, true otherwise. Callers that don't care can ignore the future
    public CompletableFuture<Boolean> run(List<String> lines,
                                          C context) {
        Function<String, String> snapshot = snapshot(context);
        List<Optional<String>> gates = new ArrayList<>(lines.size());

        for (String raw : lines) {
            gates.add(flags.apply(raw, snapshot));
        }

        CompletableFuture<Boolean> finished = new CompletableFuture<>();

        runFrom(gates, 0, context, false, finished);

        return finished;
    }

    private void runFrom(List<Optional<String>> gated,
                         int from,
                         C context,
                         boolean resumed,
                         CompletableFuture<Boolean> finished) {
        boolean completed = true;

        for (int i = from; i < gated.size(); i++) {
            CompletableFuture<Boolean> step = runOne(gated.get(i), context);

            if (!step.isDone()) {
                int next = i + 1;

                Scheduler.continueOn(
                        context.sender(),
                        step,
                        (proceeded, error) -> runFrom(gated, next, context, true, finished)
                );
                return;
            }

            if (!step.join()) {
                completed = false;
                break;
            }
        }

        if (resumed) {
            context.afterDeferred();
        }

        finished.complete(completed);
    }

    private CompletableFuture<Boolean> runOne(Optional<String> gated,
                                              C context) {
        if (gated.isEmpty()) {
            return PROCEED;
        }

        ActionParser.ParsedAction parsed = parser.parse(gated.get());

        if (!parsed.isValid()) {
            return PROCEED;
        }

        if (parsed.key().equals("requirement")) {
            return conditions.evaluate(parsed.args(), context.placeholderResolver()) ? PROCEED : STOP;
        }

        if (parsed.key().equals("delay")) {
            dispatchDelayed(parsed.args(), context);
            return PROCEED;
        }

        ActionRegistry.Handler<? super C> handler = resolveHandler(parsed.key());

        if (handler == null) {
            context.logger().warning("Unknown action '[" + parsed.key() + "]' on " + context.origin());
            return PROCEED;
        }

        try {
            return handler.start(context, parsed.args()).handle((ignored, failure) -> {
                if (failure != null) {
                    warnFailed(context, parsed.key(), failure);
                }

                return true;
            });
        } catch (Exception e) {
            warnFailed(context, parsed.key(), e);
            return PROCEED;
        }
    }

    private void warnFailed(C context,
                            String key,
                            Throwable failure) {
        context.logger().log(Level.WARNING, "Action '[" + key + "]' failed on " + context.origin(), failure);
    }

    private @Nullable ActionRegistry.Handler<? super C> resolveHandler(String key) {
        return key.startsWith(CONFIRM_PREFIX)
                ? registry.confirmGate(key.substring(CONFIRM_PREFIX.length()))
                : registry.get(key);
    }

    private void dispatchDelayed(String args,
                                 C context) {
        int space = args.indexOf(' ');

        if (space < 0) {
            context.logger().warning("Malformed [delay] action on " + context.origin()
                    + " - expected 'time [action]'");
            return;
        }

        long ticks;

        try {
            double amount = Double.parseDouble(args.substring(0, space).trim());
            ticks = Math.max(1, Math.round(amount * context.ticksPerUnit()));
        } catch (NumberFormatException e) {
            context.logger().warning("Invalid delay '" + args.substring(0, space) + "' on " + context.origin());
            return;
        }

        String wrapped = args.substring(space + 1).trim();

        Scheduler.runTargetAwareLater(
                context.sender(),
                () -> Scheduler.continueOn(
                        context.sender(),
                        runOne(flags.apply(wrapped, snapshot(context)), context),
                        (proceeded, error) -> context.afterDeferred()
                ),
                ticks
        );
    }

    private static Function<String, String> snapshot(ActionContext context) {
        Function<String, String> resolver = context.flagResolver();
        Map<String, String> cache = new HashMap<>();

        return key -> cache.computeIfAbsent(key, k -> resolver.apply(context.resolve(k)));
    }
}