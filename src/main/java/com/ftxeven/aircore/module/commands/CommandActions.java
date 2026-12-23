package com.ftxeven.aircore.module.commands;

import com.ftxeven.aircore.core.action.ActionEngine;
import com.ftxeven.aircore.core.action.ActionHandler;
import com.ftxeven.aircore.core.action.ActionScope;
import com.ftxeven.aircore.core.action.CommonActions;
import com.ftxeven.aircore.core.command.argument.Targets;
import com.ftxeven.aircore.core.condition.ConditionEvaluator;
import com.ftxeven.aircore.core.condition.ExprEvaluator;
import com.ftxeven.aircore.core.gui.GuiSession;
import com.ftxeven.aircore.core.gui.action.ActionArgs;
import com.ftxeven.aircore.database.repository.PlayerRepository;
import com.ftxeven.aircore.gui.PluginGuiManager;
import com.ftxeven.aircore.module.WeightedRandom;
import com.ftxeven.aircore.module.announcements.AnnouncementsModule;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.ActionNode;
import com.ftxeven.aircore.module.variables.VariableFeedback;
import com.ftxeven.aircore.module.variables.VariableWrite;
import com.ftxeven.aircore.module.variables.VariablesConfig.VariableDefinition;
import com.ftxeven.aircore.module.variables.VariablesConfig.VariableScope;
import com.ftxeven.aircore.module.variables.VariablesModule;
import com.ftxeven.aircore.service.PlayerService;
import com.ftxeven.aircore.util.Scheduler;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.logging.Logger;

// What a custom command can do, and how its tree of actions runs: a line goes through the engine, a block
// (conditions, each, random) is walked here. Each step waits for the one before it
final class CommandActions {

    // players an 'each' block gets through per round, so a SERVER selector is spread over several ticks
    private static final int EACH_CHUNK = 100;
    private static final CompletableFuture<Void> DONE = CompletableFuture.completedFuture(null);
    private static final CompletableFuture<Boolean> PROCEED = CompletableFuture.completedFuture(true);
    private static final String TO = "to:";
    private static final String ID = "id:";

    private final ActionEngine<CommandActionContext> engine;
    private final ConditionEvaluator conditions;
    private final PluginGuiManager guis;
    private final PlayerService players;
    private final Targets targets;
    private final VariablesModule variables;
    private final VariableFeedback variableFeedback;
    private final AnnouncementsModule announcements;

    CommandActions(ConditionEvaluator conditions,
                   PluginGuiManager guis,
                   PlayerService players,
                   Targets targets,
                   VariablesModule variables,
                   VariableFeedback variableFeedback,
                   AnnouncementsModule announcements,
                   Logger logger) {
        this.engine = new ActionEngine<>(conditions, logger);
        this.conditions = conditions;
        this.guis = guis;
        this.players = players;
        this.targets = targets;
        this.variables = variables;
        this.variableFeedback = variableFeedback;
        this.announcements = announcements;

        CommonActions.ALL.forEach((key, action) -> engine.register(key, adapt(key, action)));
        engine.register("open", ActionHandler.awaited(this::open));
        engine.register("variable", ActionHandler.awaited(this::variable));
        engine.register("announce", this::announce);
    }

    // whether a line can start with [key]
    boolean knows(String key) {
        return engine.knows(key);
    }

    // Running

    // [requirement] skips the rest of the list it is written in, which inside a block is that block's list
    CompletableFuture<Void> run(List<ActionNode> nodes,
                                CommandActionContext context) {
        return from(nodes, 0, context);
    }

    private CompletableFuture<Void> from(List<ActionNode> nodes,
                                         int index,
                                         CommandActionContext context) {
        if (index >= nodes.size()) {
            return DONE;
        }

        return step(nodes.get(index), context)
                .thenCompose(proceed -> proceed ? from(nodes, index + 1, context) : DONE);
    }

    // completes with false when the rest of the list is to be skipped
    private CompletableFuture<Boolean> step(ActionNode node,
                                            CommandActionContext context) {
        return switch (node) {
            case ActionNode.Line line -> engine.step(line.raw(), context);
            case ActionNode.Conditional conditional -> {
                boolean passed = conditions.evaluate(conditional.conditions(), context.placeholderResolver());

                yield proceed(run(passed ? conditional.actions() : conditional.orElse(), context));
            }
            case ActionNode.Random random -> {
                Function<String, String> resolver = context.placeholderResolver();
                List<ActionNode.Branch> eligible = random.branches().stream()
                        .filter(branch -> conditions.evaluate(branch.conditions(), resolver))
                        .toList();

                yield eligible.isEmpty()
                        ? PROCEED
                        : proceed(run(WeightedRandom.pick(eligible, ActionNode.Branch::weight).actions(), context));
            }
            case ActionNode.Each each -> {
                CompletableFuture<Void> finished = new CompletableFuture<>();

                eachFrom(each, context.args().players(each.arg()), 0, context, finished);

                yield proceed(finished);
            }
        };
    }

