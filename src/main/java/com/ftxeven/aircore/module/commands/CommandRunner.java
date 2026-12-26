package com.ftxeven.aircore.module.commands;

import com.ftxeven.aircore.core.action.SenderScope;
import com.ftxeven.aircore.core.command.CommandHandler;
import com.ftxeven.aircore.core.command.CommandHandler.Invocation;
import com.ftxeven.aircore.core.command.ConfiguredCommand;
import com.ftxeven.aircore.core.command.tabcomplete.TabCompleteEngine;
import com.ftxeven.aircore.module.ModuleContext;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.ArgType;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.CommandDef;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig.Requirement;
import com.ftxeven.aircore.core.util.Scheduler;
import org.bukkit.command.CommandSender;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.function.Supplier;
import java.util.logging.Level;

// runs a custom command: its args, then its requirements, then its actions. Core routes to it, and checks
// permissions, arg counts and cooldowns before it gets here
final class CommandRunner {

    private final ModuleContext context;
    private final ArgParser parser;
    private final CommandRequirements requirements;
    private final CommandMessages messages;
    private final Supplier<CommandCatalog> catalog;

    CommandRunner(ModuleContext context,
                  ArgParser parser,
                  CommandRequirements requirements,
                  CommandMessages messages,
                  Supplier<CommandCatalog> catalog) {
        this.context = context;
        this.parser = parser;
        this.requirements = requirements;
        this.messages = messages;
        this.catalog = catalog;
    }

    CommandHandler handler(CommandDef def,
                           TabCompleteEngine completer) {
        return new Node(def, completer);
    }

    // Running

    private void run(CommandDef def,
                     Invocation invocation) {
        CommandSender sender = invocation.sender();

        if (!def.sender().admits(sender)) {
            messages.wrongSender(def, invocation);
            return;
        }

        if (def.actions().isEmpty()) {
            messages.usage(def, invocation);
            return;
        }

        SenderScope scope = context.scope(sender, "custom command '" + def.path() + "'")
                .put("label", invocation.label());

        Scheduler.continueOn(sender, parser.parse(def, scope, invocation.args()), (result, error) -> {
            if (error != null) {
                failed(sender, def, error);
                return;
            }

            switch (result) {
                case ArgParser.Result.Read ignored -> proceed(def, invocation, scope);
                case ArgParser.Result.TooFew ignored -> messages.usage(def, invocation);
                case ArgParser.Result.NoPermission denied ->
                        messages.noPermission(def, invocation, denied.permission());
                case ArgParser.Result.Rejected rejected -> messages.rejected(sender, rejected);
            }
        });
    }

    // the args are read: requirements, what they cost, then the actions
    private void proceed(CommandDef def,
                         Invocation invocation,
                         SenderScope scope) {
        CommandSender sender = invocation.sender();
        List<Requirement> required = catalog.get().requirements(def.path());

        Scheduler.continueOn(sender, requirements.prepare(required, sender), (ready, error) -> {
            if (error != null) {
                failed(sender, def, error);
                return;
            }

            if (requirements.take(required, scope)) {
                context.services().commandCooldowns().start(def.path(), sender, invocation.args());
                context.actions().run(def.actions(), scope);
            }
        });
    }

    private void failed(CommandSender sender,
                        CommandDef def,
                        Throwable error) {
        messages.databaseError(sender);
        context.logger().log(Level.WARNING,
                "Could not start custom command '" + def.path() + "', skipping this run", error);
    }

    // one command or subcommand as core sees it. It reads the catalog on every call, so reloads apply
    private final class Node extends ConfiguredCommand {

        private final CommandDef loaded;
        private final TabCompleteEngine completer;

        private Node(CommandDef loaded,
                     TabCompleteEngine completer) {
            super(() -> catalog.get().spec(loaded.path()), completer);
            this.loaded = loaded;
            this.completer = completer;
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

        @Override
        public Arity arity(CommandSender sender) {
            CommandDef def = def();

            if (def.actions().isEmpty()) {
                return Arity.ANY; // a parent takes anything, to answer with its usage
            }

            int min = def.minimumArgs(sender);
            boolean endless = !def.args().isEmpty() && def.args().getLast().type() == ArgType.TEXT;

            return endless ? Arity.atLeast(min) : Arity.between(min, def.args().size());
        }

        @Override
        public String usage(CommandSender sender) {
            return messages.syntax(def(), sender);
        }

        @Override
        public List<CommandHandler> children() {
            return def().subcommands().values().stream()
                    .<CommandHandler>map(sub -> new Node(sub, completer))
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

            return messages.refused(def, own, invocation);
        }
    }
}