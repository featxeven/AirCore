package com.ftxeven.aircore.gui.action;

import com.ftxeven.aircore.core.gui.action.ActionContext;
import com.ftxeven.aircore.core.gui.action.Actions;
import com.ftxeven.aircore.gui.GuiIds;
import com.ftxeven.aircore.gui.PluginGuiManager;
import com.ftxeven.aircore.gui.SessionKeys;
import com.ftxeven.aircore.gui.action.ConfirmGates.Check;
import com.ftxeven.aircore.model.Kit;
import com.ftxeven.aircore.module.ModuleManager;
import com.ftxeven.aircore.service.Outcome;
import com.ftxeven.aircore.service.ServiceManager;
import org.bukkit.entity.Player;

import java.util.Map;

final class KitActions {

    private static final String COMMAND_KEY = "kit";

    private final ServiceManager services;
    private final ModuleManager modules;

    KitActions(PluginGuiManager guis) {
        this.services = guis.services();
        this.modules = guis.modules();
    }

    void register(Actions actions, ConfirmGates gates) {
        gates.register(actions, "claim_kit", this::claim, this::checkClaim);
        actions.register("view_kit", this::view);
    }

    private void claim(ActionContext context, String raw) {
        String id = GuiActions.requireId(context, GuiActions.args(context, raw));

        if (id == null) {
            return;
        }

        Kit kit = modules.kits().find(id).orElse(null);

        if (kit == null) {
            GuiActions.missing(context, "a registered kit, and '" + id + "' isn't one");
            return;
        }

        Player player = context.viewer();

        switch (modules.kits().claim(player, kit)) {
            case Outcome.Ok<Boolean>(Boolean dropped) -> {
                services.commandCooldowns().start(COMMAND_KEY, player, new String[]{kit.name()});
                modules.kits().messages().claimed(player, kit, dropped);
            }
            case Outcome.Denied<Boolean> denied -> services.notices().report(player, denied);
        }
    }

    private Check checkClaim(ActionContext context, Map<String, String> args) {
        String id = GuiActions.id(context, args);
        Kit kit = id != null ? modules.kits().find(id).orElse(null) : null;

        if (kit == null) {
            return Check.SKIP;
        }

        return modules.kits().check(context.viewer(), kit) instanceof Outcome.Denied<Void> denied
                ? Check.deny(denied.denial())
                : Check.ask(GuiIds.CONFIRM_KIT, Map.of(SessionKeys.ID, id));
    }

    private void view(ActionContext context, String raw) {
        String id = GuiActions.requireId(context, GuiActions.args(context, raw));

        if (id != null) {
            GuiActions.open(context, GuiIds.KIT_PREVIEW, GuiActions.withoutId(raw), Map.of(SessionKeys.ID, id));
        }
    }
}