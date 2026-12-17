package com.ftxeven.aircore.core.gui.action;

import com.ftxeven.aircore.core.action.ActionRegistry;
import com.ftxeven.aircore.core.action.ActionTokens;
import com.ftxeven.aircore.core.gui.GuiSession;

import java.util.Map;

// [page] to:previous|next|first|last|N

public final class PageAction implements ActionRegistry.Handler<GuiActionContext> {

    @Override
    public void execute(GuiActionContext context,
                        String args) {
        Map<String, String> parsed = ActionTokens.parse(args);
        String to = parsed.get("to");

        if (to == null) {
            context.logger().warning("[page] action requires 'to:' (previous/next/first/last/N), got '" + args + "'");
            return;
        }

        GuiSession session = context.session();
        Integer next = Cycle.resolvePage(
                session.page(),
                session.totalPages(),
                to.trim(),
                context.logger(),
                "[page] action");

        if (next == null) {
            return;
        }

        session.page(next);
        context.manager().refresh(context.viewer());
    }
}