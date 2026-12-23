package com.ftxeven.aircore.command.admin;

import com.ftxeven.aircore.AirCore;
import com.ftxeven.aircore.command.Feedback;
import com.ftxeven.aircore.module.announcements.AnnouncementsModule;
import org.bukkit.command.CommandSender;

import java.util.*;

final class AnnouncementCommand extends Subcommand {

    private static final String LANG = "general.commands.announcements.";

    private final AirCore plugin;

    AnnouncementCommand(AirCore plugin,
                        Feedback feedback) {
        super(feedback, "announcement", "<list|trigger> [key] [args]", Arity.atLeast(1));
        this.plugin = plugin;
    }

    @Override
    public void execute(Invocation invocation) {
        String[] args = invocation.args();

        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "list" -> list(invocation.sender());
            case "trigger" -> {
                if (args.length < 2) {
                    sendUsage(invocation);
                } else {
                    trigger(invocation.sender(), args);
                }
            }
            default -> sendUsage(invocation);
        }
    }

    private void trigger(CommandSender sender,
                         String[] args) {
        AnnouncementsModule module = plugin.modules().announcements();
        String key = args[1];
        String result;

        if (!module.keys().contains(key)) {
            result = "errors.not-found";
        } else if (!module.trigger(key, AnnouncementsModule.parseArgs(args, 2))) {
            result = "errors.disabled";
        } else {
            result = "triggered";
        }

        feedback.send(sender, LANG + result, Map.of("announcement", key));
    }

    private void list(CommandSender sender) {
        AnnouncementsModule module = plugin.modules().announcements();

        feedback.sendList(sender, LANG + "list", "announcements", new TreeSet<>(module.keys()), key -> {
            String entry = module.isDisabledByFile(key) ? "entry-file-disabled"
                    : module.isEnabled(key) ? "entry-enabled"
                      : "entry-disabled";

            return feedback.render(sender, LANG + "list." + entry, Map.of("announcement", key));
        });
    }

    @Override
    protected Collection<String> suggestions(CommandSender sender,
                                             String[] args) {
        if (args.length == 1) {
            return List.of("list", "trigger");
        }

        return args.length == 2 && args[0].equalsIgnoreCase("trigger")
                ? List.copyOf(plugin.modules().announcements().keys())
                : List.of();
    }
}