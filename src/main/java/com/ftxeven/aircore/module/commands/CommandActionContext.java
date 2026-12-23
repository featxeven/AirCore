package com.ftxeven.aircore.module.commands;

import com.ftxeven.aircore.core.action.ActionScope;
import com.ftxeven.aircore.core.command.argument.DurationUnits;
import com.ftxeven.aircore.core.gui.render.Lines;
import com.ftxeven.aircore.gui.render.GuiFlags;
import com.ftxeven.aircore.service.PlayerService;
import com.ftxeven.aircore.util.Messenger;
import com.ftxeven.aircore.util.Placeholders;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// what the actions of one run of a command see
record CommandActionContext(CommandSender sender,
                            Messenger messenger,
                            Logger logger,
                            String path,
                            Map<String, String> placeholders,
                            Map<String, String> display,
                            ArgParser.Result.Parsed args,
                            Function<String, String> flagResolver,
                            int ticksPerUnit) implements ActionScope {

    // %arg_<name>:<papi>%, a PlaceholderAPI placeholder read for the player an arg matched
    private static final String ARG_PAPI = "arg_([^%:\\s]+):([^%]*)";
    private static final Pattern PAPI_KEY = Pattern.compile(ARG_PAPI);
    private static final Pattern PAPI_TOKEN = Pattern.compile("%" + ARG_PAPI + "%");

    // what a run sees before any arg is read: the sender and the label (also what an arg's default can use)
    static Map<String, String> base(CommandSender sender,
                                    String label,
                                    PlayerService players) {
        Map<String, String> shown = new LinkedHashMap<>();

        players.formatSender(shown, "player", sender);
        shown.put("player_uuid", sender instanceof Player player ? player.getUniqueId().toString() : "");
        shown.put("label", label);

        return shown;
    }

    static CommandActionContext of(CommandSender sender,
                                   Map<String, String> base,
                                   ArgParser.Result.Parsed args,
                                   String path,
                                   Messenger messenger,
                                   Logger logger) {
        Map<String, String> raw = new LinkedHashMap<>(base);
        Map<String, String> shown = new LinkedHashMap<>(base);

        raw.putAll(args.raw());
        shown.putAll(args.placeholders());

        // the same flags a GUI item resolves =has: / =is: / =can: against, the console has none
        Function<String, String> flags = sender instanceof Player player
                ? GuiFlags.builder(player).build()
                : Lines.NO_FLAGS;

        return new CommandActionContext(sender, messenger, logger, path, raw, shown, args, flags, 1);
    }

    @Override
    public String origin() {
        return "custom command '" + path + "'";
    }

    @Override
    public Function<String, String> placeholderResolver() {
        Function<String, String> plain = Placeholders.resolver(sender, placeholders);

        return key -> {
            Matcher papi = PAPI_KEY.matcher(key);

            return papi.matches()
                    ? papi(papi.group(1), papi.group(2))
                    : plain.apply(key);
        };
    }

    // text as typed: for commands, conditions and values written to variables
    @Override
    public String resolve(String text) {
        return Placeholders.apply(sender, expand(text), placeholders);
    }

    // text that ends up shown to players: typed text has its tags escaped
    String render(String text) {
        return Placeholders.apply(sender, expand(text), display);
    }

    // reads every %arg_<name>:<papi>% in text, which Placeholders can't match on its own
    String expand(String text) {
        return PAPI_TOKEN.matcher(text).replaceAll(match ->
                Matcher.quoteReplacement(papi(match.group(1), match.group(2))));
    }

    // the same run, for an action whose times are written in seconds
    CommandActionContext inSeconds() {
        return new CommandActionContext(sender, messenger, logger, path, placeholders, display, args, flagResolver,
                (int) DurationUnits.TICKS_PER_SECOND);
    }

    // the same run, with more placeholders (the player of an 'each' round)
    CommandActionContext with(Map<String, String> extra) {
        Map<String, String> raw = new LinkedHashMap<>(placeholders);
        Map<String, String> shown = new LinkedHashMap<>(display);

        raw.putAll(extra);
        shown.putAll(extra);

        return new CommandActionContext(sender, messenger, logger, path, raw, shown, args, flagResolver, ticksPerUnit);
    }

    // the same run, shown to someone else
    CommandActionContext to(CommandSender recipient) {
        return new CommandActionContext(recipient, messenger, logger, path, placeholders, display, args, flagResolver,
                ticksPerUnit);
    }

    // empty unless the arg matched exactly one player
    private String papi(String arg,
                        String placeholder) {
        List<UUID> members = args.players(arg);

        if (members.size() != 1) {
            return "";
        }

        UUID uuid = members.getFirst();
        Player online = Bukkit.getPlayer(uuid);

        return Placeholders.papi(online != null ? online : Bukkit.getOfflinePlayer(uuid), "%" + placeholder + "%");
    }
}