package com.ftxeven.aircore.core.action;

import com.ftxeven.aircore.core.condition.ExprEvaluator;
import com.ftxeven.aircore.core.gui.action.ActionArgs;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// "'text' <name:value> ...", how titles and boss bars are written. Without quotes, everything is the text
public record TimedArgs(String text,
                        Map<String, String> params) {

    private static final Pattern PARAM = Pattern.compile("<([a-zA-Z]+):([^>]*)>");

    public static TimedArgs read(String args) {
        String text = args.trim();
        Map<String, String> params = new HashMap<>();
        int close = text.startsWith("'") ? ActionArgs.closingQuoteIndex(text, 0) : -1;

        if (close >= 0) {
            Matcher matcher = PARAM.matcher(text.substring(close + 1));

            while (matcher.find()) {
                params.put(matcher.group(1).toLowerCase(Locale.ROOT), matcher.group(2));
            }

            text = ActionArgs.unescape(text.substring(1, close));
        }

        return new TimedArgs(text, params);
    }

    // names are lower case
    public String get(String name,
                      String fallback) {
        return params.getOrDefault(name, fallback);
    }

    public double number(String name,
                         ActionScope scope,
                         double fallback) {
        String written = get(name, "");
        double value = written.isEmpty()
                ? Double.NaN
                : ExprEvaluator.parseNumber(scope.resolve(written).trim());

        return Double.isFinite(value) ? value : fallback;
    }

    // a time in ticks, from the unit the run writes it in
    public String ticks(String name,
                        ActionScope scope) {
        double value = scope.ticksPerUnit() == 1 ? Double.NaN : number(name, scope, Double.NaN);

        return Double.isNaN(value)
                ? get(name, "")
                : String.valueOf(Math.round(value * scope.ticksPerUnit()));
    }
}