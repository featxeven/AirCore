package com.ftxeven.aircore.core.action;

import com.ftxeven.aircore.core.command.CommandExecution;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class CommonActions {

    private static final Pattern TIMED_PARAM = Pattern.compile("<[a-zA-Z]+:([^>]*)>");

    private CommonActions() {
    }

    public static <C extends ActionContext> void register(ActionRegistry<C> registry) {
        registry
                .register("message", CommonActions::send)
                .register("broadcast", (ctx, args) -> ctx.messenger().broadcast(List.of(args), ctx.placeholders()))
                .registerAwaited("player", (ctx, args) -> {
                    if (ctx.sender() instanceof Player player) {
                        return CommandExecution.asPlayer(player, ctx.resolve(args));
                    }

                    return CompletableFuture.completedFuture(null);
                })
                .registerAwaited("console", (ctx, args) -> CommandExecution.asConsole(ctx.resolve(args)))
                .register("sound", (ctx, args) -> send(ctx, "<sound:" + args.trim().replaceAll("\\s+", ":") + ">"))
                .register("actionbar", (ctx, args) -> send(ctx, simpleTag("actionbar", args)))
                .register("subtitle", (ctx, args) -> send(ctx, simpleTag("subtitle", args))) // inherits timing from a preceding [title] on the same list
                .register("title", (ctx, args) -> send(ctx, timedTag(ctx, "title", args, 3, 3))) // [title] text OR [title] 'text' <fadeIn:#> <stay:#> <fadeOut:#>
                .register("bossbar", (ctx, args) -> send(ctx, timedTag(ctx, "bossbar", args, 5, 1))); // [bossbar] text OR [bossbar] 'text' <duration:#> <color:TYPE> <overlay:TYPE> <progress:#> <countdown:BOOL>
    }

    private static void send(ActionContext context,
                             String line) {
        context.messenger().send(context.sender(), List.of(line), context.placeholders());
    }

    private static String simpleTag(String tagName,
                                    String message) {
        return "<" + tagName + ":'" + ActionTokens.escape(message) + "'>";
    }

    // the first 'timeParams' params are durations, written in the context's own unit
    private static String timedTag(ActionContext context,
                                   String tagName,
                                   String args,
                                   int expectedParams,
                                   int timeParams) {
        String trimmed = args.trim();
        String message = trimmed;
        String paramBlock = "";

        if (trimmed.startsWith("'")) {
            int closingQuote = ActionTokens.closingQuoteIndex(trimmed, 0);

            if (closingQuote >= 0) {
                message = ActionTokens.unescape(trimmed.substring(1, closingQuote));
                paramBlock = trimmed.substring(closingQuote + 1);
            }
        }

        List<String> params = new ArrayList<>();
        Matcher matcher = TIMED_PARAM.matcher(paramBlock);

        while (matcher.find()) {
            params.add(matcher.group(1));
        }

        while (params.size() < expectedParams) {
            params.add("");
        }

        StringBuilder tag = new StringBuilder("<")
                .append(tagName)
                .append(":'")
                .append(ActionTokens.escape(message))
                .append('\'');

        for (int i = 0; i < params.size(); i++) {
            tag.append(':').append(i < timeParams ? toTicks(params.get(i), context.ticksPerUnit()) : params.get(i));
        }

        return tag.append('>').toString();
    }

    private static String toTicks(String raw,
                                  double ticksPerUnit) {
        if (raw.isBlank()) {
            return raw;
        }

        try {
            return String.valueOf(Math.round(Double.parseDouble(raw.trim()) * ticksPerUnit));
        } catch (NumberFormatException e) {
            return raw; // left for the tag parser to report
        }
    }
}