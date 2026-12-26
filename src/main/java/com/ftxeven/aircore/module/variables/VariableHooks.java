package com.ftxeven.aircore.module.variables;

import com.ftxeven.aircore.core.action.ActionList;
import com.ftxeven.aircore.core.action.SenderScope;
import com.ftxeven.aircore.core.condition.ExprEvaluator;
import com.ftxeven.aircore.module.ModuleContext;
import com.ftxeven.aircore.module.variables.VariablesConfig.CustomEvent;
import com.ftxeven.aircore.module.variables.VariablesConfig.Hook;
import com.ftxeven.aircore.module.variables.VariablesConfig.VariableDefinition;
import com.ftxeven.aircore.core.util.Scheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

// runs variables' hooks, and owns the timers and custom events that trigger them
final class VariableHooks {

    private static final int MAX_DEPTH = 8; // hooks writing each other forever

    // what a hook's run knows, so '[variable]' works there without a 'key:'
    record Run(VariableDefinition variable,
               @Nullable UUID owner,
               int depth) implements SenderScope.Extras {}

    private final ModuleContext context;
    private final VariablesConfig config;
    private final VariablesModule module;
    private final Listener listener = new Listener() {};
    private final List<ScheduledTask> timers = new ArrayList<>();

    VariableHooks(ModuleContext context,
                  VariablesModule module) {
        this.context = context;
        this.config = context.configs().variables();
        this.module = module;
    }

    // Lifecycle

    void start() {
        config.variables().values().forEach(variable -> variable.intervals().forEach((seconds, actions) ->
                timers.add(Scheduler.runGlobalTimer(
                        () -> interval(variable, actions), seconds * 20L, seconds * 20L))));

        config.customEvents().forEach(this::listen);
    }

    void stop() {
        timers.forEach(ScheduledTask::cancel);
        timers.clear();
        HandlerList.unregisterAll(listener);
    }

    // Triggers

    // JOIN, QUIT, KILL and DEATH for a player, STARTUP without one
    void fire(Hook hook,
              @Nullable Player player) {
        config.variables().values().forEach(variable -> {
            ActionList actions = variable.hooks().get(hook);

            if (actions != null) {
                run(variable, actions, player, Map.of());
            }
        });
    }

    // the hook of the write itself. 'from' is the run that wrote, when an action did
    void written(VariableDefinition variable,
                 @Nullable UUID owner,
                 VariableWrite write,
                 String value,
                 @Nullable SenderScope from) {
        ActionList actions = variable.hooks().get(write.kind().hook());

        if (actions == null) {
            return;
        }

        Run before = from != null && from.extras() instanceof Run found ? found : null;
        int depth = before != null ? before.depth() + 1 : 0;

        if (depth > MAX_DEPTH) {
            context.logger().warning("Hooks on variable '" + variable.key() + "' nested more than "
                    + MAX_DEPTH + " writes deep, stopping (write loop?)");
            return;
        }

        Player online = owner != null ? Bukkit.getPlayer(owner) : null;
        CommandSender target = before != null
                ? from.sender()
                : online != null ? online : Bukkit.getConsoleSender();

        SenderScope scope = scope(new Run(variable, owner, depth), target, value);
        Double delta = write.delta();

        if (delta != null) {
            scope.put("aircore_var_" + variable.key() + "_delta", ExprEvaluator.formatNumber(delta));
        }

        if (before != null) {
            scope.inherit(from);
        }

        context.actions().run(actions, scope);
    }

    private void interval(VariableDefinition variable,
                          ActionList actions) {
        if (!variable.isPlayer()) {
            run(variable, actions, null, Map.of());
            return;
        }

        Bukkit.getOnlinePlayers().forEach(player -> run(variable, actions, player, Map.of()));
    }

    // a player variable needs a player to belong to
    private void run(VariableDefinition variable,
                     ActionList actions,
                     @Nullable Player player,
                     Map<String, String> captured) {
        if (variable.isPlayer() && player == null) {
            return;
        }

        Run run = new Run(variable, variable.isPlayer() ? player.getUniqueId() : null, 0);
        SenderScope scope = scope(
                run,
                player != null ? player : Bukkit.getConsoleSender(),
                module.value(variable, run.owner()));

        captured.forEach(scope::putTyped);
        context.actions().run(actions, scope);
    }

    private SenderScope scope(Run run,
                              CommandSender target,
                              String value) {
        String key = run.variable().key();

        return context.scope(target, "variable '" + key + "'")
                .put("aircore_var_" + key, value)
                .bossBar("variable:" + key)
                .extras(run);
    }

    // Custom events

    private void listen(String name,
                        CustomEvent custom) {
        try {
            Class<? extends Event> type = Class.forName(custom.eventClass()).asSubclass(Event.class);

            Bukkit.getPluginManager().registerEvent(type, listener, EventPriority.MONITOR, (source, event) -> {
                if (type.isInstance(event)) {
                    handle(name, custom, event);
                }
            }, context.plugin(), false);
        } catch (ClassNotFoundException | RuntimeException e) {
            context.logger().warning("Could not listen to custom event '" + name + "' ("
                    + custom.eventClass() + "): " + e);
        }
    }

    private void handle(String name,
                        CustomEvent custom,
                        Event event) {
        try {
            Player player = !custom.playerMethod().isBlank()
                    && invoke(event, custom.playerMethod()) instanceof Player found
                    ? found
                    : null;
            Map<String, String> captured = new LinkedHashMap<>();

            for (Map.Entry<String, String> field : custom.capture().entrySet()) {
                captured.put(field.getKey(), Objects.toString(invoke(event, field.getValue()), ""));
            }

            config.variables().values().forEach(variable -> {
                ActionList actions = variable.custom().get(name);

                if (actions != null) {
                    run(variable, actions, player, captured);
                }
            });
        } catch (ReflectiveOperationException e) {
            context.logger().warning("Failed to read custom event '" + name + "': " + e.getMessage());
        }
    }

    // a dotted chain of zero-arg getters
    private static @Nullable Object invoke(Object target,
                                           String chain) throws ReflectiveOperationException {
        Object current = target;

        for (String method : chain.split("\\(\\)\\.?")) {
            if (current == null || method.isBlank()) {
                return null;
            }

            current = current.getClass().getMethod(method).invoke(current);
        }

        return current;
    }
}