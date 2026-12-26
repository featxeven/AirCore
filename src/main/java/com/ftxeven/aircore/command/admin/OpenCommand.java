package com.ftxeven.aircore.command.admin;

import com.ftxeven.aircore.AirCore;
import com.ftxeven.aircore.command.Feedback;
import com.ftxeven.aircore.core.command.argument.Targets;
import com.ftxeven.aircore.core.gui.GuiSession;
import com.ftxeven.aircore.core.gui.OpenOptions;
import com.ftxeven.aircore.core.action.ActionArgs;
import com.ftxeven.aircore.gui.SessionKeys;
import com.ftxeven.aircore.gui.action.GuiActions;
import com.ftxeven.aircore.core.util.Scheduler;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.*;

final class OpenCommand extends Subcommand {

    private final AirCore plugin;
    private final Targets targets;

    OpenCommand(AirCore plugin,
                Feedback feedback,
                Targets targets) {
        super(feedback, "open", "<gui-id> <player> [target] [args]", Arity.atLeast(2));
        this.plugin = plugin;
        this.targets = targets;
    }

    @Override
    public void execute(Invocation invocation) {
        CommandSender sender = invocation.sender();
        String[] args = invocation.args();
        String guiId = args[0];

        if (!GuiActions.enabled(plugin.guis().guis(), guiId)) {
            feedback.send(sender, "errors.access.gui-not-found", Map.of("gui", guiId));
            return;
        }

        Player viewer = Bukkit.getPlayerExact(args[1]);

        if (viewer == null) {
            feedback.playerNotOnline(sender, args[1]);
            return;
        }

        // a "key:value" token can't be a player name
        if (args.length > 2 && !args[2].contains(":")) {
            targets.find(sender, args[2], target -> open(viewer, guiId, target.uuid(), args, 3));
        } else {
            open(viewer, guiId, null, args, 2);
        }
    }

    private void open(Player viewer,
                      String guiId,
                      @Nullable UUID target,
                      String[] args,
                      int tokensFrom) {
        Map<String, Object> attributes = new HashMap<>();

        if (target != null) {
            attributes.put(GuiSession.ATTR_TARGET, target);
        }

        if (args.length > tokensFrom) {
            String tokens = String.join(" ", Arrays.copyOfRange(args, tokensFrom, args.length));

            // 'id:' names the home, kit or warp the screen is about
            ActionArgs.parse(tokens).forEach((key, value) ->
                    attributes.put(key.equals("id") ? SessionKeys.ID : key, value));
        }

        // the viewer may not be the sender: open on the viewer's own thread
        Scheduler.runEntity(viewer, () -> plugin.guis().guis().open(
                viewer,
                guiId,
                new HashMap<>(),
                OpenOptions.entry(attributes, List.of())
        ));
    }

    @Override
    protected Collection<String> suggestions(CommandSender sender,
                                             String[] args) {
        return switch (args.length) {
            case 1 -> List.copyOf(plugin.guis().guis().ids());
            case 2, 3 -> onlineNames();
            default -> List.of();
        };
    }
}