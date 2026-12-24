package com.ftxeven.aircore.module.variables;

import com.ftxeven.aircore.core.action.ActionEngine;
import com.ftxeven.aircore.core.action.ActionHandler;
import com.ftxeven.aircore.core.action.ActionList;
import com.ftxeven.aircore.core.action.SenderScope;
import com.ftxeven.aircore.core.condition.ExprEvaluator;
import com.ftxeven.aircore.core.gui.action.ActionArgs;
import com.ftxeven.aircore.database.cache.VariableBucket;
import com.ftxeven.aircore.database.cache.VariableStore;
import com.ftxeven.aircore.model.PlayerProfile;
import com.ftxeven.aircore.model.Variable;
import com.ftxeven.aircore.module.ModuleContext;
import com.ftxeven.aircore.module.PluginModule;
import com.ftxeven.aircore.module.variables.VariablesConfig.Hook;
import com.ftxeven.aircore.module.variables.VariablesConfig.VariableDefinition;
import com.ftxeven.aircore.service.leaderboard.LeaderboardService;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.logging.Level;

// variables' values: reading and writing them. What happens around a write is VariableHooks'
public final class VariablesModule implements PluginModule, Listener, LeaderboardService.VariableSource {

    private static final CompletableFuture<Void> DONE = CompletableFuture.completedFuture(null);

    public record WriteResult(boolean applied,
                              @Nullable String value,
                              @Nullable String reason) {}

    private final ModuleContext context;
    private final VariablesConfig config;
    private final VariableStore store;
    private final VariableHooks hooks;

    public VariablesModule(ModuleContext context) {
        this.context = context;
        this.config = context.configs().variables();
        this.store = context.plugin().cache().variables();
        this.hooks = new VariableHooks(context, this);

        store.projection(this::numeric);
        context.services().leaderboards().variables(this);
        context.actions().register("variable", ActionHandler.<SenderScope>awaited(this::action));
    }

    // Lifecycle

    @Override
    public void start() {
        load();

        if (config.orphanCheck()) {
            store.purgeOrphans(Set.copyOf(config.variables().keySet())).whenComplete((purged, failure) -> {
                if (failure != null) {
                    context.logger().warning("Could not purge orphaned variables: " + failure.getMessage());
                } else if (purged > 0) {
                    context.logger().info("Purged " + purged + " variable value(s) no longer declared in config");
                }
            });
        }

        hooks.fire(Hook.STARTUP, null);
    }

    @Override
    public void reload() {
        hooks.stop();
        load();
    }

    @Override
    public void stop() {
        hooks.stop();
        store.requestFlush();
    }

    // Players

    @Override
    public void join(Player player) {
        store.markOnline(player.getUniqueId()); // preload
    }

    @Override
    public void ready(Player player,
                      PlayerProfile profile,
                      boolean firstJoin) {
        store.markOnline(player.getUniqueId()).whenComplete((bucket, failure) -> {
            if (failure != null) {
                context.logger().warning("Skipping on-join variable hooks for " + player.getName() + ": "
                        + failure.getMessage());
            } else {
                hooks.fire(Hook.JOIN, player);
            }
        });
    }

    @Override
    public void quit(Player player) {
        hooks.fire(Hook.QUIT, player);
        store.markOffline(player.getUniqueId());
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        Player victim = event.getEntity();
        Player killer = victim.getKiller();

        hooks.fire(Hook.DEATH, victim);

        if (killer != null) {
            hooks.fire(Hook.KILL, killer);
        }
    }

    // Reads: the stored value, or the configured default

    public Optional<VariableDefinition> definition(String key) {
        return Optional.ofNullable(config.variables().get(key));
    }

    public Set<String> keys() {
        return config.variables().keySet();
    }

    // no owner for a global. Empty when unknown, or the owner's data isn't resident
    public Optional<String> get(String key,
                                @Nullable UUID owner) {
        return definition(key).flatMap(variable -> Optional.ofNullable(bucket(variable, owner))
                .map(bucket -> valueIn(bucket, variable)));
    }

