package com.ftxeven.aircore.module.commands;

import com.ftxeven.aircore.core.action.SenderScope;
import com.ftxeven.aircore.core.command.CommandHandler.Invocation;
import com.ftxeven.aircore.module.ModuleContext;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.ArgDef;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.ArgType;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.CommandDef;
import com.ftxeven.aircore.module.economy.AmountFormatter;
import com.ftxeven.aircore.core.message.MiniText;
import com.ftxeven.aircore.core.message.Messenger.Message;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

// everything said about a custom command that can't run
final class CommandMessages {

    private final ModuleContext context;
    private final AmountFormatter formatter;

    CommandMessages(ModuleContext context,
                    AmountFormatter formatter) {
        this.context = context;
        this.formatter = formatter;
    }

    // Running

    void usage(CommandDef def,
               Invocation invocation) {
        tell(invocation, def.messages().usage(), "errors.access.incorrect-usage", placeholders(def, invocation));
    }

    void wrongSender(CommandDef def,
                     Invocation invocation) {
        tell(invocation,
                def.messages().sender(),
                invocation.sender() instanceof Player ? "errors.access.console-only" : "errors.access.player-only",
                placeholders(def, invocation));
    }

    void noPermission(CommandDef def,
                      Invocation invocation,
                      String permission) {
        tell(invocation,
                def.messages().permission(),
                "errors.access.no-permission",
                Map.of("permission", permission, "label", invocation.label()));
    }

    // what core refused: false leaves it to say its own
    boolean refused(CommandDef def,
                    @Nullable List<String> own,
                    Invocation invocation) {
        if (own == null) {
            return false;
        }

        context.messenger().send(invocation.sender(), Message.of(own, placeholders(def, invocation)));
        return true;
    }

    void databaseError(CommandSender sender) {
        context.send(sender, "errors.database", Map.of());
    }

    // /<label> <subcommands|...> <required> [optional], only what the sender may use
    String syntax(CommandDef def,
                  CommandSender sender) {
        StringBuilder usage = new StringBuilder("/%label% %sublabel%");
        List<String> subs = def.subcommands().values().stream()
                .filter(sub -> allowed(sub.permission(), sender))
                .map(CommandDef::name)
                .toList();

        if (!subs.isEmpty()) {
            boolean optional = !def.actions().isEmpty(); // a parent with actions can be typed alone

            usage.append(optional ? " [" : " <")
                    .append(String.join("|", subs))
                    .append(optional ? ']' : '>');
        }

        for (ArgDef arg : def.args()) {
            // args are read by position, so nothing from here on can be typed
            if (arg.optional() && !allowed(arg.permission(), sender)) {
                break;
            }

            String shown = arg.type() == ArgType.CHOICE ? String.join("|", arg.values()) : arg.name();
            boolean required = arg.requiredFor(sender);

            usage.append(required ? " <" : " [").append(shown).append(required ? '>' : ']');
        }

        return MiniText.mini().escapeTags(usage.toString());
    }

    // Args

    // the arg's own message, else the lang one for its type
    List<String> argError(ArgDef arg) {
        if (arg.message() != null) {
            return arg.message();
        }

        return context.configs().lang().get(switch (arg.type()) {
            case INTEGER, DOUBLE -> "errors.general.invalid-amount";
            case ONLINE_PLAYER -> "errors.access.player-not-found";
            case DATABASE_PLAYER -> "errors.access.player-never-joined";
            case WORLD -> "errors.general.world-not-found";
            case STRING, TEXT, BOOLEAN, CHOICE, DURATION -> "errors.access.invalid-param-value";
        });
    }

    List<String> noPlayersOnline() {
        return context.configs().lang().get("errors.access.no-players-online");
    }

    void rejected(CommandSender sender,
                  ArgParser.Result.Rejected why) {
        context.messenger().send(sender, Message.of(why.message(), why.placeholders()));
    }

    // Requirements

    void unmet(SenderScope scope,
               List<String> message) {
        send(scope, message, scope.display());
    }

    // %amount% is what the sender is missing
    void insufficient(SenderScope scope,
                      @Nullable List<String> own,
                      double missing) {
        Map<String, String> placeholders = new LinkedHashMap<>(scope.display());
        formatter.formatInto(placeholders, "amount", missing);

        send(scope,
                own != null ? own : context.configs().lang().get("economy.pay.errors.insufficient"),
                placeholders);
    }

    void invalidAmount(CommandSender sender) {
        context.send(sender, "errors.general.invalid-amount", Map.of());
    }

    // Internals

    private void send(SenderScope scope,
                      List<String> lines,
                      Map<String, String> placeholders) {
        context.messenger().send(scope.sender(),
                Message.of(lines.stream().map(scope::expand).toList(), placeholders).inSlot(scope.slot()));
    }

    // the command's own message when it has one, the lang one otherwise
    private void tell(Invocation invocation,
                      @Nullable List<String> own,
                      String langKey,
                      Map<String, String> placeholders) {
        context.messenger().send(invocation.sender(), Message.of(
                own != null ? own : context.configs().lang().get(langKey),
                placeholders));
    }

    private Map<String, String> placeholders(CommandDef def,
                                             Invocation invocation) {
        return Map.of(
                "permission", Objects.requireNonNullElse(def.permission(), ""),
                "usage", invocation.format(syntax(def, invocation.sender())),
                "label", invocation.label());
    }

    private static boolean allowed(@Nullable String permission,
                                   CommandSender sender) {
        return permission == null || sender.hasPermission(permission);
    }
}