package com.ftxeven.aircore.command;

import com.ftxeven.aircore.AirCore;
import com.ftxeven.aircore.command.admin.AdminCommand;
import com.ftxeven.aircore.command.player.PlayerLookup;
import com.ftxeven.aircore.command.player.ToggleCommand;
import com.ftxeven.aircore.command.player.ToggleKey;
import com.ftxeven.aircore.command.player.chat.*;
import com.ftxeven.aircore.command.player.economy.*;
import com.ftxeven.aircore.command.player.homes.*;
import com.ftxeven.aircore.command.player.kits.*;
import com.ftxeven.aircore.command.player.teleport.*;
import com.ftxeven.aircore.command.player.utilities.*;
import com.ftxeven.aircore.core.command.CommandDispatcher;
import com.ftxeven.aircore.core.command.CommandHandler;
import com.ftxeven.aircore.core.command.CommandRegistrar;
import com.ftxeven.aircore.core.command.argument.DurationUnits;
import com.ftxeven.aircore.core.command.argument.Targets;
import com.ftxeven.aircore.core.command.tabcomplete.TabCompleteEngine;
import com.ftxeven.aircore.core.command.tabcomplete.TabSources;
import com.ftxeven.aircore.core.condition.ConditionEvaluator;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

// the one place the command tree is put together
public final class CommandManager {

    private final AirCore plugin;
    private final Feedback feedback;
    private final CooldownGate cooldowns;
    private final CommandRegistrar registrar;
    private final List<CommandHandler> roots = new ArrayList<>();

    public CommandManager(AirCore plugin) {
        this.plugin = plugin;
        this.feedback = new Feedback(plugin.configs(), plugin.messenger(), plugin.services());
        this.cooldowns = new CooldownGate(plugin.configs(), plugin.messenger(), plugin.services());
        this.registrar = new CommandRegistrar(plugin, new CommandDispatcher(
                feedback,
                () -> plugin.configs().main().general().strictArgs(),
                cooldowns
        ));
    }

    public void registerAll() {
        BaseCommand.Context ctx = context();

        register(new AdminCommand(plugin, feedback, ctx.targets()));
        playerCommands(ctx).forEach(this::register);
        registerShortcuts();

        plugin.modules().commands().register(registrar, ctx.completer());
    }

    private static List<CommandHandler> playerCommands(BaseCommand.Context ctx) {
        List<CommandHandler> commands = new ArrayList<>(List.of(
                // Chat
                new ChannelCommand(ctx),
                MessageCommand.msg(ctx),
                MessageCommand.reply(ctx),
                MessageCommand.broadcast(ctx),
                new NicknameCommand(ctx),

                // Economy
                BalanceCommand.own(ctx),
                BalanceCommand.top(ctx),
                new PayCommand(ctx),
                new EconomyCommand(ctx),
                new SellCommand(ctx),

                // Homes
                HomeCommand.own(ctx),
                HomeCommand.others(ctx),
                HomeEditCommand.set(ctx),
                HomeEditCommand.delete(ctx),

                // Kits
                new KitCommand(ctx),
                KitEditCommand.create(ctx),
                KitEditCommand.edit(ctx),
                KitEditCommand.delete(ctx),

                // Teleport
                TpCommand.to(ctx),
                TpCommand.here(ctx),
                TpCommand.offline(ctx),
                new TpposCommand(ctx),
                TpaCommand.to(ctx),
                TpaCommand.here(ctx),
                RequestCommand.accept(ctx),
                RequestCommand.deny(ctx),
                RequestCommand.cancel(ctx),
                new BackCommand(ctx),
                new SpawnCommand(ctx),
                SpawnEditCommand.set(ctx),
                SpawnEditCommand.delete(ctx),
                new WarpCommand(ctx),
                WarpEditCommand.set(ctx),
                WarpEditCommand.delete(ctx),

                // Utilities
                BlockCommand.block(ctx),
                BlockCommand.unblock(ctx),
                new AfkCommand(ctx),
                AbilityCommand.fly(ctx),
                AbilityCommand.god(ctx),
                new GamemodeCommand(ctx),
                new SpeedCommand(ctx),
                PersonalCommand.time(ctx),
                PersonalCommand.weather(ctx),
                WorldCommand.time(ctx),
                WorldCommand.weather(ctx),
                InfoCommand.ping(ctx),
                InfoCommand.seen(ctx),
                new NearCommand(ctx),
                new SudoCommand(ctx),
                InspectCommand.invsee(ctx),
                InspectCommand.endersee(ctx),
                ItemTextCommand.displayName(ctx),
                ItemTextCommand.lore(ctx)
        ));

        Arrays.stream(ToggleKey.values()).forEach(toggle -> commands.add(new ToggleCommand(ctx, toggle)));
        Arrays.stream(PlayerAction.values()).forEach(action -> commands.add(new ActionCommand(ctx, action)));
        commands.addAll(SelfCommand.all(ctx));
        return commands;
    }

    private void register(CommandHandler command) {
        if (!command.enabled()) {
            return;
        }

        registrar.register(command);
        roots.add(command);
    }

    private void registerShortcuts() {
        plugin.configs().commands().shortcuts().forEach((name, shortcut) -> roots.stream()
                .filter(root -> root.matches(shortcut.command()))
                .findFirst()
                .ifPresentOrElse(
                        root -> registrar.register(name, shortcut.aliases(), root, shortcut.args()),
                        () -> plugin.getLogger().warning("Shortcut '" + name + "' in commands.yml points at '"
                                + shortcut.command() + "', which isn't a registered command, skipping it")
                ));
    }

    private BaseCommand.Context context() {
        PlayerLookup lookup = new PlayerLookup(plugin.services().profiles(), plugin.configs()::main);
        Targets targets = new Targets(lookup, () -> plugin.configs().commands().selectors(), feedback);
        DurationUnits durations = new DurationUnits(() -> plugin.configs().commands().durationUnits());

        TabSources sources = PluginTabSources.build(
                plugin.configs(),
                durations,
                targets,
                lookup,
                plugin.services()::blocks,
                plugin.modules()::kits,
                plugin.modules()::teleport,
                plugin.modules()::homes,
                plugin.getLogger()::warning
        );

        return new BaseCommand.Context(
                plugin.configs(),
                plugin.messenger(),
                plugin.services(),
                plugin.modules(),
                plugin.guis(),
                new Screens(plugin.guis(), plugin.configs(), plugin.services(), feedback),
                feedback,
                targets,
                new TabCompleteEngine(sources, new ConditionEvaluator(plugin.getLogger()::warning)),
                durations
        );
    }
}