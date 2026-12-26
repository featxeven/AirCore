package com.ftxeven.aircore.module.placeholders;

import com.ftxeven.aircore.core.cache.BoundedCache;
import com.ftxeven.aircore.core.condition.Condition;
import com.ftxeven.aircore.core.condition.ConditionParser;
import com.ftxeven.aircore.core.condition.ExprEvaluator;
import com.ftxeven.aircore.module.ModuleContext;
import com.ftxeven.aircore.module.PluginModule;
import com.ftxeven.aircore.module.placeholders.PlaceholdersConfig.Arg;
import com.ftxeven.aircore.module.placeholders.PlaceholdersConfig.Bar;
import com.ftxeven.aircore.module.placeholders.PlaceholdersConfig.Calc;
import com.ftxeven.aircore.module.placeholders.PlaceholdersConfig.Choice;
import com.ftxeven.aircore.module.placeholders.PlaceholdersConfig.Entry;
import com.ftxeven.aircore.module.placeholders.PlaceholdersConfig.Option;
import com.ftxeven.aircore.module.placeholders.PlaceholdersConfig.Output;
import com.ftxeven.aircore.module.placeholders.PlaceholdersConfig.Placeholder;
import com.ftxeven.aircore.core.message.Placeholders;
import com.ftxeven.aircore.core.util.WeightedRandom;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.UnaryOperator;

// the placeholders written in modules/placeholders
public final class PlaceholdersModule implements PluginModule {

    private static final int MAX_RESULTS = 4096;
    private static final int MAX_EXPRESSIONS = 512;

    private record Cached(String value,
                          long expiresAt) {}

    private final ModuleContext context;
    private final PlaceholdersConfig config;
    private final BoundedCache<String, Optional<Condition.Expr>> expressions = new BoundedCache<>(MAX_EXPRESSIONS);
    private final Map<String, Cached> results =
            Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Cached> eldest) {
                    return size() > MAX_RESULTS;
                }
            });

    public PlaceholdersModule(ModuleContext context) {
        this.context = context;
        this.config = context.configs().placeholders();
    }

    @Override
    public void reload() {
        results.clear();
        expressions.clear();
    }

    // '<name>' or '<name>_<arg>_<arg>', null when no placeholder goes by it
    public @Nullable String resolve(CommandSender viewer,
                                    String params) {
        // the longest name wins, as names may hold underscores
        String name = config.placeholders().keySet().stream()
                .filter(key -> params.equals(key) || params.startsWith(key + "_"))
                .max(Comparator.comparingInt(String::length))
                .orElse(null);

        if (name == null) {
            return null;
        }

        Placeholder placeholder = config.placeholders().get(name);
        Map<String, String> args = args(
                placeholder.args(), params.substring(Math.min(params.length(), name.length() + 1)));

        if (placeholder.cache() <= 0) {
            return evaluate(viewer, placeholder, args);
        }

        String key = (viewer instanceof Player player ? player.getUniqueId() : "$console") + ":" + name + ":" + args;
        long now = System.currentTimeMillis();
        Cached cached = results.get(key);

        if (cached == null || now >= cached.expiresAt()) {
            cached = new Cached(evaluate(viewer, placeholder, args), now + placeholder.cache() * 1000L);
            results.put(key, cached);
        }

        return cached.value();
    }

    // Internals

    // the first entry whose conditions pass
    private String evaluate(CommandSender viewer,
                            Placeholder placeholder,
                            Map<String, String> args) {
        Function<String, String> resolver = Placeholders.resolver(viewer, Map.of());

        for (Entry entry : placeholder.entries()) {
            if (!context.conditions().evaluate(fill(entry.conditions(), args), resolver)) {
                continue;
            }

            String value = switch (entry.value()) {
                case Output output -> substitute(viewer, output.text(), args);
                case Calc calc -> calculate(fill(calc.expression(), args), resolver);
                case Bar bar -> bar.render(
                        number(viewer, bar.current(), args),
                        number(viewer, bar.max(), args));
                case Choice choice -> choose(viewer, choice.options(), args, resolver);
            };

            for (UnaryOperator<String> transform : entry.transforms()) {
                value = transform.apply(value);
            }

            return value;
        }

        return "";
    }

    private String choose(CommandSender viewer,
                          List<Option> options,
                          Map<String, String> args,
                          Function<String, String> resolver) {
        Option picked = WeightedRandom.pick(
                options.stream()
                        .filter(option -> context.conditions().evaluate(fill(option.conditions(), args), resolver))
                        .toList(),
                Option::weight);

        return picked != null ? substitute(viewer, picked.output(), args) : "";
    }

    private String calculate(String expression,
                             Function<String, String> resolver) {
        return expressions.get(expression, this::parse)
                .map(parsed -> ExprEvaluator.formatNumber(ExprEvaluator.asNumber(parsed, resolver)))
                .orElse("");
    }

    private Optional<Condition.Expr> parse(String expression) {
        try {
            return Optional.of(ConditionParser.parseExpression(expression));
        } catch (Exception e) {
            context.logger().warning("Placeholder math '" + expression + "' failed to parse: " + e.getMessage());
            return Optional.empty();
        }
    }

    private static double number(CommandSender viewer,
                                 String raw,
                                 Map<String, String> args) {
        double number = ExprEvaluator.parseNumber(substitute(viewer, raw, args));

        return Double.isNaN(number) ? 0 : number;
    }

    private static String substitute(CommandSender viewer,
                                     String raw,
                                     Map<String, String> args) {
        return Placeholders.apply(viewer, fill(raw, args), Map.of());
    }

    // what was typed for each declared arg, else its default
    private static Map<String, String> args(List<Arg> declared,
                                            String typed) {
        String[] given = typed.isEmpty() || declared.isEmpty()
                ? new String[0]
                : typed.split("_", declared.size());
        Map<String, String> args = new LinkedHashMap<>();

        for (int i = 0; i < declared.size(); i++) {
            args.put(declared.get(i).name(),
                    i < given.length && !given[i].isEmpty() ? given[i] : declared.get(i).fallback());
        }

        return args;
    }

    // %<arg>% in 'raw'
    private static String fill(String raw,
                               Map<String, String> args) {
        for (Map.Entry<String, String> arg : args.entrySet()) {
            raw = raw.replace("%" + arg.getKey() + "%", arg.getValue());
        }

        return raw;
    }

    private static List<String> fill(List<String> raw,
                                     Map<String, String> args) {
        return raw.stream()
                .map(line -> fill(line, args))
                .toList();
    }
}