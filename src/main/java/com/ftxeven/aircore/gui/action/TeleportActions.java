package com.ftxeven.aircore.gui.action;

import com.ftxeven.aircore.command.player.PlayerLookup;
import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.core.command.argument.Targets;
import com.ftxeven.aircore.core.gui.GuiSession;
import com.ftxeven.aircore.core.gui.action.ActionContext;
import com.ftxeven.aircore.core.gui.action.Actions;
import com.ftxeven.aircore.gui.GuiIds;
import com.ftxeven.aircore.gui.PluginGuiManager;
import com.ftxeven.aircore.gui.SessionKeys;
import com.ftxeven.aircore.gui.action.ConfirmGates.Check;
import com.ftxeven.aircore.model.NamedLocation;
import com.ftxeven.aircore.model.TeleportType;
import com.ftxeven.aircore.module.ModuleManager;
import com.ftxeven.aircore.module.teleport.TeleportMessages;
import com.ftxeven.aircore.module.teleport.TeleportRequests;
import com.ftxeven.aircore.service.Denial;
import com.ftxeven.aircore.service.Outcome;
import com.ftxeven.aircore.service.ServiceManager;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Map;

final class TeleportActions {

    private static final String BACK_COMMAND_KEY = "back";
    private static final String WARP_COMMAND_KEY = "warp";
    private static final String TPA_COMMAND_KEY = "tpa";
    private static final String TPAHERE_COMMAND_KEY = "tpahere";

    private final ConfigManager configs;
    private final ServiceManager services;
    private final ModuleManager modules;
    private final PlayerLookup players;

    TeleportActions(PluginGuiManager guis, PlayerLookup players) {
        this.configs = guis.configs();
        this.services = guis.services();
        this.modules = guis.modules();
        this.players = players;
    }

    void register(Actions actions, ConfirmGates gates) {
        gates.register(actions, "teleport_warp", this::warp, this::checkWarp);
        gates.register(actions, "teleport_back", this::back, this::checkBack);
        gates.register(actions, "tpa", this::tpa, this::checkTpa);
        gates.register(actions, "tpahere", this::tpaHere, this::checkTpaHere);
        gates.register(actions, "tpahere_all", this::tpaHereAll, this::checkTpaHereAll);
    }

    private void warp(ActionContext context, String raw) {
        String name = GuiActions.requireId(context, GuiActions.args(context, raw));

        if (name == null) {
            return;
        }

        NamedLocation warp = modules.teleport().warps().find(name).orElse(null);

        if (warp == null) {
            GuiActions.missing(context, "a registered warp, and '" + name + "' isn't one");
            return;
        }

        Player player = context.viewer();

        services.notices().report(player, modules.teleport().warp(player, warp,
                () -> services.commandCooldowns().start(WARP_COMMAND_KEY, player, new String[]{warp.key()})));
    }

    private Check checkWarp(ActionContext context, Map<String, String> args) {
        String name = GuiActions.id(context, args);
        NamedLocation warp = name != null ? modules.teleport().warps().find(name).orElse(null) : null;

        if (warp == null) {
            return Check.SKIP;
        }

        return modules.teleport().checkWarp(context.viewer(), warp) instanceof Outcome.Denied<Void> denied
                ? Check.deny(denied.denial())
                : Check.ask(GuiIds.CONFIRM_WARP, Map.of(SessionKeys.ID, name));
    }

    private void back(ActionContext context, String raw) {
        Player player = context.viewer();

        services.notices().report(player, modules.teleport().back(player,
                () -> services.commandCooldowns().start(BACK_COMMAND_KEY, player, new String[0])));
    }

    private Check checkBack(ActionContext context, Map<String, String> args) {
        return modules.teleport().lastLocation(context.viewer().getUniqueId()).isPresent()
                ? Check.ask(GuiIds.CONFIRM_BACK)
                : Check.deny(TeleportMessages.noBackLocation());
    }

    private void tpa(ActionContext context, String raw) {
        send(context, raw, TeleportType.TPA);
    }

    private void tpaHere(ActionContext context, String raw) {
        send(context, raw, TeleportType.TPAHERE);
    }

    private void send(ActionContext context, String raw, TeleportType type) {
        Player sender = context.viewer();
        Player target = online(context, GuiActions.args(context, raw));

        if (target != null && !services.notices().report(sender, requests().send(sender, target, type))) {
            String commandKey = type == TeleportType.TPAHERE ? TPAHERE_COMMAND_KEY : TPA_COMMAND_KEY;
            services.commandCooldowns().start(commandKey, sender, new String[]{target.getName()});
        }
    }

    private void tpaHereAll(ActionContext context, String raw) {
        Player sender = context.viewer();

        if (!services.notices().report(sender, requests().sendHereToAll(sender))) {
            services.commandCooldowns().start(TPAHERE_COMMAND_KEY, sender,
                    new String[]{configs.commands().selectors().get(Targets.Selector.ALL)});
        }
    }

    private Check checkTpa(ActionContext context, Map<String, String> args) {
        return checkRequest(context, args, GuiIds.CONFIRM_TPA);
    }

    private Check checkTpaHere(ActionContext context, Map<String, String> args) {
        return checkRequest(context, args, GuiIds.CONFIRM_TPAHERE);
    }

    private Check checkRequest(ActionContext context, Map<String, String> args, String guiId) {
        Player sender = context.viewer();
        String name = GuiActions.targetName(context, args);
        Player target = name != null ? players.online(name).orElse(null) : null;

        if (target == null || !requests().confirms(sender) || !requests().check(sender, target).ok()) {
            return Check.SKIP;
        }

        return Check.ask(guiId, Map.of(GuiSession.ATTR_TARGET, target.getUniqueId()));
    }

    private Check checkTpaHereAll(ActionContext context, Map<String, String> args) {
        Player anchor = context.viewer();

        if (requests().checkHereToAll(anchor) instanceof Outcome.Denied<Void> denied) {
            return Check.deny(denied.denial());
        }

        return requests().confirms(anchor) ? Check.ask(GuiIds.CONFIRM_TPAHERE_ALL) : Check.SKIP;
    }

    private TeleportRequests requests() {
        return modules.teleport().requests();
    }

    private @Nullable Player online(ActionContext context, Map<String, String> args) {
        String name = GuiActions.targetName(context, args);

        if (name == null || name.isBlank()) {
            GuiActions.missing(context, "'target:<player>'");
            return null;
        }

        Player online = players.online(name).orElse(null);

        if (online == null) {
            services.notices().send(context.viewer(),
                    new Denial("errors.access.player-not-found", Map.of("player", name)));
        }

        return online;
    }
}