package com.ftxeven.aircore.module.commands;

import com.ftxeven.aircore.core.command.CommandSpec;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.ArgDef;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.CommandDef;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.Requirement;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Stream;

// the commands that passed validation: broken nodes (and what's under them) are already gone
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
        Map<String, Entry> index = new LinkedHashMap<>();
        Set<String> nodes = new LinkedHashSet<>();

        for (CommandDef root : roots) {
            register(root, List.of(), index, nodes);
        }

        this.roots = roots;
        this.byPath = Map.copyOf(index);
        this.permissions = Set.copyOf(nodes);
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

    // every node the commands need, to register
    Set<String> permissions() {
        return permissions;
    }

    // Build

    static CommandCatalog build(CustomCommandsConfig config,
                                CommandValidator.Environment environment,
                                Consumer<String> warn) {
        CommandValidator validator = new CommandValidator(environment);
        Map<String, String> claimed = new HashMap<>(environment.builtinLabels());
        List<CommandDef> roots = new ArrayList<>();

        for (CommandDef def : config.commands().values()) {
            CommandDef checked = check(def, validator, claimed, warn);

            if (checked != null) {
                roots.add(checked);
            }
        }

        return new CommandCatalog(List.copyOf(roots));
    }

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
            String outcome = def.subcommands().isEmpty()
                    ? "skipping it"
                    : "skipping it and its subcommands";

            errors.forEach(error -> warn.accept("Custom command '" + def.path() + "': " + error + " - " + outcome));

            return null;
        }

        return def.withSubcommands(usable);
    }

    private static void register(CommandDef def,
                                 List<Requirement> inherited,
                                 Map<String, Entry> index,
                                 Set<String> nodes) {
        List<Requirement> required = Stream.concat(inherited.stream(), def.requirements().stream()).toList();
        index.put(def.path(), new Entry(def, CommandSyntax.spec(def), required));

        if (def.permission() != null) {
            nodes.add(def.permission().toLowerCase(Locale.ROOT));
        }

        for (ArgDef arg : def.args()) {
            if (arg.permission() != null) {
                nodes.add(arg.permission().toLowerCase(Locale.ROOT));
            }

            arg.selectors().forEach(selector -> nodes.add(CommandSyntax.permission(def, selector)));
        }

        def.subcommands().values().forEach(sub -> register(sub, required, index, nodes));
    }
}