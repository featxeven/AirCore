package com.ftxeven.aircore.module.commands;

import com.ftxeven.aircore.command.PluginTabSources;
import com.ftxeven.aircore.core.command.CommandSpec;
import com.ftxeven.aircore.core.command.CommandSpec.TabEntry;
import com.ftxeven.aircore.core.command.CommandSpec.TabPosition;
import com.ftxeven.aircore.core.command.argument.Targets.Selector;
import com.ftxeven.aircore.core.command.tabcomplete.TabSources;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.ArgDef;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.CommandDef;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.Requirement;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Stream;

// the commands that passed validation: broken nodes, and what is under them, are already gone
final class CommandCatalog {

    static final CommandCatalog EMPTY = new CommandCatalog(List.of());

    // 'requirements' holds the parents' first, then its own
    private record Entry(CommandDef def,
                         CommandSpec spec,
                         List<Requirement> requirements) {}

    private final List<CommandDef> roots;
    private final Map<String, Entry> byPath;
    private final Set<String> permissions;

    private CommandCatalog(List<CommandDef> roots) {
        Map<String, Entry> entries = new HashMap<>();
        Set<String> nodes = new HashSet<>();

        roots.forEach(root -> index(root, List.of(), entries, nodes));

        this.roots = List.copyOf(roots);
        this.byPath = Map.copyOf(entries);
        this.permissions = Set.copyOf(nodes);
    }

    static CommandCatalog build(Collection<CommandDef> defs,
                                CommandValidator validator,
                                Map<String, String> reserved,
                                Consumer<String> warn) {
        Map<String, String> claimed = new HashMap<>(reserved);
        List<CommandDef> roots = new ArrayList<>();

        for (CommandDef def : defs) {
            CommandDef checked = check(def, validator, claimed, warn);

            if (checked != null) {
                roots.add(checked);
            }
        }

        return new CommandCatalog(roots);
    }

    List<CommandDef> roots() {
        return roots;
    }

    // by path: "event" or "event.start"
    @Nullable CommandDef find(String path) {
        Entry entry = byPath.get(path.toLowerCase(Locale.ROOT));

        return entry != null ? entry.def() : null;
    }

    CommandSpec spec(String path) {
        Entry entry = byPath.get(path);

        return entry != null ? entry.spec() : CommandSpec.disabled(path);
    }

    List<Requirement> requirements(String path) {
        Entry entry = byPath.get(path);

        return entry != null ? entry.requirements() : List.of();
    }

    // every node the commands need
    Set<String> permissions() {
        return permissions;
    }

    // Internals

    // null when the node is disabled or broken
    private static @Nullable CommandDef check(CommandDef def,
                                              CommandValidator validator,
                                              Map<String, String> claimed,
                                              Consumer<String> warn) {
        if (!def.enabled()) {
            return null;
        }

        List<String> errors = new ArrayList<>(def.errors());
        errors.addAll(validator.check(def));

        Map<String, String> siblings = new HashMap<>();
        Map<String, CommandDef> usable = new LinkedHashMap<>();

        for (CommandDef sub : def.subcommands().values()) {
            CommandDef checked = check(sub, validator, siblings, warn);

            if (checked != null) {
                usable.put(checked.id(), checked);
            }
        }

        if (!def.subcommands().isEmpty() && usable.isEmpty() && def.actions().isEmpty()) {
            errors.add("none of its subcommands are usable and it has no actions");
        }

        if (errors.isEmpty()) {
            errors.addAll(validator.claim(def, claimed));
        }

        if (!errors.isEmpty()) {
            String outcome = def.subcommands().isEmpty() ? "skipping it" : "skipping it and its subcommands";
            errors.forEach(error -> warn.accept("Custom command '" + def.path() + "': " + error + " - " + outcome));

            return null;
        }

        return def.withSubcommands(usable);
    }

    private static void index(CommandDef def,
                              List<Requirement> inherited,
                              Map<String, Entry> entries,
                              Set<String> nodes) {
        List<Requirement> required = Stream.concat(inherited.stream(), def.requirements().stream()).toList();
        entries.put(def.path(), new Entry(def, specOf(def), required));

        if (def.permission() != null) {
            nodes.add(def.permission().toLowerCase(Locale.ROOT));
        }

        for (ArgDef arg : def.args()) {
            if (arg.permission() != null) {
                nodes.add(arg.permission().toLowerCase(Locale.ROOT));
            }

            arg.selectors().forEach(selector -> nodes.add(def.selectorPermission(selector)));
        }

        def.subcommands().values().forEach(sub -> index(sub, required, entries, nodes));
    }

    // the part core reads: labels, and what each arg suggests behind the permission it needs
    private static CommandSpec specOf(CommandDef def) {
        Map<Integer, TabPosition> positions = new LinkedHashMap<>();

        for (int i = 0; i < def.args().size(); i++) {
            List<TabEntry> suggestions = suggestions(def, def.args().get(i));

            if (!suggestions.isEmpty()) {
                positions.put(i + 1, TabPosition.of(suggestions));
            }
        }

        return new CommandSpec(true, def.name(), def.aliases(), "", "", Map.of(), Map.of(), positions);
    }

    private static List<TabEntry> suggestions(CommandDef def,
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
            entries.add(entry(List.of("SELECTOR:" + selector.key()), def.selectorPermission(selector)));
        }

        return entries;
    }

    private static TabEntry entry(List<String> sources,
                                  String requires) {
        return new TabEntry(sources, requires, List.of(), false);
    }
}