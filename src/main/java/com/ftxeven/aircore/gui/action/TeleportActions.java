package com.ftxeven.aircore.gui.action;

import com.ftxeven.aircore.command.player.PlayerLookup;
import com.ftxeven.aircore.config.ConfigManager;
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
import com.ftxeven.aircore.module.StoredLocations;
import com.ftxeven.aircore.module.teleport.DestinationSource;
import com.ftxeven.aircore.module.teleport.TeleportMessages;
import com.ftxeven.aircore.module.teleport.TeleportModule;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.service.Eligibility;
import com.ftxeven.aircore.service.ServiceManager;
import com.ftxeven.aircore.util.MiniText;
import com.ftxeven.aircore.util.Scheduler;
import com.ftxeven.aircore.util.TimeFormatter;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;

final class TeleportActions {

    private static final String BACK_COMMAND_KEY = "back";
    private static final String TPAHERE_ALL_PERMISSION = Permissions.Command.all("tpahere");
    private static final String TPAHERE_RECEIVED = "teleport.tpa.here-received-from";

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

    // Warps

    private void warp(ActionContext context, String raw) {
        String name = GuiActions.requireId(context, GuiActions.args(context, raw));

        if (name == null) {
            return;
        }

        NamedLocation warp = modules.teleport().findWarp(name).orElse(null);

        if (warp == null) {
            GuiActions.missing(context, "a registered warp, and '" + name + "' isn't one");
            return;
        }

        Player player = context.viewer();
        Eligibility.Denied denial = denial(player, warp);

        if (denial != null) {
            denial.send(player, configs, context.messenger());
            return;
        }

        switch (StoredLocations.resolve(warp.position())) {
            case StoredLocations.Resolution.Ready(Location destination) -> warpTo(context, warp, destination);
            case StoredLocations.Resolution.WorldMissing(String world) -> context.messenger().send(
                    player, configs.lang().get("errors.general.world-not-found"), Map.of("world", world));
        }
    }

    private void warpTo(ActionContext context, NamedLocation warp, Location destination) {
        Player player = context.viewer();
        String name = MiniText.mini().escapeTags(warp.key());

        Scheduler.runEntity(player, () -> modules.teleport().teleportWithCountdown(
                player,
                player,
                DestinationSource.fixed(destination),
                TeleportType.WARP,
                TeleportMessages.session(
                        context.messenger(),
                        configs,
                        services,
                        player,
                        player,
                        destination.getWorld(),
                        null,
                        "teleport.warps.cancelled",
                        Map.of("name", name),
                        () -> context.messenger().send(
                                player,
                                configs.lang().get("teleport.warps.teleported.self"),
                                Map.of("name", name)))));
    }

    private Check checkWarp(ActionContext context, Map<String, String> args) {
        String name = GuiActions.id(context, args);
        NamedLocation warp = name != null ? modules.teleport().findWarp(name).orElse(null) : null;

        if (warp == null) {
            return Check.SKIP;
        }

        Eligibility.Denied denial = denial(context.viewer(), warp);

        return denial != null
                ? Check.deny(denial)
                : Check.ask(GuiIds.CONFIRM_WARP, Map.of(SessionKeys.ID, name));
    }

    // why a warp can't be used, null when it can
    private Eligibility.@Nullable Denied denial(Player player, NamedLocation warp) {
        if (!Permissions.Access.hasWarp(player, warp.key())) {
            return TeleportMessages.warpNoPermission(warp);
        }

        return modules.teleport().isWarpingDisabled(player, warp.position().world())
                ? TeleportMessages.warpBlockedWorld(warp)
                : null;
    }

    // Back

    private void back(ActionContext context, String raw) {
        Player player = context.viewer();

        Scheduler.runEntity(player, () -> modules.teleport().teleportBack(
                player,
                () -> services.commandCooldowns().complete(BACK_COMMAND_KEY, player, new String[0])));
    }

