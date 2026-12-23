package com.ftxeven.aircore.module.commands;

import com.ftxeven.aircore.command.PluginTabSources;
import com.ftxeven.aircore.core.command.CommandSpec;
import com.ftxeven.aircore.core.command.CommandSpec.TabEntry;
import com.ftxeven.aircore.core.command.CommandSpec.TabPosition;
import com.ftxeven.aircore.core.command.argument.Targets.Selector;
import com.ftxeven.aircore.core.command.tabcomplete.TabSources;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.ArgDef;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.ArgType;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.CommandDef;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.util.MiniText;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// what a custom command looks like to whoever is typing it
final class CommandSyntax {

    private CommandSyntax() {
    }

    static String permission(CommandDef def,
                             Selector selector) {
        return selector == Selector.ALL
                ? Permissions.Command.all(def.path())
                : Permissions.Command.server(def.path());
    }

    // /<label> [<sub> ...] <subcommands|...> <required> [optional], only what the sender may use
    static String usage(CommandDef def,
                        CommandSender sender) {
        StringBuilder usage = new StringBuilder("/%label% %sublabel%");
        List<String> subs = def.subcommands().values().stream()
                .filter(sub -> allowed(sub.permission(), sender))
                .map(CommandDef::name)
                .toList();

        if (!subs.isEmpty()) {
            // a parent with actions of its own can be typed alone
            boolean optional = !def.actions().isEmpty();

            usage.append(optional ? " [" : " <")
                    .append(String.join("|", subs))
                    .append(optional ? ']' : '>');
        }

        for (ArgDef arg : def.args()) {
            // args are read by position, so nothing from here on can be typed
            if (arg.optional() && !allowed(arg.permission(), sender)) {
                break;
            }

            String shown = arg.type() == ArgType.CHOICE
                    ? String.join("|", arg.values())
                    : arg.name();
            boolean required = ArgParser.required(arg, sender);

            usage.append(required ? " <" : " [").append(shown).append(required ? '>' : ']');
        }

        return MiniText.mini().escapeTags(usage.toString());
    }

    // the part core reads: labels, and what each arg suggests behind the permission it needs
    static CommandSpec spec(CommandDef def) {
        Map<Integer, TabPosition> positions = new LinkedHashMap<>();

        for (int i = 0; i < def.args().size(); i++) {
            List<TabEntry> entries = entries(def, def.args().get(i));

            if (!entries.isEmpty()) {
                positions.put(i + 1, TabPosition.of(entries));
            }
        }

        return new CommandSpec(true, def.name(), def.aliases(), "", "", Map.of(), Map.of(), positions);
    }

    private static List<TabEntry> entries(CommandDef def,
                                          ArgDef arg) {
        String requires = arg.permission() != null ? arg.permission() : "";
        List<TabEntry> entries = new ArrayList<>();
        List<String> literals = new ArrayList<>();

        switch (arg.type()) {
            case ONLINE_PLAYER, DATABASE_PLAYER -> entries.add(entry(List.of(TabSources.ONLINE_PLAYERS), requires));
            case WORLD -> entries.add(entry(List.of(PluginTabSources.WORLD_IDS), requires));
            case BOOLEAN -> literals.addAll(List.of("true", "false"));
            case CHOICE -> literals.addAll(arg.values());
            default -> {
            }
        }

        literals.addAll(arg.tabComplete());

        if (!literals.isEmpty()) {
            entries.add(entry(literals, requires));
        }

        for (Selector selector : arg.selectors()) {
            entries.add(entry(List.of("SELECTOR:" + selector.key()), permission(def, selector)));
        }

        return entries;
    }

    private static boolean allowed(@Nullable String permission,
                                   CommandSender sender) {
        return permission == null || sender.hasPermission(permission);
    }

    private static TabEntry entry(List<String> sources,
                                  String requires) {
        return new TabEntry(sources, requires, List.of(), false);
    }
}