package com.ftxeven.aircore.command.admin;

import com.ftxeven.aircore.AirCore;
import com.ftxeven.aircore.command.Feedback;
import com.ftxeven.aircore.core.command.CommandHandler;
import com.ftxeven.aircore.core.command.argument.Targets;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.util.Version;
import org.bukkit.command.CommandSender;

import java.util.List;
import java.util.Map;

public final class AdminCommand implements CommandHandler {

    private final AirCore plugin;
    private final Feedback feedback;
    private final List<CommandHandler> children;

    public AdminCommand(AirCore plugin,
                        Feedback feedback,
                        Targets targets) {
        this.plugin = plugin;
        this.feedback = feedback;
        this.children = List.of(
                Subcommand.of(feedback, "reload", this::reload),
                Subcommand.of(feedback, "version", this::version),
                new AnnouncementCommand(plugin, feedback),
                new VariableCommand(plugin, feedback, targets),
                new OpenCommand(plugin, feedback, targets),
                DataCommand.migrate(plugin, feedback),
                DataCommand.transfer(plugin, feedback)
        );
    }

    @Override
    public String name() {
        return "aircore";
    }

    @Override
    public String description() {
        return "Plugin management command.";
    }

    // covers every subcommand
    @Override
    public String permission() {
        return Permissions.ADMIN;
    }

    @Override
    public Arity arity(CommandSender sender) {
        return Arity.ANY;
    }

    @Override
    public String usage(CommandSender sender) {
        return "/%label% <subcommand>";
    }

    @Override
    public List<CommandHandler> children() {
        return children;
    }

    // only reached when no subcommand matched
    @Override
    public void execute(Invocation invocation) {
        feedback.send(invocation.sender(), "general.commands.usage");
    }

    private void reload(Invocation invocation) {
        CommandSender sender = invocation.sender();
        long start = System.currentTimeMillis();

        if (!plugin.configs().reload()) {
            feedback.send(sender, "errors.reload-failed");
            return;
        }

        // GUIs first, so the custom commands module validates [open] against the GUIs as they are now
        boolean guisReloaded = plugin.guis().reload();

        plugin.modules().reload();
        plugin.services().reload();

        if (!guisReloaded) {
            feedback.send(sender, "errors.reload-failed");
            return;
        }

        feedback.send(sender, "general.commands.reload",
                Map.of("time", String.valueOf(System.currentTimeMillis() - start)));
    }

    private void version(Invocation invocation) {
        CommandSender sender = invocation.sender();
        String current = plugin.getPluginMeta().getVersion();

        feedback.send(sender, "general.commands.version", Map.of("version", current));

        if (Version.isOutdated()) {
            feedback.send(sender, "general.commands.outdated",
                    Map.of("current", current, "latest", Version.getLatest()));
        }
    }
}