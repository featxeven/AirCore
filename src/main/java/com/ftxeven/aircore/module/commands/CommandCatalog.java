package com.ftxeven.aircore.module.commands;

import com.ftxeven.aircore.module.commands.CustomCommandsConfig.ArgDef;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.CommandDef;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.SelectorKind;
import com.ftxeven.aircore.permission.Permissions;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

// the commands that passed validation: broken nodes (and what's under them) are already gone
final class CommandCatalog {

    static final CommandCatalog EMPTY = new CommandCatalog(List.of());

    private final List<CommandDef> roots;
    private final Map<String, CommandDef> byPath;
    private final Set<String> permissions;

    private CommandCatalog(List<CommandDef> roots) {
        Map<String, CommandDef> index = new LinkedHashMap<>();
        Set<String> nodes = new LinkedHashSet<>();

        for (CommandDef root : roots) {
            register(root, index, nodes);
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
        return byPath.get(path.toLowerCase(Locale.ROOT));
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
                                 Map<String, CommandDef> index,
                                 Set<String> nodes) {
        index.put(def.path(), def);

        String permission = def.permission();

        if (permission != null) {
            nodes.add(permission.toLowerCase(Locale.ROOT));
        }

        for (ArgDef arg : def.args()) {
            String argPermission = arg.permission();

            if (argPermission != null) {
                nodes.add(argPermission.toLowerCase(Locale.ROOT));
            }

            if (arg.selectors().contains(SelectorKind.ALL)) {
                nodes.add(Permissions.Command.all(def.path()));
            }

            if (arg.selectors().contains(SelectorKind.SERVER)) {
                nodes.add(Permissions.Command.server(def.path()));
            }
        }

        def.subcommands().values().forEach(sub -> register(sub, index, nodes));
    }
}