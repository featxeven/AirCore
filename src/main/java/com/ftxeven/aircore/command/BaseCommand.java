package com.ftxeven.aircore.command;

import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.config.MainConfig;
import com.ftxeven.aircore.core.command.ConfiguredCommand;
import com.ftxeven.aircore.core.command.argument.DurationUnits;
import com.ftxeven.aircore.core.command.argument.FlagTokens;
import com.ftxeven.aircore.core.command.argument.FlagTokens.Flag;
import com.ftxeven.aircore.core.command.argument.Targets;
import com.ftxeven.aircore.core.command.argument.Targets.Access;
import com.ftxeven.aircore.core.command.argument.Targets.Target;
import com.ftxeven.aircore.core.command.tabcomplete.TabCompleteEngine;
import com.ftxeven.aircore.gui.PluginGuiManager;
import com.ftxeven.aircore.model.PlayerProfile;
import com.ftxeven.aircore.module.ModuleManager;
import com.ftxeven.aircore.module.NameValidator;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.service.ServiceManager;
import com.ftxeven.aircore.util.Messenger;
import com.ftxeven.aircore.util.MiniText;
import com.ftxeven.aircore.util.Scheduler;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

// the base of every player command
public abstract class BaseCommand extends ConfiguredCommand {

    private final Context ctx;
    private final String key;
    private final Access access;

    protected BaseCommand(Context ctx,
                          String key) {
        this(ctx, key, Access.ANY_PLAYER);
    }

    protected BaseCommand(Context ctx,
                          String key,
                          Access access) {
        super(() -> ctx.configs().commands().spec(key), ctx.completer());
        this.ctx = ctx;
        this.key = key;
        this.access = access;
    }

    // CommandHandler

    // cooldowns follow the commands.yml key, so renaming a command keeps them
    @Override
    public String id() {
        return key;
    }

    @Override
    public String permission() {
        return Permissions.Command.of(key);
    }

    @Override
    public String usage(CommandSender sender) {
        return spec().usage(showsOthersUsage(sender));
    }

    // whether the sender is shown 'usage-others'
    protected boolean showsOthersUsage(CommandSender sender) {
        return access.canTargetOthers(sender);
    }

    // Shared dependencies

    protected final String key() {
        return key;
    }

    protected final Access access() {
        return access;
    }

    protected static Access allAccess(String commandKey) {
        return new Access(null, Permissions.Command.all(commandKey), null);
    }

    protected final ConfigManager configs() {
        return ctx.configs();
    }

    protected final Messenger messenger() {
        return ctx.messenger();
    }

    protected final ServiceManager services() {
        return ctx.services();
    }

    protected final ModuleManager modules() {
        return ctx.modules();
    }

    protected final PluginGuiManager guis() {
        return ctx.guis();
    }

    protected final Screens screens() {
        return ctx.screens();
    }

    protected final Feedback feedback() {
        return ctx.feedback();
    }

    protected final Targets targets() {
        return ctx.targets();
    }

    protected final DurationUnits durations() {
        return ctx.durations();
    }

    // Arguments

    // 'leading' arguments, then a target: optional for players who may name one, required from the console
    protected final Arity arityWithTarget(CommandSender sender,
                                          int leading) {
        return Arity.between(
                sender instanceof Player ? leading : leading + 1,
                access.canTargetOthers(sender) ? leading + 1 : leading
        );
    }

    // the key of the action typed first, "" when it isn't one
    protected final String action(String[] args) {
        return args.length == 0 ? "" : spec().action(args[0]).orElse("");
    }

    protected static String joinArgs(String[] args,
                                     int from) {
        return String.join(" ", Arrays.copyOfRange(args, from, args.length));
    }

    protected static String escapeUserInput(String raw) {
        return MiniText.mini().escapeTags(raw);
    }

    // the placeholders of a rejected name or text. 'field' is what the lang file calls the typed value
    protected static Map<String, String> rejection(NameValidator.Reason reason,
                                                   String plain,
                                                   int max,
                                                   String field,
                                                   String shown) {
        return switch (reason) {
            case TOO_LONG -> Map.of("length", String.valueOf(plain.length()), "max", String.valueOf(max));
            case INVALID_FORMAT, BLACKLISTED -> Map.of(field, shown);
            case PROFANITY -> Map.of();
        };
    }

    // the '-key:value' arguments from 'from' on. 'action' only runs when all are valid, else the sender is told why
    protected final void withFlags(Invocation invocation,
                                   int from,
                                   List<Flag<?>> flags,
                                   Consumer<FlagTokens.Values> action) {
        CommandSender sender = invocation.sender();

        switch (FlagTokens.parse(invocation.args(), from, flags)) {
            case FlagTokens.Result.Parsed(FlagTokens.Values values) -> action.accept(values);
            case FlagTokens.Result.Unknown(String raw) -> feedback().send(sender,
                    "errors.access.invalid-param", Map.of("param", escapeUserInput(raw)));
            case FlagTokens.Result.Invalid(String flag, String value) -> feedback().send(sender,
                    "errors.access.invalid-param-value",
                    Map.of("param", flag, "value", escapeUserInput(value)));
        }
    }

