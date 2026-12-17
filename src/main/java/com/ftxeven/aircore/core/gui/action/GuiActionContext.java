package com.ftxeven.aircore.core.gui.action;

import com.ftxeven.aircore.core.action.ActionContext;
import com.ftxeven.aircore.core.gui.GuiManager;
import com.ftxeven.aircore.core.gui.GuiSession;
import com.ftxeven.aircore.util.Messenger;
import com.ftxeven.aircore.util.Placeholders;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.function.Function;
import java.util.logging.Logger;

public record GuiActionContext(Player viewer,
                               GuiSession session,
                               GuiManager manager,
                               Messenger messenger,
                               Map<String, String> placeholders,
                               Function<String, String> placeholderResolver,
                               Function<String, String> flagResolver,
                               String itemKey,
                               Logger logger
) implements ActionContext {

    public String guiId() {
        return session.definition().id();
    }

    @Override
    public Player sender() {
        return viewer;
    }

    @Override
    public String origin() {
        return "item '" + itemKey + "' in GUI '" + guiId() + "'";
    }

    @Override
    public String resolve(String text) {
        return Placeholders.apply(viewer, text, placeholders);
    }

    @Override
    public void afterDeferred() {
        manager.redrawIfCurrent(viewer, session);
    }
}