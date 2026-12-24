package com.ftxeven.aircore.module.variables;

import com.ftxeven.aircore.core.condition.ExprEvaluator;
import com.ftxeven.aircore.module.variables.VariablesConfig.Constraints;
import com.ftxeven.aircore.module.variables.VariablesConfig.Hook;
import com.ftxeven.aircore.module.variables.VariablesConfig.VariableDefinition;
import com.ftxeven.aircore.module.variables.VariablesConfig.VariableType;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.Map;

// one change to a variable, and what it makes of the value
public record VariableWrite(Kind kind,
                            String value) {

    // each one's name is its YAML key and its hook
    public enum Kind {
        ADD, SUBTRACT, SET, RESET, TOGGLE;

        public String key() {
            return name().toLowerCase(Locale.ROOT);
        }

        Hook hook() {
            return Hook.valueOf(name());
        }
    }

    // from 'add:', 'subtract:', 'set:', 'reset:true' or 'toggle:true', the first one in that order
    public static @Nullable VariableWrite read(Map<String, String> params) {
        for (Kind kind : Kind.values()) {
            String value = params.get(kind.key());
            boolean flag = kind == Kind.RESET || kind == Kind.TOGGLE;

            if (value != null && (!flag || Boolean.parseBoolean(value.trim()))) {
                return new VariableWrite(kind, value);
            }
        }

        return null;
    }

    // what it changes a number by, null for anything but 'add' and 'subtract'
    public @Nullable Double delta() {
        return switch (kind) {
            case ADD -> number();
            case SUBTRACT -> -number();
            case SET, RESET, TOGGLE -> null;
        };
    }

    // why this can never apply to such a variable, whatever it holds. null when it can
    @Nullable String refusal(VariableDefinition variable) {
        return switch (kind) {
            case ADD, SUBTRACT -> variable.isNumeric()
                    ? invalidNumber()
                    : "'" + kind.key() + "' only works on numbers";
            case SET -> switch (variable.type()) {
                case INTEGER, DOUBLE -> invalidNumber();
                case STRING -> {
                    List<String> allowed = variable.constraints().allowedValues();

                    yield allowed.isEmpty() || allowed.contains(value)
                            ? null
                            : "'" + value + "' is not one of the allowed values";
                }
                case BOOLEAN -> null;
            };
            case TOGGLE -> variable.type() == VariableType.BOOLEAN ? null : "'toggle' only works on booleans";
            case RESET -> null;
        };
    }

    // the value to store in place of 'current', null to fall back to the default
    @Nullable String apply(VariableDefinition variable,
                           String current) {
        return switch (kind) {
            case ADD -> bounded(variable, base(variable, current) + number());
            case SUBTRACT -> bounded(variable, base(variable, current) - number());
            case SET -> switch (variable.type()) {
                case INTEGER, DOUBLE -> bounded(variable, number());
                case STRING -> {
                    int max = variable.constraints().maxLength();

                    yield max >= 0 && value.length() > max ? value.substring(0, max) : value;
                }
                case BOOLEAN -> String.valueOf(Boolean.parseBoolean(value));
            };
            case TOGGLE -> String.valueOf(!Boolean.parseBoolean(current));
            case RESET -> null;
        };
    }

    private double number() {
        return ExprEvaluator.parseNumber(value.trim());
    }

    private @Nullable String invalidNumber() {
        return Double.isFinite(number()) ? null : "'" + value + "' is not a valid number";
    }

    private static double base(VariableDefinition variable,
                               String current) {
        double number = ExprEvaluator.parseNumber(current);

        if (Double.isNaN(number)) {
            number = ExprEvaluator.parseNumber(variable.defaultValue());
        }

        return Double.isFinite(number) ? number : 0;
    }

    private static String bounded(VariableDefinition variable,
                                  double number) {
        Constraints limits = variable.constraints();

        if (limits.min() != null) {
            number = Math.max(number, limits.min());
        }

        if (limits.max() != null) {
            number = Math.min(number, limits.max());
        }

        return variable.type() == VariableType.INTEGER
                ? Long.toString((long) number)
                : ExprEvaluator.formatNumber(number);
    }
}