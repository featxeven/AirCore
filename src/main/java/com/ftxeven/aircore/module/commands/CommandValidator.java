package com.ftxeven.aircore.module.commands;

import com.ftxeven.aircore.core.action.ActionEngine;
import com.ftxeven.aircore.core.action.ActionList;
import com.ftxeven.aircore.core.command.argument.DurationUnits;
import com.ftxeven.aircore.core.condition.ExprEvaluator;
import com.ftxeven.aircore.core.gui.action.ActionArgs;
import com.ftxeven.aircore.gui.action.GuiActions;
import com.ftxeven.aircore.module.ModuleContext;
import com.ftxeven.aircore.module.announcements.AnnouncementsModule;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.ArgDef;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.ArgType;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.CommandDef;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.ItemRule;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.Requirement;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.Sender;
import com.ftxeven.aircore.module.economy.EconomyModule;
import com.ftxeven.aircore.module.variables.VariablesConfig.VariableDefinition;
import com.ftxeven.aircore.module.variables.VariablesModule;
import com.ftxeven.aircore.service.item.ItemMatcher;
import org.bukkit.Material;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// cross-checks a command against what it refers to
final class CommandValidator {

    // %arg_<name>%, %arg_<name>_<suffix>% and %arg_<name>:<papi>%
    private static final Pattern ARG_REF = Pattern.compile("%arg_([^%:\\s]+)(:[^%]*)?%");
    private static final Pattern ILLEGAL_LABEL = Pattern.compile("[/:\\s]");

    // what the arg has to be for each %arg_<name>_<suffix>%
    private static final Map<String, Predicate<ArgType>> SUFFIXES = Map.of(
            "realname", ArgType::isPlayer,
            "uuid", ArgType::isPlayer,
            "online", ArgType::isPlayer,
            "count", ArgType::isPlayer,
            "self", ArgType::isPlayer,
            "set", type -> true,
            "ticks", type -> type == ArgType.DURATION);

    private final ModuleContext context;
    private final EconomyModule economy;
    private final VariablesModule variables;
    private final AnnouncementsModule announcements;
    private final DurationUnits durations;

    CommandValidator(ModuleContext context,
                     EconomyModule economy,
                     VariablesModule variables,
                     AnnouncementsModule announcements,
                     DurationUnits durations) {
        this.context = context;
        this.economy = economy;
        this.variables = variables;
        this.announcements = announcements;
        this.durations = durations;
    }

    List<String> check(CommandDef def) {
        Set<String> errors = new LinkedHashSet<>();
        Map<String, ArgDef> args = new LinkedHashMap<>();

        def.args().forEach(arg -> args.putIfAbsent(arg.name().toLowerCase(Locale.ROOT), arg));

        for (String label : def.labels()) {
            if (ILLEGAL_LABEL.matcher(label).find()) {
                errors.add("label '" + label + "' can't contain '/', ':' or spaces");
            }
        }

        checkRequirements(def, args, errors);
        checkDefaults(def, errors);
        checkActions(def, args, errors);

        return List.copyOf(errors);
    }

    // takes def's labels for itself, unless one is already taken, in which case none are
    List<String> claim(CommandDef def,
                       Map<String, String> claimed) {
        List<String> conflicts = def.labels().stream()
                .filter(claimed::containsKey)
                .map(label -> "label '" + label + "' is already used by " + claimed.get(label))
                .toList();

        if (conflicts.isEmpty()) {
            def.labels().forEach(label -> claimed.put(label, "custom command '" + def.path() + "'"));
        }

        return conflicts;
    }

    // Requirements

    private void checkRequirements(CommandDef def,
                                   Map<String, ArgDef> args,
                                   Set<String> errors) {
        for (Requirement requirement : def.requirements()) {
            if (requirement.message() != null) {
                checkRefs(requirement.message(), args, errors);
            }

            switch (requirement) {
                case Requirement.Conditions check -> checkRefs(check.conditions(), args, errors);
                case Requirement.Money money -> {
                    checkPlayerOnly("money", def.sender(), errors);
                    checkAmount(money.amount(), args, errors);

                    if (!economy.enabled()) {
                        errors.add("a 'money' requirement needs the economy module, which is disabled in modules/economy.yml");
                    }
                }
                case Requirement.Items items -> {
                    checkPlayerOnly("items", def.sender(), errors);
                    checkMaterials(items.items(), errors);
                }
            }
        }
    }

