package com.ftxeven.aircore.module.commands;

import com.ftxeven.aircore.command.TabSources;
import com.ftxeven.aircore.command.player.Selectors;
import com.ftxeven.aircore.core.command.DynamicCommand;
import com.ftxeven.aircore.core.command.tabcomplete.TabPosition;
import com.ftxeven.aircore.core.command.tabcomplete.TabPosition.EntriesPosition;
import com.ftxeven.aircore.core.command.tabcomplete.TabPosition.TabEntry;
import com.ftxeven.aircore.core.command.tabcomplete.TabSourceRegistry;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.ArgDef;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.ArgType;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.CommandDef;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.SelectorKind;
import com.ftxeven.aircore.permission.Permissions;
import org.bukkit.command.CommandSender;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// what a command looks like to whoever is typing it: only what the sender is allowed to use
final class CommandSyntax {

    private CommandSyntax() {
    }

    static boolean allowed(CommandDef def,
                           CommandSender sender) {
        return def.permission() == null || sender.hasPermission(def.permission());
    }

    static List<CommandDef> visible(CommandDef def,
                                    CommandSender sender) {
        return def.subcommands().values().stream()
                .filter(sub -> allowed(sub, sender))
                .toList();
    }

    // /<label> [<sub> ...] <subcommands|...> <required> [optional or default]
    static String usage(String label,
                        List<CommandDef> chain,
                        CommandSender sender) {
        CommandDef def = chain.getLast();
        StringBuilder usage = new StringBuilder("/").append(label);

        for (int i = 1; i < chain.size(); i++) {
            usage.append(' ').append(chain.get(i).name());
        }

        List<CommandDef> subs = visible(def, sender);

        if (!subs.isEmpty()) {
            // a parent with actions of its own can be typed alone
            boolean optional = !def.actions().isEmpty();

            usage.append(optional ? " [" : " <")
                    .append(String.join("|", subs.stream().map(CommandDef::name).toList()))
                    .append(optional ? ']' : '>');
        }

        for (ArgDef arg : def.args()) {
            if (arg.optional() && arg.permission() != null && !sender.hasPermission(arg.permission())) {
                continue;
            }

            String shown = arg.type() == ArgType.CHOICE
                    ? String.join("|", arg.values())
                    : arg.name();

            usage.append(arg.optional() ? " [" : " <").append(shown).append(arg.optional() ? ']' : '>');
        }

        return usage.toString();
    }

    // The tab-complete of a command's args as the engine reads it: each arg suggests what its type does, what its own
    // 'tab-complete' lists and its selectors, each behind the permission it needs. A selector suggests the token
    // Selectors holds for it, the same one the SELECTOR source gives
    static DynamicCommand tabs(CommandDef def,
                               Selectors selectors) {
        Map<Integer, TabPosition> positions = new LinkedHashMap<>();

        for (int i = 0; i < def.args().size(); i++) {
            List<TabEntry> entries = entries(def, def.args().get(i), selectors);

            if (!entries.isEmpty()) {
                positions.put(i + 1, new EntriesPosition(entries));
            }
        }

        return new DynamicCommand(true, def.name(), def.aliases(), "", "", Map.of(), Map.of(), positions);
    }

    private static List<TabEntry> entries(CommandDef def,
                                          ArgDef arg,
                                          Selectors selectors) {
        String requires = arg.permission() != null ? arg.permission() : "";
        List<TabEntry> entries = new ArrayList<>();
        List<String> literals = new ArrayList<>();

        switch (arg.type()) {
            case ONLINE_PLAYER, DATABASE_PLAYER -> entries.add(entry(List.of(TabSourceRegistry.ONLINE_PLAYERS), requires));
            case WORLD -> entries.add(entry(List.of(TabSources.WORLD_IDS), requires));
            case BOOLEAN -> literals.addAll(List.of("true", "false"));
            case CHOICE -> literals.addAll(arg.values());
            default -> {
            }
        }

        literals.addAll(arg.tabComplete());

        if (!literals.isEmpty()) {
            entries.add(entry(literals, requires));
        }

        for (SelectorKind selector : arg.selectors()) {
            String permission = selector == SelectorKind.ALL
                    ? Permissions.Command.all(def.path())
                    : Permissions.Command.server(def.path());

            selectors.token(selector.key()).ifPresent(token -> entries.add(entry(List.of(token), permission)));
        }

        return entries;
    }

    private static TabEntry entry(List<String> sources,
                                  String requires) {
        return new TabEntry(sources, requires, List.of(), false);
    }
}