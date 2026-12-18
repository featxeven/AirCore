package com.ftxeven.aircore.module.commands;

import com.ftxeven.aircore.command.CommandDispatcher;
import com.ftxeven.aircore.command.player.Selectors;
import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.core.command.tabcomplete.TabCompleteEngine;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.CommandDef;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.Requirement;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.Sender;
import com.ftxeven.aircore.service.ServiceManager;
import com.ftxeven.aircore.util.Messenger;
import com.ftxeven.aircore.util.MiniText;
import com.ftxeven.aircore.util.Scheduler;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Level;
import java.util.logging.Logger;

// Runs a custom command the way a player typed it, and completes it: the steps of 'HOW A COMMAND RUNS' in the yml.
// Everything is read from the command passed in, which the module takes from its current catalog on every call
final class CommandInvoker {

    private final ConfigManager configs;
    private final Messenger messenger;
    private final ServiceManager services;
    private final ArgParser parser;
    private final CommandActionRunner runner;
    private final CommandRequirements requirements;
    private final CommandDispatcher dispatcher;
    private final TabCompleteEngine tabs;
    private final Selectors selectors;
    private final Logger logger;

    CommandInvoker(ConfigManager configs,
                   Messenger messenger,
                   ServiceManager services,
                   ArgParser parser,
                   CommandActionRunner runner,
                   CommandRequirements requirements,
                   CommandDispatcher dispatcher,
                   TabCompleteEngine tabs,
                   Selectors selectors,
                   Logger logger) {
        this.configs = configs;
        this.messenger = messenger;
        this.services = services;
        this.parser = parser;
        this.runner = runner;
        this.requirements = requirements;
        this.dispatcher = dispatcher;
        this.tabs = tabs;
        this.selectors = selectors;
        this.logger = logger;
    }

    // Run

    // Call on the sender's thread. The first word after the label picks the subcommand, and so on down the tree
    void run(CommandDef root,
             CommandSender sender,
             String label,
             String[] typed) {
        List<CommandDef> chain = new ArrayList<>(List.of(root));
        CommandDef def = root;
        String[] rest = typed;
        CommandDef sub;

        while ((sub = subcommand(def, rest)) != null) {
            chain.add(sub);
            def = sub;
            rest = CommandDispatcher.tail(rest);
        }

        run(chain, sender, label, rest);
    }

    private void run(List<CommandDef> chain,
                     CommandSender sender,
                     String label,
                     String[] args) {
        CommandDef def = chain.getLast();

        for (CommandDef node : chain) {
            if (node.permission() != null && !sender.hasPermission(node.permission())) {
                tell(sender, node.messages().permission(), "errors.access.no-permission",
                        Map.of("permission", node.permission(), "label", label));
                return;
            }
        }

        if (def.sender() == Sender.PLAYER && !(sender instanceof Player)) {
            tell(sender, def.messages().sender(), "errors.access.player-only", Map.of("label", label));
            return;
        }

        if (def.sender() == Sender.CONSOLE && sender instanceof Player) {
            tell(sender, def.messages().sender(), "errors.access.console-only", Map.of("label", label));
            return;
        }

        Map<String, String> base = runner.base(sender, label);

        Scheduler.continueOn(sender, parser.parse(def, sender, args, base), (result, error) -> {
            if (error != null) {
                failed(sender, def, error);
                return;
            }

            switch (result) {
                case ArgParser.Result.Parsed parsed -> proceed(chain, sender, label, args, base, parsed);
                case ArgParser.Result.TooFew ignored ->
                        tell(sender, def.messages().usage(), "errors.access.incorrect-usage", usage(chain, label, sender));
                case ArgParser.Result.TooMany ignored -> messenger.send(
                        sender,
                        configs.lang().get("errors.access.too-many-arguments"),
                        usage(chain, label, sender));
                case ArgParser.Result.NoPermission denied -> tell(
                        sender,
                        def.messages().permission(),
                        "errors.access.no-permission",
                        Map.of("permission", denied.permission(), "label", label));
                case ArgParser.Result.Rejected rejected ->
                        messenger.send(sender, rejected.message(), rejected.placeholders());
            }
        });
    }

