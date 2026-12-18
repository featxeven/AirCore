package com.ftxeven.aircore.module.commands;

import com.ftxeven.aircore.command.player.Selectors;
import com.ftxeven.aircore.core.action.ActionRegistry;
import com.ftxeven.aircore.core.action.ActionTokens;
import com.ftxeven.aircore.core.action.CommonActions;
import com.ftxeven.aircore.core.condition.ExprEvaluator;
import com.ftxeven.aircore.core.gui.GuiSession;
import com.ftxeven.aircore.gui.PluginGuiManager;
import com.ftxeven.aircore.module.announcements.AnnouncementsModule;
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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

// The actions a custom command can run
final class CommandActions {

    private static final CompletableFuture<Void> DONE = CompletableFuture.completedFuture(null);
    private static final String TO = "to:";
    private static final String ID = "id:";
    private static final List<String> ADDRESSED = List.of(
            "message",
            "sound",
            "actionbar",
            "subtitle",
            "title",
            "bossbar");

    // run by the dispatcher itself, so they aren't in the registry
    private static final Set<String> BUILT_IN = Set.of("requirement", "delay");

    private final ActionRegistry<CommandActionContext> registry = new ActionRegistry<>();
    private final PluginGuiManager guis;
    private final PlayerService players;
    private final Selectors selectors;
    private final VariablesModule variables;
    private final VariableFeedback variableFeedback;
    private final AnnouncementsModule announcements;

    CommandActions(PluginGuiManager guis,
                   PlayerService players,
                   Selectors selectors,
                   VariablesModule variables,
                   VariableFeedback variableFeedback,
                   AnnouncementsModule announcements) {
        this.guis = guis;
        this.players = players;
        this.selectors = selectors;
        this.variables = variables;
        this.variableFeedback = variableFeedback;
        this.announcements = announcements;

        CommonActions.register(registry);

        ADDRESSED.forEach(key -> registry.register(key, addressed(registry.get(key))));
        registry.register("broadcast", expanded(registry.get("broadcast")));
        registry.registerAwaited("open", this::open);
        registry.registerAwaited("variable", this::variable);
        registry.register("announce", this::announce);
    }

    ActionRegistry<CommandActionContext> registry() {
        return registry;
    }

    // whether a line can start with [key]
    boolean knows(String key) {
        return BUILT_IN.contains(key) || registry.get(key) != null;
    }

    // Wrappers

    // %arg_x:papi% is read first, and times are read in seconds. "to:<real name|all selector> ..." shows it to someone
    // else instead of the sender, only to players online. A 'to:' that is empty shows it to nobody: it never falls
    // back to the sender
    private ActionRegistry.Handler<CommandActionContext> addressed(ActionRegistry.Handler<? super CommandActionContext> handler) {
        return (context, args) -> {
            CommandActionContext timed = context.inSeconds();
            int space = args.indexOf(' ');
            String first = space < 0 ? args : args.substring(0, space);

            if (!first.regionMatches(true, 0, TO, 0, TO.length())) {
                handler.execute(timed, timed.expand(args));
                return;
            }

            String text = space < 0 ? "" : timed.expand(args.substring(space + 1).stripLeading());

            for (Player recipient : recipients(timed.resolve(first.substring(TO.length())).trim())) {
                handler.execute(timed.to(recipient), text);
            }
        };
    }

    private static ActionRegistry.Handler<CommandActionContext> expanded(ActionRegistry.Handler<? super CommandActionContext> handler) {
        return (context, args) -> handler.execute(context, context.expand(args));
    }

    private List<Player> recipients(String typed) {
        if (typed.isEmpty()) {
            return List.of();
        }

        if (selectors.isAll(typed)) {
            return List.copyOf(Bukkit.getOnlinePlayers());
        }

        Player online = Bukkit.getPlayerExact(typed);

        return online != null ? List.of(online) : List.of();
    }

    // [open] gui:<id> [page:N] [target:<real name>]  -  opens a GUI for the sender, target being who it is about
    private CompletableFuture<Void> open(CommandActionContext context,
                                         String args) {
        if (!(context.sender() instanceof Player viewer)) {
            return DONE;
        }

        Map<String, String> params = ActionTokens.parse(args);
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

    // [variable] key:<variable> set:<value> | add:<n> | subtract:<n> | reset:true | toggle:true [target:<real name>] [silent:true]
    // A player variable belongs to the target, or to the sender without one. A target who is online and isn't the
    // sender is told with the lines of /aircore variable, unless it is silent (the -s of that command)
    private CompletableFuture<Void> variable(CommandActionContext context,
                                             String args) {
        Map<String, String> params = ActionTokens.parse(args);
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
                    + "'subtract:', 'reset:true' or 'toggle:true', got '" + args + "' - it will not do anything until this is fixed");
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

            context.logger().warning("[variable] action on " + context.origin() + " tried to write player-scoped variable '"
                    + key + "' outside of a player context - it will not do anything until this is fixed");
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

    // writes, then (on the sender's thread) tells the owner. A refused write is already logged by the engine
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

    // [announce] id:<announcement> "arg" "arg"  -  the quoted texts are the arguments, read like /aircore announcement
    // trigger does. The template is read before its placeholders are filled in, so typed text can't add or replace
    // the id. It is shown like any message, so typed tags are escaped
    private void announce(CommandActionContext context,
                          String args) {
        List<String> tokens = new ArrayList<>(ActionTokens.split(args));
        String id = tokens.stream()
                .filter(token -> token.startsWith(ID))
                .findFirst()
                .orElse(ID);

        tokens.remove(id);

        announcements.trigger(
                context.resolve(ActionTokens.unquote(id.substring(ID.length()))).trim(),
                AnnouncementsModule.parseArgs(tokens.toArray(String[]::new), 0).stream()
                        .map(context::display)
                        .toList());
    }

    // Players

    // runs 'then' on the sender's thread with the uuid of the player a real name belongs to. Nobody by that name
    // does nothing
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