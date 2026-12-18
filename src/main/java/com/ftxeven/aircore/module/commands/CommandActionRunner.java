package com.ftxeven.aircore.module.commands;

import com.ftxeven.aircore.core.action.ActionDispatcher;
import com.ftxeven.aircore.core.condition.ConditionEvaluator;
import com.ftxeven.aircore.database.repository.PlayerRepository;
import com.ftxeven.aircore.module.WeightedRandom;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.ActionNode;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.CommandDef;
import com.ftxeven.aircore.service.PlayerService;
import com.ftxeven.aircore.util.Messenger;
import com.ftxeven.aircore.util.Scheduler;
import org.bukkit.command.CommandSender;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.logging.Logger;

// Runs the actions of a command: a line goes through the dispatcher, a block (conditions, each, random) is walked here.
// Each step waits for the one before it, so a block sees what the lines above it did. A failed step completes the
// future exceptionally, for whoever started the run to report
final class CommandActionRunner {

    // players an 'each' block gets through per round, so a SERVER selector is spread over several ticks
    private static final int EACH_CHUNK = 100;
    private static final CompletableFuture<Void> DONE = CompletableFuture.completedFuture(null);
    private static final CompletableFuture<Boolean> PROCEED = CompletableFuture.completedFuture(true);

    private final ActionDispatcher<CommandActionContext> dispatcher;
    private final ConditionEvaluator conditions;
    private final Messenger messenger;
    private final PlayerService players;
    private final Logger logger;

    CommandActionRunner(ActionDispatcher<CommandActionContext> dispatcher,
                        ConditionEvaluator conditions,
                        Messenger messenger,
                        PlayerService players,
                        Logger logger) {
        this.dispatcher = dispatcher;
        this.conditions = conditions;
        this.messenger = messenger;
        this.players = players;
        this.logger = logger;
    }

    Map<String, String> base(CommandSender sender,
                             String label) {
        return CommandActionContext.base(sender, label, players);
    }

    CommandActionContext context(CommandDef def,
                                 CommandSender sender,
                                 Map<String, String> base,
                                 ArgParser.Result.Parsed args) {
        return CommandActionContext.of(sender, base, args, def.path(), messenger, logger);
    }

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
            case ActionNode.Line line -> dispatcher.run(List.of(line.raw()), context);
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

    // Each

    // One chunk per round: the names are loaded off-thread, the actions then run on the sender's own thread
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
}