    public CompletableFuture<Optional<String>> getAsync(String key,
                                                        UUID owner) {
        VariableDefinition variable = config.variables().get(key);

        return variable == null || !variable.isPlayer()
                ? CompletableFuture.completedFuture(Optional.empty())
                : store.acquire(owner).thenApply(bucket -> Optional.of(valueIn(bucket, variable)));
    }

    // what is stored for the globals (no owner) or a resident player
    public List<Variable> list(@Nullable UUID owner) {
        VariableBucket bucket = owner == null ? store.global() : store.resident(owner);

        return bucket == null ? List.of() : toVariables(owner, bucket);
    }

    public CompletableFuture<List<Variable>> listAsync(UUID owner) {
        return store.acquire(owner).thenApply(bucket -> toVariables(owner, bucket));
    }

    // PlaceholderAPI: '<key>' or '<key>_<player>'
    public @Nullable String resolve(@Nullable OfflinePlayer viewer,
                                    String params) {
        VariableDefinition direct = config.variables().get(params);

        if (direct != null) {
            if (!direct.isPlayer()) {
                return value(direct, null);
            }

            return viewer != null ? value(direct, viewer.getUniqueId()) : null;
        }

        // keys may hold underscores, so the longest player variable wins
        for (int cut = params.lastIndexOf('_', params.length() - 2); cut > 0; cut = params.lastIndexOf('_', cut - 1)) {
            VariableDefinition variable = config.variables().get(params.substring(0, cut));

            if (variable != null && variable.isPlayer()) {
                return valueOfNamed(variable, params.substring(cut + 1));
            }
        }

        return null;
    }

    // Writes

    // no owner for a global. Accepted or refused straight away
    public CompletableFuture<WriteResult> write(String key,
                                                @Nullable UUID owner,
                                                VariableWrite write) {
        return submit(key, owner, write, null);
    }

    // why a write could never apply whatever the stored value is, empty when it could
    public Optional<String> refusal(String key,
                                    boolean owned,
                                    VariableWrite write) {
        VariableDefinition variable = config.variables().get(key);

        if (variable == null) {
            return Optional.of("unknown variable '" + key + "'");
        }

        if (variable.isPlayer() != owned) {
            return Optional.of(owned ? "it is global and takes no owner" : "it requires a player owner");
        }

        return Optional.ofNullable(write.refusal(variable));
    }

    // why a '[variable]' line could never work, as far as the file alone tells. 'self' is the hooked variable
    public Optional<String> problem(String args,
                                    @Nullable String self) {
        Map<String, String> params = ActionArgs.parse(args);
        String key = params.getOrDefault("key", self);
        VariableWrite write = VariableWrite.read(params);

        if (key == null) {
            return Optional.of("requires 'key:<variable>'");
        }

        if (write == null) {
            return Optional.of("requires 'set:', 'add:', 'subtract:', 'reset:true' or 'toggle:true'");
        }

        if (key.contains("%")) {
            return Optional.empty();
        }

        VariableDefinition variable = config.variables().get(key);

        if (variable == null) {
            return Optional.of("references unknown variable '" + key + "'");
        }

        return write.value().contains("%") ? Optional.empty() : Optional.ofNullable(write.refusal(variable));
    }

    public CompletableFuture<Integer> deleteAll(UUID owner) {
        return store.deleteAll(owner);
    }

    // tells an online player someone else changed one of theirs
    public void notifyOwner(CommandSender sender,
                            UUID owner,
                            String key,
                            VariableWrite write,
                            String value) {
        String message = switch (write.kind()) {
            case ADD, SUBTRACT -> "add.by";
            case SET -> "set.by";
            case RESET -> "reset.by";
            case TOGGLE -> Boolean.parseBoolean(value) ? "toggle.enabled-by" : "toggle.disabled-by";
        };
        Map<String, String> placeholders = new LinkedHashMap<>();
        Double delta = write.delta();

        placeholders.put("variable", key);
        placeholders.put("value", value);

        if (delta != null) {
            placeholders.put("amount", ExprEvaluator.formatNumber(delta));
        }

        context.feedback().notifyTarget(
                sender,
                owner,
                context.configs().lang().get("general.commands.variables." + message),
                placeholders);
    }