    // args are read: cooldown, requirements (the parent's first), what they cost, then the actions
    private void proceed(List<CommandDef> chain,
                         CommandSender sender,
                         String label,
                         String[] args,
                         Map<String, String> base,
                         ArgParser.Result.Parsed parsed) {
        CommandDef def = chain.getLast();

        if (def.actions().isEmpty()) {
            tell(sender, def.messages().usage(), "errors.access.incorrect-usage", usage(chain, label, sender));
            return;
        }

        if (!dispatcher.checkCommandCooldown(def.path(), sender, args)) {
            return;
        }

        List<Requirement> all = chain.stream()
                .flatMap(node -> node.requirements().stream())
                .toList();

        Scheduler.continueOn(sender, requirements.prepare(all, sender), (ready, error) -> {
            if (error != null) {
                failed(sender, def, error);
                return;
            }

            CommandActionContext context = runner.context(def, sender, base, parsed);
            Optional<CommandRequirements.Failure> failure = requirements.take(all, context);

            if (failure.isPresent()) {
                messenger.send(sender, failure.get().message(), failure.get().placeholders());
                return;
            }

            services.commandCooldowns().complete(def.path(), sender, args);

            runner.run(def.actions(), context).exceptionally(actionError -> {
                logger.log(Level.WARNING, "Actions of " + context.origin() + " failed", actionError);

                return null;
            });
        });
    }

    // Tab-complete

    // The subcommands' names while the first word is typed, then whatever the arg at that position suggests
    List<String> complete(CommandDef root,
                          CommandSender sender,
                          String[] typed) {
        CommandDef def = root;
        String[] rest = typed;

        while (rest.length > 1) {
            CommandDef sub = subcommand(def, rest);

            if (sub == null) {
                break;
            }

            if (!CommandSyntax.allowed(sub, sender)) {
                return List.of();
            }

            def = sub;
            rest = CommandDispatcher.tail(rest);
        }

        List<CommandDef> visible = CommandSyntax.visible(def, sender);

        if (rest.length == 1 && !visible.isEmpty()) {
            List<String> labels = new ArrayList<>();

            for (CommandDef sub : visible) {
                labels.add(sub.name());
                labels.addAll(sub.aliases());
            }

            return CommandDispatcher.filterPrefix(labels, rest[0]);
        }

        return tabs.complete(sender, CommandSyntax.tabs(def, selectors), def.permission(), rest);
    }

    // Helpers

    private static @Nullable CommandDef subcommand(CommandDef def,
                                                   String[] typed) {
        if (typed.length == 0) {
            return null;
        }

        for (CommandDef sub : def.subcommands().values()) {
            if (sub.name().equalsIgnoreCase(typed[0]) || sub.aliases().stream().anyMatch(typed[0]::equalsIgnoreCase)) {
                return sub;
            }
        }

        return null;
    }

    private Map<String, String> usage(List<CommandDef> chain,
                                      String label,
                                      CommandSender sender) {
        return Map.of(
                "usage", MiniText.mini().escapeTags(CommandSyntax.usage(label, chain, sender)),
                "label", label);
    }

    // the command's own message when it has one, the lang one otherwise
    private void tell(CommandSender sender,
                      @Nullable List<String> custom,
                      String defaultKey,
                      Map<String, String> placeholders) {
        messenger.send(sender, custom != null ? custom : configs.lang().get(defaultKey), placeholders);
    }

    private void failed(CommandSender sender,
                        CommandDef def,
                        Throwable error) {
        messenger.send(sender, configs.lang().get("errors.database"));
        logger.log(Level.WARNING, "Could not start custom command '" + def.path() + "', skipping this run", error);
    }
}