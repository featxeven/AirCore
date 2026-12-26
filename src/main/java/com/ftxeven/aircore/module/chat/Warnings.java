package com.ftxeven.aircore.module.chat;

import com.ftxeven.aircore.module.ModuleContext;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.service.player.PlayerNames;
import com.ftxeven.aircore.core.util.Scheduler;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

// violations add up, and reaching a step runs its actions
final class Warnings {

    // 'fired' is the highest step already run
    private record State(int count,
                         long last,
                         int fired) {}

    private final ModuleContext context;
    private final ChatConfig config;
    private final Map<UUID, State> states = new ConcurrentHashMap<>();

    Warnings(ModuleContext context) {
        this.context = context;
        this.config = context.configs().chat();
    }

    void add(Player player,
             String filter,
             boolean blocked) {
        ChatConfig.WarningSettings rules = config.warnings();
        int weight = rules.weights().getOrDefault(filter, 1);

        if (!rules.enabled() || rules.steps().isEmpty() || weight <= 0
                || !blocked && !rules.countReplacements()
                || player.hasPermission(Permissions.Bypass.WARNINGS)) {
            return;
        }

        UUID uuid = player.getUniqueId();
        long now = System.currentTimeMillis();

        State state = states.compute(uuid, (ignored, old) -> {
            boolean fresh = old == null
                    || rules.resetAfter() > 0 && now - old.last() > rules.resetAfter() * 1000L;
            int count = (fresh ? 0 : old.count()) + weight;

            return new State(
                    rules.maxCount() >= 0 ? Math.min(count, rules.maxCount()) : count,
                    now,
                    fresh ? 0 : old.fired());
        });

        Integer due = due(rules, state);

        if (due == null) {
            return;
        }

        ChatConfig.Step step = rules.steps().get(due);

        if (step.resetOnTrigger()) {
            states.remove(uuid);
        } else {
            states.put(uuid, new State(state.count(), state.last(), due));
        }

        run(player, step, Map.of(
                "count", String.valueOf(state.count()),
                "step", String.valueOf(rules.steps().headMap(due, true).size()),
                "total_steps", String.valueOf(rules.steps().size())));
    }

    void quit(UUID uuid) {
        states.remove(uuid);
    }

    // Internals

    // the next step reached, or the last one again every 'repeat-last-step' past it
    private static @Nullable Integer due(ChatConfig.WarningSettings rules,
                                         State state) {
        Integer next = rules.steps().higherKey(state.fired());

        if (next != null) {
            return next <= state.count() ? next : null;
        }

        int past = state.count() - rules.steps().lastKey();
        int every = rules.repeatLastStep();

        return every > 0 && past > 0 && past % every == 0 ? rules.steps().lastKey() : null;
    }

    private void run(Player player,
                     ChatConfig.Step step,
                     Map<String, String> counts) {
        context.actions().run(step.actions(), context.scope(player, "chat warning").put(counts));

        if (step.staff().isEmpty()) {
            return;
        }

        PlayerNames.Name name = context.services().names().cached(player);

        for (Player staff : Bukkit.getOnlinePlayers()) {
            Scheduler.runEntity(staff, () -> {
                if (staff.hasPermission(Permissions.Access.NOTIFY_WARNINGS)) {
                    context.actions().run(step.staff(), context.scope(staff, "chat warning notice")
                            .put(counts)
                            .put(values -> name.writeTo(values, "player"))
                            .put("player_uuid", player.getUniqueId().toString()));
                }
            });
        }
    }
}