    // Leaderboards

    @Override
    public @Nullable String rankingProblem(String variableId) {
        VariableDefinition variable = config.variables().get(variableId);

        if (variable == null) {
            return "it is not declared in modules/variables";
        }

        if (!variable.isPlayer()) {
            return "it is global, only player variables have holders to rank";
        }

        return variable.isNumeric() ? null : "it is not numeric";
    }

    // pending writes are flushed first, then the database ranks
    @Override
    public CompletableFuture<List<Variable>> top(String variableId,
                                                 boolean descending,
                                                 int limit,
                                                 double minValue) {
        return store.top(variableId, descending, limit, minValue);
    }

    // Action

    // [variable] key:<variable> set:<value> | add:<n> | subtract:<n> | reset:true | toggle:true
    //            [target:<real name>] [silent:true]. 'key' can be left out inside a variable's own hooks
    private CompletableFuture<Void> action(SenderScope scope,
                                           String args) {
        Map<String, String> params = ActionArgs.parse(args);
        params.replaceAll((name, value) -> scope.resolve(value)); // after splitting, so typed text can't add params

        VariableHooks.Run run = scope.extras() instanceof VariableHooks.Run found ? found : null;
        String key = params.containsKey("key")
                ? params.get("key").trim()
                : run != null ? run.variable().key() : "";
        VariableDefinition variable = config.variables().get(key);
        VariableWrite write = VariableWrite.read(params);

        if (variable == null) {
            return skip(scope, "references unknown variable '" + key + "'");
        }

        if (write == null) {
            return skip(scope, "requires 'set:', 'add:', 'subtract:', 'reset:true' or 'toggle:true'");
        }

        // hooks never notify
        boolean silent = run != null || Boolean.parseBoolean(params.getOrDefault("silent", "").trim());

        if (variable.isPlayer() && params.containsKey("target")) {
            String target = params.get("target").trim();

            return target.isEmpty()
                    ? DONE
                    : context.services().profiles().resolveUuid(target).thenCompose(found -> found
                                                                                             .map(owner -> change(scope, key, owner, write, silent))
                                                                                             .orElseGet(() -> skip(scope, "has a target '" + target + "' that has never joined")));
        }

        UUID owner = !variable.isPlayer() ? null
                : run != null && run.owner() != null ? run.owner()
                  : scope.sender() instanceof Player player ? player.getUniqueId()
                    : null;

        if (variable.isPlayer() && owner == null) {
            return skip(scope, "has no player to own '" + key + "', add 'target:<name>'");
        }

        return change(scope, key, owner, write, silent);
    }

    private CompletableFuture<Void> change(SenderScope scope,
                                           String key,
                                           @Nullable UUID owner,
                                           VariableWrite write,
                                           boolean silent) {
        return submit(key, owner, write, scope).thenAccept(result -> {
            if (!silent && owner != null && result.applied()) {
                notifyOwner(scope.sender(), owner, key, write, result.value());
            }
        });
    }

    private CompletableFuture<Void> skip(SenderScope scope,
                                         String problem) {
        context.logger().warning("[variable] on " + scope.origin() + " " + problem);
        return DONE;
    }

    // Internals

    // the current value, the default while the owner's data isn't resident
    String value(VariableDefinition variable,
                 @Nullable UUID owner) {
        VariableBucket bucket = bucket(variable, owner);

        return bucket != null ? valueIn(bucket, variable) : variable.defaultValue();
    }

