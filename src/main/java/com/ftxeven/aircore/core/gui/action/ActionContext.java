package com.ftxeven.aircore.core.gui.action;

import com.ftxeven.aircore.core.action.ActionScope;
import com.ftxeven.aircore.core.gui.GuiManager;
import com.ftxeven.aircore.core.gui.GuiSession;
import com.ftxeven.aircore.core.message.Messenger;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.function.Function;
import java.util.logging.Logger;

// 'placeholders' is what conditions and commands read. 'display' is the same with every value made safe to render
// as MiniMessage (typed text is data, never tags). Wherever nothing is typed, they are the same map
public record ActionContext(Player viewer,
                            GuiSession session,
                            GuiManager manager,
                            Messenger messenger,
                            Map<String, String> placeholders,
                            Map<String, String> display,
                            Function<String, String> flagResolver,
                            String itemKey,
                            Logger logger
) implements ActionScope {

    public String guiId() {
        return session.definition().id();
    }

    @Override
    public CommandSender sender() {
        return viewer;
    }

    @Override
    public java.util.List<Player> recipients(String token) {
        return manager.recipients(token);
    }

    @Override
    public String origin() {
        return "item '" + itemKey + "' in GUI '" + guiId() + "'";
    }

    @Override
    public void onSettled() {
        manager.redrawIfCurrent(viewer, session);
    }
}