    // Targets

    // one player, online or not, with their profile loaded. Selectors covering many are ignored
    protected final void withPlayer(CommandSender sender,
                                    @Nullable String typed,
                                    Access access,
                                    BiConsumer<Target.Single, PlayerProfile> action) {
        targets().resolve(sender, typed, access, target -> {
            if (target instanceof Target.Single single) {
                withProfile(sender, single.uuid(), profile -> action.accept(single, profile));
            }
        });
    }

    // cached profiles run 'action' at once, stored ones are loaded off-thread and delivered back to the sender
    protected final void withProfile(CommandSender sender,
                                     UUID uuid,
                                     Consumer<PlayerProfile> action) {
        Optional<PlayerProfile> cached = services().players().peek(uuid);

        if (cached.isPresent()) {
            action.accept(cached.get());
            return;
        }

        Scheduler.runAsync(() -> {
            Optional<PlayerProfile> loaded = services().players().find(uuid);

            Scheduler.runTargetAware(sender, () -> loaded.ifPresentOrElse(
                    action,
                    () -> feedback().send(sender, "errors.database")
            ));
        });
    }

    // the shape shared by /speed, /gamemode, /playertime and /playerweather
    protected final void runTarget(CommandSender sender,
                                   Target target,
                                   Runnable onDone,
                                   Consumer<Target.Single> onSingle,
                                   Consumer<Player> onLive,
                                   Consumer<UUID> onOffline,
                                   BulkSummary summary) {
        targets().run(target, onSingle, onLive, onOffline, () -> {
            onDone.run();
            feedback().send(
                    sender,
                    target instanceof Target.Server ? summary.serverKey() : summary.onlineKey(),
                    summary.placeholders()
            );
        });
    }

    // each player on their own thread
    protected final void eachLive(List<Player> players,
                                  Consumer<Player> action) {
        players.forEach(player -> Scheduler.runEntity(player, () -> action.accept(player)));
    }

    // everyone online but the sender, empty after telling them there is nobody
    protected final Optional<List<Player>> requireOtherPlayersOnline(CommandSender sender) {
        List<Player> others = new ArrayList<>(Bukkit.getOnlinePlayers());
        others.remove(sender);

        if (others.isEmpty()) {
            feedback().send(sender, "errors.access.no-players-online");
            return Optional.empty();
        }

        return Optional.of(others);
    }

    protected final boolean isSelf(CommandSender sender,
                                   UUID uuid) {
        return sender instanceof Player player && player.getUniqueId().equals(uuid);
    }

    // Outcomes

    protected final void completeCooldown(Invocation invocation) {
        services().commandCooldowns().complete(id(), invocation.sender(), invocation.args());
    }

    protected final void sendUsage(Invocation invocation) {
        CommandSender sender = invocation.sender();
        feedback().incorrectUsage(sender, invocation.format(usage(sender)));
    }

    // World restrictions

    protected final boolean isWorldRestrictedFor(CommandSender sender,
                                                 Player target,
                                                 MainConfig.RestrictedFeature feature) {
        if (!services().players().isFeatureRestricted(target.getWorld().getName(), feature)) {
            return false;
        }

        String bypass = services().players().bypassPermission(feature);
        return !sender.hasPermission(bypass) && !target.hasPermission(bypass);
    }

    protected final boolean blockedByWorldRestriction(CommandSender sender,
                                                      @Nullable Player target,
                                                      boolean self,
                                                      MainConfig.RestrictedFeature feature) {
        if (target == null || !isWorldRestrictedFor(sender, target, feature)) {
            return false;
        }

        feedback().refuse(sender, target.getUniqueId(), self, "errors.general.world-restricted",
                Map.of("world", target.getWorld().getName()));
        return true;
    }

    // Access presets

    protected static Access fullAccess(String commandKey) {
        return new Access(
                Permissions.Command.others(commandKey),
                Permissions.Command.all(commandKey),
                Permissions.Command.server(commandKey)
        );
    }

    protected static Access othersAccess(String commandKey) {
        return Access.otherPlayers(Permissions.Command.others(commandKey));
    }

    protected static Access othersAndAllAccess(String commandKey) {
        return new Access(
                Permissions.Command.others(commandKey),
                Permissions.Command.all(commandKey),
                null
        );
    }

    // Types

    public record Context(ConfigManager configs,
                          Messenger messenger,
                          ServiceManager services,
                          ModuleManager modules,
                          PluginGuiManager guis,
                          Screens screens,
                          Feedback feedback,
                          Targets targets,
                          TabCompleteEngine completer,
                          DurationUnits durations) {}

    // the one-line result a bulk run sends the sender
    public record BulkSummary(String onlineKey,
                              String serverKey,
                              Map<String, String> placeholders) {}
}