    private static CompletableFuture<Boolean> proceed(CompletableFuture<Void> run) {
        return run.thenApply(ignored -> true);
    }

    // one chunk per round: names are loaded off-thread, actions then run on the sender's own thread
    private void eachFrom(ActionNode.Each each,
                          List<UUID> members,
                          int from,
                          CommandActionContext context,
                          CompletableFuture<Void> finished) {
        if (from >= members.size()) {
            finished.complete(null);
            return;
        }

        List<UUID> chunk = members.subList(from, Math.min(members.size(), from + EACH_CHUNK));

        Scheduler.runAsync(() -> {
            Map<UUID, PlayerRepository.Identity> identities;

            try {
                identities = players.identities(chunk);
            } catch (RuntimeException e) {
                finished.completeExceptionally(e);
                return;
            }

            Scheduler.runTargetAware(context.sender(), () -> member(each, chunk, identities, 0, context)
                    .whenComplete((ignored, error) -> {
                        if (error != null) {
                            finished.completeExceptionally(error);
                        } else {
                            eachFrom(each, members, from + chunk.size(), context, finished);
                        }
                    }));
        });
    }

    private CompletableFuture<Void> member(ActionNode.Each each,
                                           List<UUID> chunk,
                                           Map<UUID, PlayerRepository.Identity> identities,
                                           int index,
                                           CommandActionContext context) {
        if (index >= chunk.size()) {
            return DONE;
        }

        PlayerRepository.Identity identity = identities.get(chunk.get(index));
        CompletableFuture<Void> round = DONE;

        if (identity != null) {
            Map<String, String> names = new LinkedHashMap<>();

            players.formatDisplayName(names, "target", identity);
            round = run(each.actions(), context.with(names));
        }

        return round.thenCompose(ignored -> member(each, chunk, identities, index + 1, context));
    }

    // Common actions, as custom commands run them

    private ActionHandler<CommandActionContext> adapt(String key,
                                                      ActionHandler<ActionScope> action) {
        return switch (key) {
            case "message", "sound", "actionbar", "subtitle", "title", "bossbar" -> addressed(action);
            case "broadcast" -> (context, args) -> action.execute(context, context.expand(args));
            default -> ActionHandler.awaited(action::start);
        };
    }

    // times are read in seconds. "to:<real name|all selector> ..." shows it to someone else instead of the sender,
    // only to players online. A 'to:' that is empty shows it to nobody
    private ActionHandler<CommandActionContext> addressed(ActionHandler<ActionScope> action) {
        return (context, args) -> {
            CommandActionContext timed = context.inSeconds();
            int space = args.indexOf(' ');
            String first = space < 0 ? args : args.substring(0, space);

            if (!first.regionMatches(true, 0, TO, 0, TO.length())) {
                action.execute(timed, timed.expand(args));
                return;
            }

            String text = space < 0 ? "" : timed.expand(args.substring(space + 1).stripLeading());

            for (Player recipient : recipients(timed.resolve(first.substring(TO.length())).trim())) {
                action.execute(timed.to(recipient), text);
            }
        };
    }

    private List<Player> recipients(String typed) {
        if (typed.isEmpty()) {
            return List.of();
        }

        if (targets.matches(Targets.Selector.ALL, typed)) {
            return List.copyOf(Bukkit.getOnlinePlayers());
        }

        Player online = Bukkit.getPlayerExact(typed);

        return online != null ? List.of(online) : List.of();
    }

    // Own actions

    // [open] gui:<id> [page:N] [target:<real name>]
    private CompletableFuture<Void> open(CommandActionContext context,
                                         String args) {
        if (!(context.sender() instanceof Player viewer)) {
            return DONE;
        }

        Map<String, String> params = ActionArgs.parse(args);
        String gui = context.resolve(params.getOrDefault("gui", "")).trim();
        Map<String, Object> attributes = new HashMap<>();

        if (params.containsKey("page")) {
            attributes.put(GuiSession.ATTR_PAGE, page(context, params.get("page")));
        }

        if (!params.containsKey("target")) {
            guis.openMenu(viewer, context.path(), gui, attributes);
            return DONE;
        }

        String target = context.resolve(params.get("target")).trim();

        return target.isEmpty()
                ? DONE
                : withPlayer(context, "open", target, uuid -> {
            guis.openForTarget(viewer, context.path(), gui, uuid, attributes);

            return DONE;
        });
    }

