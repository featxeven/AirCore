package com.ftxeven.aircore.gui.action;

import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.config.FilterConfig;
import com.ftxeven.aircore.core.gui.action.ActionContext;
import com.ftxeven.aircore.core.gui.action.Actions;
import com.ftxeven.aircore.gui.GuiIds;
import com.ftxeven.aircore.gui.PluginGuiManager;
import com.ftxeven.aircore.gui.SessionKeys;
import com.ftxeven.aircore.gui.action.ConfirmGates.Check;
import com.ftxeven.aircore.model.Home;
import com.ftxeven.aircore.module.ModuleManager;
import com.ftxeven.aircore.module.homes.HomeTeleporter;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.service.Eligibility;
import com.ftxeven.aircore.service.ServiceManager;
import com.ftxeven.aircore.util.Scheduler;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

final class HomeActions {

    private static final String TARGET_PERMISSION = Permissions.Command.of("playerhome");

    private final ConfigManager configs;
    private final ServiceManager services;
    private final ModuleManager modules;

    HomeActions(PluginGuiManager guis) {
        this.configs = guis.configs();
        this.services = guis.services();
        this.modules = guis.modules();
    }

    void register(Actions actions, ConfirmGates gates) {
        gates.register(actions, "teleport_home", this::teleport, this::checkTeleport);
        gates.register(actions, "delete_home", this::delete, this::checkDelete);

        actions.register("favorite_home", (context, args) -> favorite(context, args, true))
                .register("unfavorite_home", (context, args) -> favorite(context, args, false))
                .register("customize_home", this::customize)
                .register("set_home_icon", this::setIcon);
    }

    // Teleport

    private void teleport(ActionContext context, String raw) {
        String name = GuiActions.requireId(context, GuiActions.args(context, raw));

        if (name == null) {
            return;
        }

        Player player = context.viewer();
        UUID owner = GuiActions.owner(context);
        Home home = reachable(player, owner, name).orElse(null);

        if (home == null) {
            stale(name).send(player, configs, context.messenger());
            return;
        }

        boolean self = GuiActions.isOwn(context);
        Map<String, String> placeholders = new LinkedHashMap<>();

        if (!self) {
            services.players().formatDisplayName(placeholders, "target", owner);
        }

        placeholders.put("name", home.name());

        Scheduler.runEntity(player, () -> HomeTeleporter.to(
                context.messenger(),
                configs,
                services,
                modules::homes,
                modules::teleport,
                player,
                home.position(),
                self ? "homes.teleported.self" : "homes.teleported.other",
                self ? "homes.cancelled.self" : "homes.cancelled.other",
                placeholders,
                () -> { }));
    }

    private Check checkTeleport(ActionContext context, Map<String, String> args) {
        String name = GuiActions.id(context, args);

        if (name == null) {
            return Check.SKIP;
        }

        Player player = context.viewer();
        Home home = reachable(player, GuiActions.owner(context), name).orElse(null);

        if (home == null) {
            return Check.deny(stale(name));
        }

        String world = home.position().world();

        return modules.homes().blocksWorld(player, world)
                ? Check.deny(new Eligibility.Denied("homes.errors.blocked-world", Map.of("world", world)))
                : Check.ask(GuiIds.CONFIRM_HOME, Map.of(SessionKeys.ID, name));
    }

    // Delete

    private void delete(ActionContext context, String raw) {
        String name = GuiActions.requireId(context, GuiActions.args(context, raw));

        if (name == null) {
            return;
        }

        Player player = context.viewer();
        UUID owner = GuiActions.owner(context);

        if (reachable(player, owner, name).isEmpty() || !modules.homes().delete(owner, name)) {
            stale(name).send(player, configs, context.messenger());
            return;
        }

        if (GuiActions.isOwn(context)) {
            context.messenger().send(player, configs.lang().get("homes.deleted.self"), Map.of("name", name));
            return;
        }

        Map<String, String> forAdmin = new LinkedHashMap<>();
        services.players().formatDisplayName(forAdmin, "target", owner);
        forAdmin.put("name", name);
        context.messenger().send(player, configs.lang().get("homes.deleted.other"), forAdmin);

        Player target = Bukkit.getPlayer(owner);

        if (target != null) {
            Map<String, String> forTarget = new LinkedHashMap<>();
            services.players().formatDisplayName(forTarget, "player", player.getUniqueId());
            forTarget.put("name", name);
            context.messenger().send(target, configs.lang().get("homes.deleted.by"), forTarget);
        }
    }

    private Check checkDelete(ActionContext context, Map<String, String> args) {
        String name = GuiActions.id(context, args);

        return name == null || reachable(context.viewer(), GuiActions.owner(context), name).isEmpty()
                ? Check.SKIP
                : Check.ask(GuiIds.CONFIRM_DELETE_HOME, Map.of(SessionKeys.ID, name));
    }

    // The viewer's own homes. The screen redraws itself after actions

    private void favorite(ActionContext context, String raw, boolean favorite) {
        String name = GuiActions.requireId(context, GuiActions.args(context, raw));

        if (name != null && GuiActions.isOwn(context)) {
            modules.homes().setFavorite(context.viewer().getUniqueId(), name, favorite);
        }
    }

    private void customize(ActionContext context, String raw) {
        String name = GuiActions.requireId(context, GuiActions.args(context, raw));

        if (name != null
                && GuiActions.isOwn(context)
                && modules.homes().find(context.viewer().getUniqueId(), name).isPresent()) {
            GuiActions.open(context, GuiIds.CUSTOMIZE_HOME, GuiActions.withoutId(raw), Map.of(SessionKeys.ID, name));
        }
    }

    private void setIcon(ActionContext context, String raw) {
        Map<String, String> args = GuiActions.args(context, raw);
        String name = GuiActions.requireId(context, args);
        String icon = args.get("icon");

        if (name == null) {
            return;
        }

        if (icon == null || icon.isBlank()) {
            GuiActions.missing(context, "'icon:<id|all>'");
            return;
        }

        Player player = context.viewer();

        if (!GuiActions.isOwn(context) || modules.homes().find(player.getUniqueId(), name).isEmpty()) {
            return;
        }

        boolean reset = icon.equalsIgnoreCase(FilterConfig.ALL_ID);

        if (reset || configs.filter().homeIcon(icon).map(found -> found.isAccessibleTo(player)).orElse(false)) {
            modules.homes().setIcon(player.getUniqueId(), name, reset ? null : icon);
        }
    }

    // Shared

    // someone else's homes need a permission, which may be gone since the screen opened
    private Optional<Home> reachable(Player viewer, UUID owner, String name) {
        return owner.equals(viewer.getUniqueId()) || viewer.hasPermission(TARGET_PERMISSION)
                ? modules.homes().find(owner, name)
                : Optional.empty();
    }

    private static Eligibility.Denied stale(String name) {
        return new Eligibility.Denied("errors.general.stale-entry", Map.of("name", name));
    }
}