package com.ftxeven.aircore.command.admin;

import com.ftxeven.aircore.AirCore;
import com.ftxeven.aircore.command.Feedback;
import com.ftxeven.aircore.core.command.argument.FlagTokens;
import com.ftxeven.aircore.core.command.argument.Targets;
import com.ftxeven.aircore.core.command.argument.Targets.Known;
import com.ftxeven.aircore.core.condition.ExprEvaluator;
import com.ftxeven.aircore.module.variables.VariableFeedback;
import com.ftxeven.aircore.module.variables.VariablesConfig.VariableDefinition;
import com.ftxeven.aircore.module.variables.VariablesConfig.VariableScope;
import com.ftxeven.aircore.module.variables.VariablesConfig.VariableType;
import com.ftxeven.aircore.module.variables.VariablesModule;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.*;

final class VariableCommand extends Subcommand {

    private static final String LANG = "general.commands.variables.";
    private static final String SILENT = "-s";

    // 'playerIndex' is where the player goes, so everything before it is required
    private enum Action {
        GET(2),
        SET(3),
        ADD(3),
        RESET(2),
        TOGGLE(2),
        LIST(1);

        private final int playerIndex;

        Action(int playerIndex) {
            this.playerIndex = playerIndex;
        }

        String key() {
            return name().toLowerCase(Locale.ROOT);
        }

        static Optional<Action> of(String typed) {
            return Arrays.stream(values()).filter(action -> action.key().equalsIgnoreCase(typed)).findFirst();
        }
    }

    private final AirCore plugin;
    private final Targets targets;
    private final VariableFeedback notices;

    VariableCommand(AirCore plugin,
                    Feedback feedback,
                    Targets targets) {
        super(feedback, "variable", "<get|set|add|reset|toggle|list> [key] [value] [player] [-s]", Arity.atLeast(1));
        this.plugin = plugin;
        this.targets = targets;
        this.notices = new VariableFeedback(plugin.configs(), feedback);
    }

    @Override
    public void execute(Invocation invocation) {
        String[] typed = invocation.args();
        boolean silent = typed[typed.length - 1].equalsIgnoreCase(SILENT);
        String[] args = silent ? Arrays.copyOf(typed, typed.length - 1) : typed;
        Action action = args.length == 0 ? null : Action.of(args[0]).orElse(null);

        if (action == null) {
            sendUsage(invocation);
        } else if (action == Action.LIST) {
            list(invocation.sender(), args.length > 1 ? args[1] : null);
        } else {
            run(invocation.sender(), action, args, silent);
        }
    }

    // One variable

    private void run(CommandSender sender,
                     Action action,
                     String[] args,
                     boolean silent) {
        if (args.length < action.playerIndex) {
            String missing = args.length == 1 ? "key" : action == Action.ADD ? "amount" : "value";
            fail(sender, "argument.missing-argument", Map.of("argument", missing));
            return;
        }

        String key = args[1];
        String input = action.playerIndex == 3 ? args[2] : null;
        String typed = args.length > action.playerIndex ? args[action.playerIndex] : null;
        VariableDefinition variable = plugin.modules().variables().definition(key).orElse(null);

        if (variable == null) {
            fail(sender, "argument.unknown-variable", Map.of("variable", key));
            return;
        }

        if (!accepts(sender, action, key, variable, input)) {
            return;
        }

        Query query = new Query(action, key, variable, input, silent);

        if (variable.scope() == VariableScope.GLOBAL) {
            if (typed != null) {
                fail(sender, "data.not-player-scoped", Map.of("variable", key));
            } else {
                apply(sender, query, null);
            }
        } else if (typed != null) {
            targets.find(sender, typed, owner -> apply(sender, query, owner));
        } else if (sender instanceof Player player) {
            apply(sender, query, new Known(player.getUniqueId(), player.getName()));
        } else {
            fail(sender, "data.not-global-scoped", Map.of("variable", key));
        }
    }

    // tells the sender why when the action or its input doesn't fit the variable
    private boolean accepts(CommandSender sender,
                            Action action,
                            String key,
                            VariableDefinition variable,
                            @Nullable String input) {
        VariableType type = variable.type();
        boolean numeric = type == VariableType.INTEGER || type == VariableType.DOUBLE;

        if (action == Action.ADD && !numeric || action == Action.TOGGLE && type != VariableType.BOOLEAN) {
            return fail(sender, "data.wrong-type", Map.of(
                    "variable", key,
                    "type", lower(type),
                    "expected", action == Action.ADD ? "integer or double" : "boolean"
            ));
        }

        if (input == null) {
            return true;
        }

        if (numeric && Double.isNaN(ExprEvaluator.parseNumber(input))) {
            return fail(sender, "data.invalid-number", Map.of("value", input));
        }

        if (type == VariableType.BOOLEAN && FlagTokens.parseBoolean(input) == null) {
            return fail(sender, "data.invalid-boolean", Map.of());
        }

        var allowed = variable.constraints().allowedValues();

        if (type == VariableType.STRING && !allowed.isEmpty() && !allowed.contains(input)) {
            return fail(sender, "data.not-allowed-value",
                    Map.of("value", input, "allowed", String.join(", ", allowed)));
        }

        return true;
    }