    private static int page(CommandActionContext context,
                            String raw) {
        String typed = context.resolve(raw).trim();

        try {
            return Math.max(1, Integer.parseInt(typed));
        } catch (NumberFormatException e) {
            context.logger().warning("[open] action on " + context.origin() + " has an invalid 'page:" + typed
                    + "' - using the first page");

            return 1;
        }
    }

    // [variable] key:<variable> set:<value> | add:<n> | subtract:<n> | reset:true | toggle:true
    //            [target:<real name>] [silent:true]
    private CompletableFuture<Void> variable(CommandActionContext context,
                                             String args) {
        Map<String, String> params = ActionArgs.parse(args);
        String key = context.resolve(params.getOrDefault("key", "")).trim();
        Optional<VariableDefinition> definition = variables.definition(key);

        if (definition.isEmpty()) {
            context.logger().warning("[variable] action on " + context.origin() + " references unknown variable '" + key
                    + "' - it will not do anything until this is fixed");
            return DONE;
        }

        VariableWrite write = VariableWrite.of(
                number(context, params.get("add")),
                number(context, params.get("subtract")),
                params.containsKey("set") ? context.resolve(params.get("set")) : null,
                flag(context, params, "reset"),
                flag(context, params, "toggle"));

        if (write == null) {
            context.logger().warning("[variable] action on " + context.origin() + " requires 'set:', 'add:', "
                    + "'subtract:', 'reset:true' or 'toggle:true', got '" + args
                    + "' - it will not do anything until this is fixed");
            return DONE;
        }

        boolean silent = flag(context, params, "silent");

        if (definition.get().scope() == VariableScope.GLOBAL) {
            return apply(context, key, null, write, silent);
        }

        if (!params.containsKey("target")) {
            if (context.sender() instanceof Player player) {
                return apply(context, key, player.getUniqueId(), write, silent);
            }

            context.logger().warning("[variable] action on " + context.origin() + " tried to write player-scoped "
                    + "variable '" + key + "' outside of a player context - it will not do anything until this is fixed");
            return DONE;
        }

        String target = context.resolve(params.get("target")).trim();

        return target.isEmpty()
                ? DONE
                : withPlayer(context, "variable", target, owner -> apply(context, key, owner, write, silent));
    }

    private static @Nullable Double number(CommandActionContext context,
                                           @Nullable String raw) {
        return raw == null
                ? null
                : ExprEvaluator.parseNumber(context.resolve(raw));
    }

    private static boolean flag(CommandActionContext context,
                                Map<String, String> params,
                                String name) {
        return params.containsKey(name) && Boolean.parseBoolean(context.resolve(params.get(name)).trim());
    }

    // writes, then (on the sender's thread) tells the owner
    private CompletableFuture<Void> apply(CommandActionContext context,
                                          String key,
                                          @Nullable UUID owner,
                                          VariableWrite write,
                                          boolean silent) {
        CompletableFuture<Void> finished = new CompletableFuture<>();

        Scheduler.continueOn(context.sender(), variables.write(key, owner, write), (result, error) -> {
            if (error != null) {
                finished.completeExceptionally(error);
                return;
            }

            if (result.applied() && owner != null && !silent) {
                variableFeedback.notifyOwner(context.sender(), owner, key, write, result.value());
            }

            finished.complete(null);
        });

        return finished;
    }

    // [announce] id:<announcement> "arg" "arg". The template is read before its placeholders are filled in, so typed
    // text can't add or replace the id
    private void announce(CommandActionContext context,
                          String args) {
        List<String> tokens = new ArrayList<>(ActionArgs.split(args));
        String id = tokens.stream()
                .filter(token -> token.startsWith(ID))
                .findFirst()
                .orElse(ID);

        tokens.remove(id);

        announcements.trigger(
                context.resolve(ActionArgs.unquote(id.substring(ID.length()))).trim(),
                AnnouncementsModule.parseArgs(tokens.toArray(String[]::new), 0).stream()
                        .map(context::render)
                        .toList());
    }

    // runs 'then' on the sender's thread with the uuid of the player a real name belongs to
    private CompletableFuture<Void> withPlayer(CommandActionContext context,
                                               String action,
                                               String realName,
                                               Function<UUID, CompletableFuture<Void>> then) {
        CompletableFuture<Optional<UUID>> found = new CompletableFuture<>();

        Scheduler.continueOn(context.sender(), players.findUuidByRealName(realName), (uuid, error) -> {
            if (error != null) {
                found.completeExceptionally(error);
            } else {
                found.complete(uuid);
            }
        });

        return found.thenCompose(uuid -> {
            if (uuid.isPresent()) {
                return then.apply(uuid.get());
            }

            context.logger().warning("[" + action + "] action on " + context.origin() + " has a target '" + realName
                    + "' that has never joined - it will not do anything");

            return DONE;
        });
    }
}