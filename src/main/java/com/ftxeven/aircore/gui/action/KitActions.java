package com.ftxeven.aircore.gui.action;

import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.core.gui.action.ActionContext;
import com.ftxeven.aircore.core.gui.action.Actions;
import com.ftxeven.aircore.gui.GuiIds;
import com.ftxeven.aircore.gui.PluginGuiManager;
import com.ftxeven.aircore.gui.SessionKeys;
import com.ftxeven.aircore.gui.action.ConfirmGates.Check;
import com.ftxeven.aircore.model.Kit;
import com.ftxeven.aircore.module.ModuleManager;
import com.ftxeven.aircore.module.kits.KitClaimHandler;
import com.ftxeven.aircore.module.kits.KitClaimMessages;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.service.Eligibility;
import org.bukkit.entity.Player;

import java.util.Map;

final class KitActions {

    private final ConfigManager configs;
    private final ModuleManager modules;

    KitActions(PluginGuiManager guis) {
        this.configs = guis.configs();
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

        if (!Permissions.Access.hasKit(player, kit.name())) {
            KitClaimMessages.noPermission(kit).send(player, configs, context.messenger());
            return;
        }

        KitClaimHandler.Verdict verdict = modules.kits().claim(player, kit);
        KitClaimMessages.applySelfVerdict(player, kit, verdict, configs, context.messenger());
    }

    private Check checkClaim(ActionContext context, Map<String, String> args) {
        String id = GuiActions.id(context, args);
        Kit kit = id != null ? modules.kits().find(id).orElse(null) : null;

        if (kit == null) {
            return Check.SKIP;
        }

        Player player = context.viewer();

        if (!Permissions.Access.hasKit(player, kit.name())) {
            return Check.deny(KitClaimMessages.noPermission(kit));
        }

        return modules.kits().preview(player, kit)
                .map(verdict -> Check.deny(
                        (Eligibility.Denied) KitClaimMessages.self(player, kit, verdict, configs)))
                .orElseGet(() -> Check.ask(GuiIds.CONFIRM_KIT, Map.of(SessionKeys.ID, id)));
    }

    private void view(ActionContext context, String raw) {
        String id = GuiActions.requireId(context, GuiActions.args(context, raw));

        if (id != null) {
            GuiActions.open(context, GuiIds.KIT_PREVIEW, GuiActions.withoutId(raw), Map.of(SessionKeys.ID, id));
        }
    }
}