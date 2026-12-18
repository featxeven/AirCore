package com.ftxeven.aircore.module.commands;

import com.ftxeven.aircore.core.action.ActionTokens;
import com.ftxeven.aircore.core.command.DurationUnits;
import com.ftxeven.aircore.core.condition.ExprEvaluator;
import com.ftxeven.aircore.module.announcements.AnnouncementsModule;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.ActionNode;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.ArgDef;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.ArgType;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.CommandDef;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.ItemRule;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.Requirement;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.Sender;
import com.ftxeven.aircore.module.economy.EconomyModule;
import com.ftxeven.aircore.module.variables.VariableWrite;
import com.ftxeven.aircore.module.variables.VariablesConfig.VariableDefinition;
import com.ftxeven.aircore.module.variables.VariablesConfig.VariableScope;
import com.ftxeven.aircore.module.variables.VariablesModule;
import org.bukkit.Material;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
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

    record Environment(Map<String, String> builtinLabels,
                       DurationUnits durations,
                       Predicate<String> actionExists,
                       Predicate<String> guiEnabled,
                       VariablesModule variables,
                       AnnouncementsModule announcements,
                       EconomyModule economy) {}

    // %arg_<name>%, %arg_<name>_<suffix>% and %arg_<name>:<papi>%
    private static final Pattern ARG_REF = Pattern.compile("%arg_([^%:\\s]+)(:[^%]*)?%");
    private static final Pattern ILLEGAL_LABEL = Pattern.compile("[/:\\s]");
    private static final List<String> WRITES = List.of("set", "add", "subtract", "reset", "toggle");

    // what the arg has to be for each %arg_<name>_<suffix>%
    private static final Map<String, Predicate<ArgType>> SUFFIXES = Map.of(
            "realname", ArgType::isPlayer,
            "uuid", ArgType::isPlayer,
            "online", ArgType::isPlayer,
            "count", ArgType::isPlayer,
            "self", ArgType::isPlayer,
            "set", type -> true,
            "ticks", type -> type == ArgType.DURATION);

    private final Environment environment;

    CommandValidator(Environment environment) {
        this.environment = environment;
    }

    // Labels

    // takes def's labels in 'claimed' (label -> owner) unless one is already taken, in which case nothing is taken
    List<String> claim(CommandDef def,
                       Map<String, String> claimed) {
        List<String> conflicts = new ArrayList<>();

        for (String label : labels(def)) {
            String owner = claimed.get(label);

            if (owner != null) {
                conflicts.add("label '" + label + "' is already used by " + owner);
            }
        }

        if (conflicts.isEmpty()) {
            String owner = "custom command '" + def.path() + "'";

            labels(def).forEach(label -> claimed.put(label, owner));
        }

        return conflicts;
    }

    private static Set<String> labels(CommandDef def) {
        Set<String> labels = new LinkedHashSet<>();

        labels.add(def.name());
        labels.addAll(def.aliases());

        return labels;
    }

    // Content

    List<String> check(CommandDef def) {
        Set<String> errors = new LinkedHashSet<>();
        Map<String, ArgDef> args = new LinkedHashMap<>();

        for (ArgDef arg : def.args()) {
            args.putIfAbsent(arg.name().toLowerCase(Locale.ROOT), arg);
        }

        for (String label : labels(def)) {
            if (ILLEGAL_LABEL.matcher(label).find()) {
                errors.add("label '" + label + "' can't contain '/', ':' or spaces");
            }
        }

        checkRequirements(def.requirements(), def.sender(), args, errors);
        checkDefaults(def, errors);
        checkActions(def.actions(), def.sender(), args, errors);

        return List.copyOf(errors);
    }

    // Requirements

    private void checkRequirements(List<Requirement> requirements,
                                   Sender sender,
                                   Map<String, ArgDef> args,
                                   Set<String> errors) {
        for (Requirement requirement : requirements) {
            List<String> message = requirement.message();

            if (message != null) {
                for (String line : message) {
                    checkRefs(line, args, errors);
                }
            }

            switch (requirement) {
                case Requirement.Conditions conditions -> {
                    for (String line : conditions.conditions()) {
                        checkRefs(line, args, errors);
                    }
                }
                case Requirement.Money money -> {
                    checkPlayerOnly("money", sender, errors);
                    checkMoney(money, args, errors);

                    if (!environment.economy().enabled()) {
                        errors.add("a 'money' requirement needs the economy module, which is disabled in modules/economy.yml");
                    }
                }
                case Requirement.Items items -> {
                    checkPlayerOnly("items", sender, errors);
                    checkItems(items, errors);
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

    private void checkMoney(Requirement.Money money,
                            Map<String, ArgDef> args,
                            Set<String> errors) {
        String amount = money.amount();

        if (amount.indexOf('%') >= 0) {
            checkRefs(amount, args, errors);
            return;
        }

        double parsed = ExprEvaluator.parseNumber(amount);

        if (!Double.isFinite(parsed) || parsed <= 0) {
            errors.add("'money: " + amount + "' must be a number above 0 or a placeholder");
        }
    }

    private void checkItems(Requirement.Items items,
                            Set<String> errors) {
        for (ItemRule rule : items.items()) {
            for (String material : rule.match().materials()) {
                if (Material.getMaterial(material.toUpperCase(Locale.ROOT)) == null) {
                    errors.add("unknown material '" + material + "' in an items requirement");
                }
            }
        }
    }

    // a default is read like a typed value (a DURATION's in seconds), unless it needs the server to resolve
    private void checkDefaults(CommandDef def,
                               Set<String> errors) {
        for (ArgDef arg : def.args()) {
            String fallback = arg.defaultValue();

            if (fallback == null
                    || fallback.isBlank()
                    || fallback.indexOf('%') >= 0
                    || arg.type().isPlayer()
                    || arg.type() == ArgType.WORLD) {
                continue;
            }

            if (ArgParser.readText(arg, fallback, environment.durations(), true) == null) {
                errors.add("arg '" + arg.name() + "' has a default '" + fallback + "' that isn't valid for its type or min/max"
                        + (arg.type() == ArgType.DURATION ? " (a DURATION default is a number of seconds)" : ""));
            }
        }
    }

    // Actions

    private void checkActions(List<ActionNode> nodes,
                              Sender sender,
                              Map<String, ArgDef> args,
                              Set<String> errors) {
        for (ActionNode node : nodes) {
            switch (node) {
                case ActionNode.Line line -> checkLine(line.raw(), sender, args, errors);
                case ActionNode.Conditional conditional -> {
                    for (String condition : conditional.conditions()) {
                        checkRefs(condition, args, errors);
                    }

                    checkActions(conditional.actions(), sender, args, errors);
                    checkActions(conditional.orElse(), sender, args, errors);
                }
                case ActionNode.Each each -> {
                    checkEach(each, args, errors);
                    checkActions(each.actions(), sender, args, errors);
                }
                case ActionNode.Random random -> {
                    for (ActionNode.Branch branch : random.branches()) {
                        for (String condition : branch.conditions()) {
                            checkRefs(condition, args, errors);
                        }

                        checkActions(branch.actions(), sender, args, errors);
                    }
                }
            }
        }
    }

    private void checkEach(ActionNode.Each each,
                           Map<String, ArgDef> args,
                           Set<String> errors) {
        ArgDef arg = args.get(each.arg().toLowerCase(Locale.ROOT));

        if (arg == null) {
            errors.add("'each: " + each.arg() + "' has no matching arg" + knownArgs(args));
        } else if (!arg.type().isPlayer()) {
            errors.add("'each: " + arg.name() + "' needs a player arg (ONLINE_PLAYER or DATABASE_PLAYER), but it is "
                    + arg.type());
        }
    }

    private void checkLine(String raw,
                           Sender sender,
                           Map<String, ArgDef> args,
                           Set<String> errors) {
        checkRefs(raw, args, errors);

        Line line = Line.parse(raw);

        if (line == null) {
            errors.add("malformed action '" + raw + "' - expected it to start with '[key]'");
            return;
        }

        if (!environment.actionExists().test(line.key())) {
            errors.add("unknown action '[" + line.key() + "]'");
            return;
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
    private void checkConsole(String text,
                              Map<String, ArgDef> args,
                              Set<String> errors) {
        Matcher matcher = ARG_REF.matcher(text);

        while (matcher.find()) {
            if (matcher.group(2) != null) {
                continue;
            }

            ArgDef arg = args.get(matcher.group(1).toLowerCase(Locale.ROOT));

            if (arg != null && arg.type() == ArgType.TEXT) {
                errors.add("[console] can't use %arg_" + matcher.group(1) + "%, a TEXT arg can carry a whole command "
                        + "(use a STRING arg)");
            }
        }
    }

    private void checkOpen(String params,
                           Set<String> errors) {
        String gui = ActionTokens.parse(params).get("gui");

        if (gui == null || gui.isBlank()) {
            errors.add("[open] action requires 'gui:<id>'");
            return;
        }

        if (gui.indexOf('%') < 0 && !environment.guiEnabled().test(gui)) {
            errors.add("[open] action points at gui '" + gui + "', which isn't a registered/enabled GUI");
        }
    }

    private void checkVariable(String params,
                               Sender sender,
                               Set<String> errors) {
        Map<String, String> tokens = ActionTokens.parse(params);
        String key = tokens.get("key");

        if (key == null || key.isBlank()) {
            errors.add("[variable] action requires 'key:<variable>'");
            return;
        }

        if (key.indexOf('%') >= 0) {
            return;
        }

        Optional<VariableDefinition> definition = environment.variables().definition(key);

        if (definition.isEmpty()) {
            errors.add("[variable] action references unknown variable '" + key + "'");
            return;
        }

        if (WRITES.stream().filter(tokens::containsKey).count() != 1) {
            errors.add("[variable] action requires exactly one of 'set:', 'add:', 'subtract:', 'reset:true' or 'toggle:true'");
            return;
        }

        // a player variable belongs to the target, or to the sender (who can't be the console); a global one to nobody
        boolean owned = tokens.containsKey("target")
                || (definition.get().scope() == VariableScope.PLAYER && sender != Sender.CONSOLE);

        environment.variables().refusal(key, owned, probe(tokens)).ifPresent(reason ->
                errors.add("[variable] action can't write '" + key + "': " + reason));
    }

    // the write as far as it is known when the file loads. A value with a placeholder in it is only known when the
    // command runs: a reset (valid for every type) then stands in, so that who owns the variable is still checked
    private static VariableWrite probe(Map<String, String> tokens) {
        String set = tokens.get("set");
        String add = tokens.get("add");
        String subtract = tokens.get("subtract");

        if (set != null && set.indexOf('%') < 0) {
            return new VariableWrite.Set(set);
        }

        if (add != null && add.indexOf('%') < 0) {
            return new VariableWrite.Add(ExprEvaluator.parseNumber(add));
        }

        if (subtract != null && subtract.indexOf('%') < 0) {
            return new VariableWrite.Subtract(ExprEvaluator.parseNumber(subtract));
        }

        return tokens.containsKey("toggle")
                ? new VariableWrite.Toggle()
                : new VariableWrite.Reset();
    }

    private void checkAnnounce(String params,
                               Set<String> errors) {
        String id = ActionTokens.parse(params).get("id");

        if (id == null || id.isBlank()) {
            errors.add("[announce] action requires 'id:<announcement>'");
            return;
        }

        if (id.indexOf('%') < 0 && !environment.announcements().keys().contains(id)) {
            errors.add("[announce] action references unknown announcement '" + id + "'");
        }
    }

    // %arg_x% references

    private void checkRefs(String text,
                           Map<String, ArgDef> args,
                           Set<String> errors) {
        Matcher matcher = ARG_REF.matcher(text);

        while (matcher.find()) {
            String problem = refProblem(matcher.group(1), matcher.group(2) != null, args);

            if (problem != null) {
                errors.add(problem);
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
                    ? "placeholder %arg_" + body + ":...% needs a player arg (ONLINE_PLAYER or DATABASE_PLAYER), but '"
                      + exact.name() + "' is " + exact.type()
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
        if (args.isEmpty()) {
            return " (the command has no args)";
        }

        List<String> names = new ArrayList<>(args.size());

        args.values().forEach(arg -> names.add(arg.name()));

        return " (args: " + String.join(", ", names) + ")";
    }

    // an action line, seen through its =flag / !=flag prefixes and any [delay] N wrapper
    private record Line(String key,
                        String args) {

        static @Nullable Line parse(String raw) {
            String rest = raw.strip();

            while (rest.startsWith("=") || rest.startsWith("!=")) {
                int space = rest.indexOf(' ');

                if (space < 0) {
                    return null;
                }

                rest = rest.substring(space + 1).stripLeading();
            }

            int close = rest.indexOf(']');

            if (!rest.startsWith("[") || close < 0) {
                return null;
            }

            String key = rest.substring(1, close).strip().toLowerCase(Locale.ROOT);
            String args = rest.substring(close + 1).strip();

            if (key.isEmpty()) {
                return null;
            }

            if (!key.equals("delay")) {
                return new Line(key, args);
            }

            int space = args.indexOf(' ');

            return space < 0
                    ? null
                    : parse(args.substring(space + 1));
        }
    }
}