    private void load() {
        config.variables().values().forEach(this::check);
        store.loadGlobal();
        store.backfillNumeric(config.variables().values().stream()
                        .filter(VariableDefinition::isNumeric)
                        .map(VariableDefinition::key)
                        .toList())
                .thenAccept(filled -> {
                    if (filled > 0) {
                        context.logger().info("Backfilled ranking values for " + filled + " variable row(s)");
                    }
                });
        hooks.start();
    }

    // done once every module has registered its actions
    private void check(VariableDefinition variable) {
        Consumer<String> warn = problem ->
                context.logger().warning("Variable '" + variable.key() + "': " + problem);

        variable.actions().forEach(actions -> {
            context.actions().check(actions, warn);
            actions.walk(node -> {
                if (node instanceof ActionList.Line(String raw)) {
                    ActionEngine.Line line = ActionEngine.Line.target(raw);

                    if (line != null && line.key().equals("variable")) {
                        problem(line.args(), variable.key())
                                .ifPresent(found -> warn.accept("[variable] " + found));
                    }
                }
            });
        });
    }

    // 'from' is the run that asked for the write, when an action did
    private CompletableFuture<WriteResult> submit(String key,
                                                  @Nullable UUID owner,
                                                  VariableWrite write,
                                                  @Nullable SenderScope from) {
        VariableDefinition variable = config.variables().get(key);
        String refusal = refusal(key, owner != null, write).orElse(null);

        if (refusal != null) {
            context.logger().warning("Rejected write to variable '" + key + "': " + refusal);
            return CompletableFuture.completedFuture(new WriteResult(false, null, refusal));
        }

        VariableBucket bucket = bucket(variable, owner);

        if (bucket != null) {
            return CompletableFuture.completedFuture(apply(variable, bucket, owner, write, from));
        }

        return store.acquire(owner).handle((loaded, failure) -> {
            if (failure != null) {
                context.logger().log(Level.WARNING,
                        "Could not load variable data for " + owner + ", write to '" + key + "' dropped", failure);

                return new WriteResult(false, null, "could not load data for " + owner);
            }

            return apply(variable, loaded, owner, write, from);
        });
    }

    private WriteResult apply(VariableDefinition variable,
                              VariableBucket bucket,
                              @Nullable UUID owner,
                              VariableWrite write,
                              @Nullable SenderScope from) {
        String stored = bucket.update(variable.key(), current ->
                write.apply(variable, current != null ? current : variable.defaultValue()));
        String value = stored != null ? stored : variable.defaultValue();

        hooks.written(variable, owner, write, value, from);

        return new WriteResult(true, value, null);
    }

    private @Nullable VariableBucket bucket(VariableDefinition variable,
                                            @Nullable UUID owner) {
        if (!variable.isPlayer()) {
            return store.global();
        }

        return owner != null ? store.resident(owner) : null;
    }

    // null for a player never seen
    private @Nullable String valueOfNamed(VariableDefinition variable,
                                          String name) {
        Player online = Bukkit.getPlayerExact(name);
        OfflinePlayer player = online != null ? online : Bukkit.getOfflinePlayerIfCached(name);

        if (player == null) {
            return null;
        }

        UUID uuid = player.getUniqueId();

        if (store.resident(uuid) == null) {
            store.acquire(uuid); // prefetch
        }

        return value(variable, uuid);
    }

    // the number stored beside a value, for ranking
    private @Nullable Double numeric(String key,
                                     String value) {
        VariableDefinition variable = config.variables().get(key);

        if (variable == null || !variable.isNumeric()) {
            return null;
        }

        double number = ExprEvaluator.parseNumber(value);

        return Double.isFinite(number) ? number : null;
    }

    private static String valueIn(VariableBucket bucket,
                                  VariableDefinition variable) {
        String stored = bucket.get(variable.key());

        return stored != null ? stored : variable.defaultValue();
    }

    private static List<Variable> toVariables(@Nullable UUID owner,
                                              VariableBucket bucket) {
        List<Variable> result = new ArrayList<>();
        bucket.snapshot().forEach((key, value) -> result.add(new Variable(owner, key, value)));

        return result;
    }
}