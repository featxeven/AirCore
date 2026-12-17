package com.ftxeven.aircore.gui.action;

import com.ftxeven.aircore.command.player.PlayerTargetResolver;
import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.core.action.ActionTokens;
import com.ftxeven.aircore.core.gui.GuiManager;
import com.ftxeven.aircore.core.gui.action.GuiActionContext;
import com.ftxeven.aircore.util.Placeholders;
import com.ftxeven.aircore.util.Scheduler;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Map;

public final class ActionSupport {

    private ActionSupport() {
    }

    public static boolean guiEnabled(GuiManager guis,
                                     String guiId) {
        return guis.definition(guiId).map(gui -> gui.settings().enabled()).orElse(false);
    }

    public static void refreshLater(GuiActionContext context) {
        Player viewer = context.viewer();
        GuiManager manager = context.manager();

        Scheduler.runEntityLater(viewer, () -> manager.refresh(viewer), 1L);
    }

    public static @Nullable Player resolveOnlineTarget(GuiActionContext context,
                                                       ConfigManager configs,
                                                       PlayerTargetResolver resolver,
                                                       @Nullable String token) {
        if (token == null || token.isBlank()) {
            context.logger().warning("Action on item '" + context.itemKey() + "' in GUI '" + context.guiId()
                    + "' is missing a required 'target:' argument - it will not do anything until this is fixed");
            return null;
        }

        Player online = resolver.onlinePlayer(token).orElse(null);
        if (online == null) {
            context.messenger().send(
                    context.viewer(),
                    configs.lang().get("errors.access.player-not-found"),
                    Map.of("player", token));
        }

        return online;
    }

    public static @Nullable String resolveArgOrAttribute(GuiActionContext context,
                                                         String rawArgs,
                                                         String key) {
        String explicit = ActionTokens.parse(rawArgs).get(key);
        if (explicit != null && !explicit.isBlank()) {
            return Placeholders.apply(context.viewer(), explicit, context.placeholders());
        }

        return context.session().attribute(key, String.class);
    }
}