    // a null 'owner' is a global variable
    private void apply(CommandSender sender,
                       Query query,
                       @Nullable Known owner) {
        VariablesModule module = plugin.modules().variables();
        UUID uuid = owner == null ? null : owner.uuid();
        String key = query.key();
        String input = query.input();

        boolean applied = switch (query.action()) {
            case SET -> uuid == null ? module.set(key, input) : module.set(uuid, key, input);
            case ADD -> {
                double amount = ExprEvaluator.parseNumber(input);
                yield uuid == null ? module.add(key, amount) : module.add(uuid, key, amount);
            }
            case RESET -> uuid == null ? module.reset(key) : module.reset(uuid, key);
            case TOGGLE -> uuid == null ? module.toggle(key) : module.toggle(uuid, key);
            case GET, LIST -> true;
        };

        String fallback = query.variable().defaultValue();

        if (!applied) {
            String rejected = query.action() == Action.RESET ? fallback : input != null ? input : key;
            fail(sender, "argument.invalid-argument", Map.of("value", rejected, "argument", key));
            return;
        }

        String value = query.action() == Action.RESET ? fallback : read(module, uuid, key).orElse(fallback);
        report(sender, query, owner, value);
    }

    // the line for the sender, then the one for the player whose value changed
    private void report(CommandSender sender,
                        Query query,
                        @Nullable Known owner,
                        String value) {
        Action action = query.action();
        boolean self = owner != null && sender instanceof Player player && player.getUniqueId().equals(owner.uuid());
        boolean other = owner != null && !self;
        Map<String, String> placeholders = new LinkedHashMap<>(Map.of("variable", query.key()));
        String line;

        if (action == Action.TOGGLE) {
            line = (Boolean.parseBoolean(value) ? "enabled" : "disabled") + (other ? "-for" : self ? "" : "-global");
        } else {
            line = other ? "other" : self ? "self" : "global";
            placeholders.put("value", value);

            if (action == Action.ADD) {
                placeholders.put("amount", query.input());
            }
        }

        Map<String, String> shown = new LinkedHashMap<>(placeholders);

        if (other) {
            shown.put("target", owner.name());
        }

        feedback.send(sender, LANG + action.key() + "." + line, shown);

        if (!other || query.silent() || action == Action.GET) {
            return;
        }

        if (action == Action.TOGGLE) {
            notices.notifyToggle(sender, owner.uuid(), Boolean.parseBoolean(value), placeholders);
        } else {
            notices.notifyWrite(sender, owner.uuid(), action.key(), placeholders);
        }
    }

    // Listing

    private void list(CommandSender sender,
                      @Nullable String typed) {
        if (typed == null) {
            sendList(sender, null);
        } else {
            targets.find(sender, typed, owner -> sendList(sender, owner.uuid()));
        }
    }

    private void sendList(CommandSender sender,
                          @Nullable UUID owner) {
        VariablesModule module = plugin.modules().variables();
        List<String> keys = new TreeSet<>(module.keys()).stream()
                .filter(key -> owner == null || module.definition(key)
                        .filter(variable -> variable.scope() == VariableScope.PLAYER)
                        .isPresent())
                .toList();

        feedback.sendList(sender, LANG + "list", "variables", keys, key -> {
            VariableDefinition variable = module.definition(key).orElseThrow();
            Optional<String> stored = owner != null || variable.scope() == VariableScope.GLOBAL
                    ? read(module, owner, key)
                    : Optional.empty();

            return feedback.render(sender, LANG + "list.entry", Map.of(
                    "variable", key,
                    "type", lower(variable.type()),
                    "scope", lower(variable.scope()),
                    "value", stored.orElse(variable.defaultValue())
            ));
        });
    }

    @Override
    protected Collection<String> suggestions(CommandSender sender,
                                             String[] args) {
        if (args.length == 1) {
            return Arrays.stream(Action.values()).map(Action::key).toList();
        }

        Action action = Action.of(args[0]).orElse(null);

        if (action == null) {
            return List.of();
        }

        VariablesModule module = plugin.modules().variables();

        if (args.length == 2 && action != Action.LIST) {
            return List.copyOf(module.keys());
        }

        int current = args.length - 1;
        boolean silenceable = action != Action.GET && action != Action.LIST && module.definition(args[1])
                .filter(variable -> variable.scope() != VariableScope.GLOBAL)
                .isPresent();

        if (current == action.playerIndex) {
            List<String> names = new ArrayList<>(onlineNames());

            if (silenceable) {
                names.add(SILENT);
            }

            return names;
        }

        boolean afterPlayer = silenceable && current == action.playerIndex + 1
                && !args[action.playerIndex].equalsIgnoreCase(SILENT);

        return afterPlayer ? List.of(SILENT) : List.of();
    }

    // Helpers

    // always false, so a check can return it
    private boolean fail(CommandSender sender,
                         String key,
                         Map<String, String> placeholders) {
        feedback.send(sender, LANG + "errors." + key, placeholders);
        return false;
    }

    private static Optional<String> read(VariablesModule module,
                                         @Nullable UUID owner,
                                         String key) {
        return owner == null ? module.get(key) : module.get(owner, key);
    }

    private static String lower(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    // one read or write, kept while an offline player is looked up
    private record Query(Action action,
                         String key,
                         VariableDefinition variable,
                         @Nullable String input,
                         boolean silent) {}
}