    private Check checkBack(ActionContext context, Map<String, String> args) {
        return modules.teleport().back().peek(context.viewer().getUniqueId()).isPresent()
                ? Check.ask(GuiIds.CONFIRM_BACK)
                : Check.deny(TeleportMessages.backNoLocation());
    }

    // Requests

    private void tpa(ActionContext context, String raw) {
        Player target = online(context, GuiActions.args(context, raw));

        if (target != null) {
            send(context, target, TeleportType.TPA, "teleport.tpa.sent-to", "teleport.tpa.received-from");
        }
    }

    private void tpaHere(ActionContext context, String raw) {
        Player target = online(context, GuiActions.args(context, raw));

        if (target != null) {
            send(context, target, TeleportType.TPAHERE, "teleport.tpa.here-sent-to", TPAHERE_RECEIVED);
        }
    }

    private void tpaHereAll(ActionContext context, String raw) {
        Player anchor = context.viewer();

        if (!anchor.hasPermission(TPAHERE_ALL_PERMISSION)) {
            noPermission().send(anchor, configs, context.messenger());
            return;
        }

        List<Player> targets = others(anchor);

        if (targets.isEmpty()) {
            context.messenger().send(anchor, configs.lang().get("errors.access.no-players-online"));
            return;
        }

        TeleportMessages.sendTpahereToAll(context.messenger(), configs, services, modules.teleport(),
                anchor, targets, TPAHERE_RECEIVED);
    }

    private void send(ActionContext context,
                      Player target,
                      TeleportType type,
                      String sentKey,
                      String receivedKey) {
        TeleportMessages.sendTeleportRequest(context.messenger(), configs, services, modules.teleport(),
                context.viewer(), target, type, sentKey, receivedKey, () -> { });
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
        TeleportModule teleport = modules.teleport();

        if (target == null
                || !teleport.sendConfirmationRequired(sender)
                || teleport.previewRequest(sender, target).isPresent()) {
            return Check.SKIP;
        }

        return Check.ask(guiId, Map.of(GuiSession.ATTR_TARGET, target.getUniqueId()));
    }

    private Check checkTpaHereAll(ActionContext context, Map<String, String> args) {
        Player anchor = context.viewer();

        if (!anchor.hasPermission(TPAHERE_ALL_PERMISSION)) {
            return Check.deny(noPermission());
        }

        TeleportModule teleport = modules.teleport();
        OptionalDouble cooldown = teleport.previewRequestAll(anchor);

        if (cooldown.isPresent()) {
            String timeout = TimeFormatter.duration(
                    Duration.ofSeconds((long) Math.ceil(cooldown.getAsDouble())),
                    configs.main().formatting(),
                    configs.lang());

            return Check.deny(new Eligibility.Denied(
                    "teleport.tpa.errors.cooldown-all", Map.of("timeout", timeout)));
        }

        if (others(anchor).isEmpty()) {
            return Check.deny(new Eligibility.Denied("errors.access.no-players-online"));
        }

        return teleport.sendConfirmationRequired(anchor)
                ? Check.ask(GuiIds.CONFIRM_TPAHERE_ALL)
                : Check.SKIP;
    }

    // the player a request goes to, saying so when they aren't online
    private @Nullable Player online(ActionContext context, Map<String, String> args) {
        String name = GuiActions.targetName(context, args);

        if (name == null || name.isBlank()) {
            GuiActions.missing(context, "'target:<player>'");
            return null;
        }

        Player online = players.online(name).orElse(null);

        if (online == null) {
            context.messenger().send(context.viewer(),
                    configs.lang().get("errors.access.player-not-found"), Map.of("player", name));
        }

        return online;
    }

    private static List<Player> others(Player excluded) {
        List<Player> others = new ArrayList<>(Bukkit.getOnlinePlayers());
        others.removeIf(online -> online.getUniqueId().equals(excluded.getUniqueId()));
        return others;
    }

    private static Eligibility.Denied noPermission() {
        return new Eligibility.Denied("errors.access.no-permission", Map.of("permission", TPAHERE_ALL_PERMISSION));
    }
}