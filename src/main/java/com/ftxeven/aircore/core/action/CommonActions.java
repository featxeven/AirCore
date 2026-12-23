package com.ftxeven.aircore.core.action;

import com.ftxeven.aircore.core.command.CommandExecution;
import com.ftxeven.aircore.core.condition.ExprEvaluator;
import com.ftxeven.aircore.core.gui.action.ActionArgs;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// the actions that work wherever actions run
public final class CommonActions {

    private static final Pattern TIMED_PARAM = Pattern.compile("<[a-zA-Z]+:([^>]*)>");

    public static final Map<String, ActionHandler<ActionScope>> ALL = Map.<String, ActionHandler<ActionScope>>of(
            "message", (context, args) ->
                    context.messenger().send(context.sender(), List.of(args), context.display()),
            "broadcast", (context, args) -> context.messenger().broadcast(List.of(args), context.display()),
            "sound", (context, args) -> send(context, "<sound:" + args.trim().replaceAll("\\s+", ":") + ">"),
            "actionbar", (context, args) -> send(context, simpleTag("actionbar", args)),
            // inherits timing from a preceding [title] on the same action list
            "subtitle", (context, args) -> send(context, simpleTag("subtitle", args)),
            // [title] text  OR  [title] 'text' <fadeIn:#> <stay:#> <fadeOut:#>
            "title", (context, args) -> send(context, timedTag(context, "title", args, 3, 3)),
            // [bossbar] text  OR  [bossbar] 'text' <duration:#> <color:X> <overlay:X> <progress:#> <countdown:BOOL>
            "bossbar", (context, args) -> send(context, timedTag(context, "bossbar", args, 5, 1)),
            "console", ActionHandler.awaited((context, args) -> CommandExecution.asConsole(context.resolve(args))),
            "player", ActionHandler.awaited(CommonActions::asPlayer));

    private CommonActions() {
    }

    private static CompletableFuture<Void> asPlayer(ActionScope context,
                                                    String args) {
        if (context.sender() instanceof Player player) {
            return CommandExecution.asPlayer(player, context.resolve(args));
        }

        context.logger().warning("[player] action on " + context.origin() + " has no player to run as");
        return CompletableFuture.completedFuture(null);
    }

    private static void send(ActionScope context,
                             String tag) {
        context.messenger().send(context.sender(), List.of(tag), context.display());
    }

    private static String simpleTag(String name,
                                    String message) {
        return "<" + name + ":'" + ActionArgs.escape(message) + "'>";
    }

    // the first 'times' of the 'params' are durations
    private static String timedTag(ActionScope context,
                                   String name,
                                   String args,
                                   int params,
                                   int times) {
        String message = args.trim();
        String block = "";

        if (message.startsWith("'")) {
            int close = ActionArgs.closingQuoteIndex(message, 0);

            if (close >= 0) {
                block = message.substring(close + 1);
                message = ActionArgs.unescape(message.substring(1, close));
            }
        }

        List<String> values = new ArrayList<>(params);
        Matcher matcher = TIMED_PARAM.matcher(block);

        while (matcher.find()) {
            values.add(values.size() < times ? ticks(context, matcher.group(1)) : matcher.group(1));
        }

        while (values.size() < params) {
            values.add("");
        }

        return "<" + name + ":'" + ActionArgs.escape(message) + "':" + String.join(":", values) + ">";
    }

    private static String ticks(ActionScope context,
                                String written) {
        if (context.ticksPerUnit() == 1) {
            return written;
        }

        double value = ExprEvaluator.parseNumber(context.resolve(written).trim());

        return Double.isFinite(value)
                ? String.valueOf(Math.round(value * context.ticksPerUnit()))
                : written;
    }
}