package com.ftxeven.aircore.module.commands;

import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.core.command.CommandHandler;
import com.ftxeven.aircore.core.command.CommandHandler.Invocation;
import com.ftxeven.aircore.core.command.ConfiguredCommand;
import com.ftxeven.aircore.core.command.tabcomplete.TabCompleteEngine;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.CommandDef;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.Requirement;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.Sender;
import com.ftxeven.aircore.service.ServiceManager;
import com.ftxeven.aircore.util.Messenger;
import com.ftxeven.aircore.util.Scheduler;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

// Turns the catalog's commands into handlers for core, which routes them, checks permissions, argument counts and
// cooldowns, and completes them. What is left is running one: args, requirements, actions
final class CommandInvoker {

    private final ConfigManager configs;
    private final Messenger messenger;
    private final ServiceManager services;
    private final ArgParser parser;
    private final CommandRequirements requirements;
    private final CommandActions actions;
    private final TabCompleteEngine completer;
    private final Supplier<CommandCatalog> catalog;
    private final Logger logger;

    CommandInvoker(ConfigManager configs,
                   Messenger messenger,
                   ServiceManager services,
                   ArgParser parser,
                   CommandRequirements requirements,
                   CommandActions actions,
                   TabCompleteEngine completer,
                   Supplier<CommandCatalog> catalog,
                   Logger logger) {
        this.configs = configs;
        this.messenger = messenger;
        this.services = services;
        this.parser = parser;
        this.requirements = requirements;
        this.actions = actions;
        this.completer = completer;
        this.catalog = catalog;
        this.logger = logger;
    }

    CommandHandler handler(CommandDef def) {
        return new Node(def);
    }

    // Running

    private void run(CommandDef def,
                     Invocation invocation) {
        CommandSender sender = invocation.sender();
        boolean player = sender instanceof Player;

        if (def.sender() == Sender.PLAYER && !player || def.sender() == Sender.CONSOLE && player) {
            tell(invocation, def.messages().sender(),
                    player ? "errors.access.console-only" : "errors.access.player-only",
                    placeholders(def, invocation));
            return;
        }

        if (def.actions().isEmpty()) {
            usage(def, invocation);
            return;
        }

        Map<String, String> base = CommandActionContext.base(sender, invocation.label(), services.players());

        Scheduler.continueOn(sender, parser.parse(def, sender, invocation.args(), base), (result, error) -> {
            if (error != null) {
                failed(sender, def, error);
                return;
            }

            switch (result) {
                case ArgParser.Result.Parsed parsed -> proceed(def, invocation, base, parsed);
                case ArgParser.Result.TooFew ignored -> usage(def, invocation);
                case ArgParser.Result.NoPermission denied -> tell(
                        invocation,
                        def.messages().permission(),
                        "errors.access.no-permission",
                        Map.of("permission", denied.permission(), "label", invocation.label()));
                case ArgParser.Result.Rejected rejected ->
                        messenger.send(sender, rejected.message(), rejected.placeholders());
            }
        });
    }

    // args are read: requirements, what they cost, then the actions
    private void proceed(CommandDef def,
                         Invocation invocation,
                         Map<String, String> base,
                         ArgParser.Result.Parsed parsed) {
        CommandSender sender = invocation.sender();
        List<Requirement> required = catalog.get().requirements(def.path());

        Scheduler.continueOn(sender, requirements.prepare(required, sender), (ready, error) -> {
            if (error != null) {
                failed(sender, def, error);
                return;
            }

            CommandActionContext context =
                    CommandActionContext.of(sender, base, parsed, def.path(), messenger, logger);
            Optional<CommandRequirements.Failure> failure = requirements.take(required, context);

            if (failure.isPresent()) {
                messenger.send(sender, failure.get().message(), failure.get().placeholders());
                return;
            }

            services.commandCooldowns().complete(def.path(), sender, invocation.args());

            actions.run(def.actions(), context).exceptionally(actionError -> {
                logger.log(Level.WARNING, "Actions of " + context.origin() + " failed", actionError);
                return null;
            });
        });
    }

    // Messaging

    private Map<String, String> placeholders(CommandDef def,
                                             Invocation invocation) {
        return Map.of(
                "permission", Objects.requireNonNullElse(def.permission(), ""),
                "usage", invocation.format(CommandSyntax.usage(def, invocation.sender())),
                "label", invocation.label());
    }

    private void usage(CommandDef def,
                       Invocation invocation) {
        tell(invocation, def.messages().usage(), "errors.access.incorrect-usage", placeholders(def, invocation));
    }

    // the command's own message when it has one, the lang one otherwise
    private void tell(Invocation invocation,
                      @Nullable List<String> own,
                      String defaultKey,
                      Map<String, String> placeholders) {
        messenger.send(invocation.sender(), own != null ? own : configs.lang().get(defaultKey), placeholders);
    }

    private void failed(CommandSender sender,
                        CommandDef def,
                        Throwable error) {
        messenger.send(sender, configs.lang().get("errors.database"));
        logger.log(Level.WARNING, "Could not start custom command '" + def.path() + "', skipping this run", error);
    }

    // one command or subcommand as core sees it. It reads the catalog on every call, so reloads apply
    private final class Node extends ConfiguredCommand {

        private final CommandDef loaded;

        private Node(CommandDef loaded) {
            super(() -> catalog.get().spec(loaded.path()), completer);
            this.loaded = loaded;
        }

        // as it is now, or as it was if a reload dropped it
        private CommandDef def() {
            CommandDef current = catalog.get().find(loaded.path());

            return current != null ? current : loaded;
        }

        @Override
        public String id() {
            return loaded.path();
        }

        @Override
        public @Nullable String permission() {
            return def().permission();
        }

        // a parent without actions takes anything, to answer with its usage
        @Override
        public Arity arity(CommandSender sender) {
            CommandDef def = def();

            return def.actions().isEmpty() ? Arity.ANY : ArgParser.arity(def.args(), sender);
        }

        @Override
        public String usage(CommandSender sender) {
            return CommandSyntax.usage(def(), sender);
        }

        @Override
        public List<CommandHandler> children() {
            return def().subcommands().values().stream()
                    .map(CommandInvoker.this::handler)
                    .toList();
        }

        @Override
        public void execute(Invocation invocation) {
            run(def(), invocation);
        }

        @Override
        public boolean explain(Refusal reason,
                               Invocation invocation) {
            CommandDef def = def();
            List<String> own = switch (reason) {
                case PERMISSION -> def.messages().permission();
                case PLAYER_ONLY -> def.messages().sender();
                case USAGE -> def.messages().usage();
                case TOO_MANY -> null;
            };

            if (own == null) {
                return false;
            }

            messenger.send(invocation.sender(), own, placeholders(def, invocation));
            return true;
        }
    }
}