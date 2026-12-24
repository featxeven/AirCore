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
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.service.Denial;
import com.ftxeven.aircore.service.ServiceManager;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

final class HomeActions {

    private static final String TARGET_PERMISSION = Permissions.Command.of("playerhome");
    private static final String TELEPORT_PERMISSION = Permissions.Command.teleport("playerhome");
    private static final String DELETE_PERMISSION = Permissions.Command.of("playerhome.delete");

    private static final String HOME_COMMAND_KEY = "home";
    private static final String PLAYER_HOME_COMMAND_KEY = "playerhome";
    private static final String DELETE_COMMAND_KEY = "deletehome";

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

    private void teleport(ActionContext context, String raw) {
        String name = GuiActions.requireId(context, GuiActions.args(context, raw));

        if (name == null) {
            return;
        }

        Player player = context.viewer();
        Home home = reachable(player, GuiActions.owner(context), name).orElse(null);

        if (home == null) {
            services.notices().send(player, stale(name));
            return;
        }

        boolean own = GuiActions.isOwn(context);

        if (!own && !player.hasPermission(TELEPORT_PERMISSION)) {
            services.notices().send(player, noPermission(TELEPORT_PERMISSION));
            return;
        }

        String commandKey = own ? HOME_COMMAND_KEY : PLAYER_HOME_COMMAND_KEY;
        String[] typed = own
                ? new String[]{home.name()}
                : new String[]{context.placeholders().get("target_realname"), home.name()};

        // the callback only runs once the player has arrived
        services.notices().report(player, modules.homes().teleport(player, home,
                () -> services.commandCooldowns().start(commandKey, player, typed)));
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
                ? Check.deny(new Denial("homes.errors.blocked-world", Map.of("world", world)))
                : Check.ask(GuiIds.CONFIRM_HOME, Map.of(SessionKeys.ID, name));
    }

    private void delete(ActionContext context, String raw) {
        String name = GuiActions.requireId(context, GuiActions.args(context, raw));

        if (name == null) {
            return;
        }

        Player player = context.viewer();
        UUID owner = GuiActions.owner(context);
        boolean own = GuiActions.isOwn(context);

        if (!own && !player.hasPermission(DELETE_PERMISSION)) {
            services.notices().send(player, noPermission(DELETE_PERMISSION));
            return;
        }

        if (reachable(player, owner, name).isEmpty() || !modules.homes().delete(owner, name)) {
            services.notices().send(player, stale(name));
            return;
        }

        // /deletehome only removes your own homes, so removing someone else's has no command to cool down
        if (own) {
            services.commandCooldowns().start(DELETE_COMMAND_KEY, player, new String[]{name});
        }

        modules.homes().messages().deleted(player, owner, name);
    }

    private Check checkDelete(ActionContext context, Map<String, String> args) {
        String name = GuiActions.id(context, args);

        return name == null || reachable(context.viewer(), GuiActions.owner(context), name).isEmpty()
                ? Check.SKIP
                : Check.ask(GuiIds.CONFIRM_DELETE_HOME, Map.of(SessionKeys.ID, name));
    }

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

    private Optional<Home> reachable(Player viewer, UUID owner, String name) {
        return owner.equals(viewer.getUniqueId()) || viewer.hasPermission(TARGET_PERMISSION)
                ? modules.homes().find(owner, name)
                : Optional.empty();
    }

    private static Denial stale(String name) {
        return new Denial("errors.general.stale-entry", Map.of("name", name));
    }

    private static Denial noPermission(String permission) {
        return new Denial("errors.access.no-permission", Map.of("permission", permission));
    }
}