    // money and items are a player's: the console has neither
    private static void checkPlayerOnly(String kind,
                                        Sender sender,
                                        Set<String> errors) {
        if (sender == Sender.CONSOLE) {
            errors.add("a '" + kind + "' requirement needs a player, but 'sender' is CONSOLE");
        }
    }

    private void checkAmount(String amount,
                             Map<String, ArgDef> args,
                             Set<String> errors) {
        if (amount.contains("%")) {
            checkRefs(List.of(amount), args, errors);
            return;
        }

        double parsed = ExprEvaluator.parseNumber(amount);

        if (!Double.isFinite(parsed) || parsed <= 0) {
            errors.add("'money: " + amount + "' must be a number above 0 or a placeholder");
        }
    }

    private static void checkMaterials(List<ItemRule> items,
                                       Set<String> errors) {
        for (ItemRule rule : items) {
            for (String material : rule.match().get(ItemMatcher.Criterion.MATERIALS)) {
                if (Material.getMaterial(material.toUpperCase(Locale.ROOT)) == null) {
                    errors.add("unknown material '" + material + "' in an items requirement");
                }
            }
        }
    }

    // a default is read like a typed value (a DURATION's in seconds), unless it needs the server
    private void checkDefaults(CommandDef def,
                               Set<String> errors) {
        for (ArgDef arg : def.args()) {
            String fallback = arg.defaultValue();

            if (fallback == null
                    || fallback.isBlank()
                    || fallback.contains("%")
                    || arg.type().isPlayer()
                    || arg.type() == ArgType.WORLD) {
                continue;
            }

            if (ArgParser.readText(arg, fallback, durations, true) == null) {
                errors.add("arg '" + arg.name() + "' has a default '" + fallback + "' that isn't valid for its type or min/max"
                        + (arg.type() == ArgType.DURATION ? " (a DURATION default is a number of seconds)" : ""));
            }
        }
    }

    // Actions

    private void checkActions(CommandDef def,
                              Map<String, ArgDef> args,
                              Set<String> errors) {
        context.actions().check(def.actions(), errors::add);

        def.actions().walk(node -> {
            switch (node) {
                case ActionList.Line line -> checkLine(line.raw(), def.sender(), args, errors);
                case ActionList.When when -> {
                    checkRefs(when.conditions(), args, errors);

                    if (when.then().isEmpty() && when.otherwise().isEmpty()) {
                        errors.add("a 'conditions' block needs 'actions' and/or 'else'");
                    }
                }
                case ActionList.Random random -> {
                    if (random.branches().isEmpty()) {
                        errors.add("'random' needs a list of weighted branches");
                    }

                    random.branches().forEach(branch -> checkRefs(branch.conditions(), args, errors));
                }
                case ActionList.Each each -> checkEach(each, args, errors);
            }
        });
    }

    private static void checkEach(ActionList.Each each,
                                  Map<String, ArgDef> args,
                                  Set<String> errors) {
        ArgDef arg = args.get(each.members().toLowerCase(Locale.ROOT));

        if (arg == null) {
            errors.add("'each: " + each.members() + "' has no matching arg" + knownArgs(args));
        } else if (!arg.type().isPlayer()) {
            errors.add("'each: " + arg.name() + "' needs a player arg (ONLINE_PLAYER or DATABASE_PLAYER), but it is "
                    + arg.type());
        }

        if (each.actions().isEmpty()) {
            errors.add("'each: " + each.members() + "' has no actions");
        }
    }

    private void checkLine(String raw,
                           Sender sender,
                           Map<String, ArgDef> args,
                           Set<String> errors) {
        checkRefs(List.of(raw), args, errors);

        ActionEngine.Line line = ActionEngine.Line.target(raw);

        if (line == null) {
            return; // the engine reports it
        }

        switch (line.key()) {
            case "console" -> checkConsole(line.args(), args, errors);
            case "open" -> checkOpen(line.args(), errors);
            case "variable" -> checkVariable(line.args(), sender, errors);
            case "announce" -> checkAnnounce(line.args(), errors);
            default -> {
            }
        }
    }

