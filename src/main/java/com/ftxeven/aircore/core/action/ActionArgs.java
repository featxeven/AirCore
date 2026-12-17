package com.ftxeven.aircore.core.action;

import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.Map;

// reading and validating the arguments of an action line, whatever surface it runs on
public final class ActionArgs {

    private static final String TYPE = "type";

    private ActionArgs() {
    }

    // the lower-cased 'type:' of an action that dispatches on it, or null (already warned) when it is missing
    public static @Nullable String requireType(ActionContext context,
                                               String verb, 
                                               String rawArgs) {
        return validateType(context, verb, ActionTokens.parse(rawArgs).get(TYPE));
    }

    public static @Nullable String requireType(ActionContext context,
                                               String verb,
                                               Map<String, String> args) {
        return validateType(context, verb, args.get(TYPE));
    }

    public static void warnUnknownType(ActionContext context,
                                       String verb,
                                       String type) {
        context.logger().warning("[" + verb + "] action on " + context.origin()
                + " has unknown type 'type:" + type + "' - it will not do anything until this is fixed");
    }

    private static @Nullable String validateType(ActionContext context,
                                                 String verb,
                                                 @Nullable String type) {
        if (type == null || type.isBlank()) {
            context.logger().warning("[" + verb + "] action on " + context.origin()
                    + " requires a 'type:' argument - it will not do anything until this is fixed");
            return null;
        }

        return type.toLowerCase(Locale.ROOT);
    }
}