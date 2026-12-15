package com.ftxeven.aircore.core.gui.action;

import com.ftxeven.aircore.core.action.ActionRegistry;

public final class GuiActions {

    private GuiActions() {
    }

    public static void register(ActionRegistry<GuiActionContext> registry) {
        registry
                .register("close", (ctx, args) -> ctx.viewer().closeInventory())
                .register("refresh", (ctx, args) -> ctx.manager().refresh(ctx.viewer()))
                .register("page", new PageAction())
                .register("open", new OpenAction());
    }
}