    // a TEXT arg is the rest of the line, so inside [console] it could carry a whole command
    private static void checkConsole(String text,
                                     Map<String, ArgDef> args,
                                     Set<String> errors) {
        Matcher matcher = ARG_REF.matcher(text);

        while (matcher.find()) {
            ArgDef arg = args.get(matcher.group(1).toLowerCase(Locale.ROOT));

            if (matcher.group(2) == null && arg != null && arg.type() == ArgType.TEXT) {
                errors.add("[console] can't use %arg_" + matcher.group(1) + "%, a TEXT arg can carry a whole command "
                        + "(use a STRING arg)");
            }
        }
    }

    private void checkOpen(String params,
                           Set<String> errors) {
        String gui = ActionArgs.parse(params).get("gui");

        if (gui == null || gui.isBlank()) {
            errors.add("[open] requires 'gui:<id>'");
        } else if (!gui.contains("%") && !GuiActions.enabled(context.plugin().guis().guis(), gui)) {
            errors.add("[open] points at gui '" + gui + "', which isn't a registered and enabled GUI");
        }
    }

    private void checkVariable(String params,
                               Sender sender,
                               Set<String> errors) {
        Optional<String> problem = variables.problem(params, null);

        if (problem.isPresent()) {
            errors.add("[variable] " + problem.get());
            return;
        }

        Map<String, String> tokens = ActionArgs.parse(params);
        String key = tokens.get("key");

        if (sender == Sender.CONSOLE
                && !tokens.containsKey("target")
                && variables.definition(key).map(VariableDefinition::isPlayer).orElse(false)) {
            errors.add("[variable] '" + key + "' belongs to a player, so the console needs a 'target:'");
        }
    }

    private void checkAnnounce(String params,
                               Set<String> errors) {
        String id = ActionArgs.parse(params).get("id");

        if (id == null || id.isBlank()) {
            errors.add("[announce] requires 'id:<announcement>'");
        } else if (!id.contains("%") && !announcements.keys().contains(id)) {
            errors.add("[announce] references unknown announcement '" + id + "'");
        }
    }

    // %arg_x% references

    private static void checkRefs(List<String> texts,
                                  Map<String, ArgDef> args,
                                  Set<String> errors) {
        for (String text : texts) {
            Matcher matcher = ARG_REF.matcher(text);

            while (matcher.find()) {
                String problem = refProblem(matcher.group(1), matcher.group(2) != null, args);

                if (problem != null) {
                    errors.add(problem);
                }
            }
        }
    }

    private static @Nullable String refProblem(String body,
                                               boolean papi,
                                               Map<String, ArgDef> args) {
        String key = body.toLowerCase(Locale.ROOT);
        ArgDef exact = args.get(key);

        if (exact != null) {
            return papi && !exact.type().isPlayer()
                    ? "placeholder %arg_" + body + ":...% needs a player arg, but '" + exact.name() + "' is " + exact.type()
                    : null;
        }

        if (!papi) {
            for (Map.Entry<String, Predicate<ArgType>> suffix : SUFFIXES.entrySet()) {
                String ending = "_" + suffix.getKey();

                if (!key.endsWith(ending)) {
                    continue;
                }

                ArgDef arg = args.get(key.substring(0, key.length() - ending.length()));

                if (arg != null) {
                    return suffix.getValue().test(arg.type())
                            ? null
                            : "placeholder %arg_" + body + "% doesn't apply to '" + arg.name() + "' (" + arg.type() + ")";
                }
            }
        }

        return "placeholder %arg_" + body + "% has no matching arg" + knownArgs(args);
    }

    private static String knownArgs(Map<String, ArgDef> args) {
        return args.isEmpty()
                ? " (the command has no args)"
                : " (args: " + String.join(", ", args.keySet()) + ")";
    }
}