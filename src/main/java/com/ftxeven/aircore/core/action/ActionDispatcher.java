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
import java.util.function.Function;
import java.util.logging.Level;

// Runs "[key] args" lines against a registry. Besides looking handlers up, it owns the two keys that are about
// running itself rather than doing something: [requirement] stops the list, [delay] defers one line
public final class ActionDispatcher<C extends ActionContext> {

    private static final String CONFIRM_PREFIX = "confirm:";

    private final ActionRegistry<C> registry;
    private final ActionParser parser;
    private final ConditionEvaluator conditions;
    private final FlagGate flags;

    public ActionDispatcher(ActionRegistry<C> registry, ActionParser parser, ConditionEvaluator conditions, FlagGate flags) {
        this.registry = registry;
        this.parser = parser;
        this.conditions = conditions;
        this.flags = flags;
    }

    public void run(List<String> lines, C context) {
        Function<String, String> snapshot = snapshot(context);
        List<Optional<String>> gates = new ArrayList<>(lines.size());
        for (String raw : lines) {
            gates.add(flags.apply(raw, snapshot));
        }
        for (Optional<String> gated : gates) {
            if (!runOne(gated, context)) {
                return;
            }
        }
    }

    private boolean runOne(Optional<String> gated, C context) {
        if (gated.isEmpty()) {
            return true;
        }

        ActionParser.ParsedAction parsed = parser.parse(gated.get());
        if (!parsed.isValid()) {
            return true;
        }

        if (parsed.key().equals("requirement")) {
            return conditions.evaluate(parsed.args(), context.placeholderResolver());
        }
        if (parsed.key().equals("delay")) {
            dispatchDelayed(parsed.args(), context);
            return true;
        }

        ActionRegistry.Handler<? super C> handler = resolveHandler(parsed.key());
        if (handler == null) {
            context.logger().warning("Unknown action '[" + parsed.key() + "]' on " + context.origin());
            return true;
        }

        try {
            handler.execute(context, parsed.args());
        } catch (Exception e) {
            context.logger().log(Level.WARNING, "Action '[" + parsed.key() + "]' failed on " + context.origin(), e);
        }
        return true;
    }

    private @Nullable ActionRegistry.Handler<? super C> resolveHandler(String key) {
        return key.startsWith(CONFIRM_PREFIX) ? registry.confirmGate(key.substring(CONFIRM_PREFIX.length())) : registry.get(key);
    }

    private void dispatchDelayed(String args, C context) {
        int space = args.indexOf(' ');
        if (space < 0) {
            context.logger().warning("Malformed [delay] action on " + context.origin() + " - expected 'time [action]'");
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

        Scheduler.runTargetAwareLater(context.sender(), () -> {
            runOne(flags.apply(wrapped, snapshot(context)), context);
            context.afterDeferred();
        }, ticks);
    }

    private static Function<String, String> snapshot(ActionContext context) {
        Function<String, String> resolver = context.flagResolver();
        Map<String, String> cache = new HashMap<>();
        return key -> cache.computeIfAbsent(key, k -> resolver.apply(context.resolve(k)));
    }
}