package com.ftxeven.aircore.command.player.homes;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.command.Screens.Screen;
import com.ftxeven.aircore.core.command.argument.Targets.Target;
import com.ftxeven.aircore.core.gui.GuiSession;
import com.ftxeven.aircore.core.message.Lines;
import com.ftxeven.aircore.gui.GuiIds;
import com.ftxeven.aircore.gui.SessionKeys;
import com.ftxeven.aircore.gui.render.GuiPlaceholders;
import com.ftxeven.aircore.model.Home;
import com.ftxeven.aircore.module.homes.HomeMessages;
import com.ftxeven.aircore.module.homes.HomesModule;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.service.Outcome;
import com.ftxeven.aircore.core.util.Scheduler;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

// "/home [name]" goes to the sender's homes, "/playerhome <player> [name]" to someone else's
public final class HomeCommand extends BaseCommand {

    private static final String TELEPORT_PERMISSION = Permissions.Command.teleport("playerhome");

    private final boolean ofOthers;

    private HomeCommand(Context ctx, String key, boolean ofOthers) {
        super(ctx, key);
        this.ofOthers = ofOthers;
    }

    public static HomeCommand own(Context ctx) {
        return new HomeCommand(ctx, "home", false);
    }

    public static HomeCommand others(Context ctx) {
        return new HomeCommand(ctx, "playerhome", true);
    }

    @Override
    public boolean playerOnly() {
        return true;
    }

    @Override
    public Arity arity(CommandSender sender) {
        if (!ofOthers) {
            return Arity.between(0, 1);
        }

        return Arity.between(1, sender.hasPermission(TELEPORT_PERMISSION) ? 2 : 1);
    }

    @Override
    protected boolean showsOthersUsage(CommandSender sender) {
        return ofOthers && sender.hasPermission(TELEPORT_PERMISSION);
    }

    @Override
    public void execute(Invocation invocation) {
        Player player = invocation.player();

        if (!ofOthers) {
            visitOwn(invocation, invocation.arg(0));
            return;
        }

        String name = invocation.arg(1);

        if (name != null && !feedback().requirePermission(player, TELEPORT_PERMISSION)) {
            return;
        }

        targets().resolve(player, invocation.args()[0], access(), target -> {
            if (target instanceof Target.Single single) {
                if (single.self()) {
                    visitOwn(invocation, name);
                } else {
                    visitOther(invocation, single.uuid(), name);
                }
            }
        });
    }

    private void visitOwn(Invocation invocation, @Nullable String name) {
        Player player = invocation.player();
        UUID owner = player.getUniqueId();
        HomesModule homes = modules().homes();

        if (name != null) {
            homes.find(owner, name).ifPresentOrElse(
                    home -> travel(invocation, home),
                    () -> services().notices().send(player, HomeMessages.notFound(name)));
            return;
        }

        if (screens().open(player, Screen.of(GuiIds.HOMES))) {
            return;
        }

        switch (homes.teleportOrList(player, () -> completeCooldown(invocation))) {
            case Outcome.Ok<List<Home>>(List<Home> several) -> {
                if (!several.isEmpty()) {
                    homes.messages().list(player, owner, several);
                }
            }
            case Outcome.Denied<List<Home>> denied -> services().notices().report(player, denied);
        }
    }

    private void visitOther(Invocation invocation, UUID owner, @Nullable String name) {
        Player player = invocation.player();
        HomesModule homes = modules().homes();

        Scheduler.continueOn(player, homes.warm(owner), (ignored, error) -> {
            if (error != null) {
                feedback().send(player, "errors.database");
                return;
            }

            if (name == null) {
                Screen list = new Screen(GuiIds.PLAYER_HOMES, Map.of(GuiSession.ATTR_TARGET, owner),
                        Map.of(), Lines.NO_FLAGS);

                if (!screens().open(player, list)) {
                    homes.messages().list(player, owner, homes.findAll(owner));
                }
                return;
            }

            homes.find(owner, name).ifPresentOrElse(
                    home -> travel(invocation, home),
                    () -> services().notices().send(player, homes.messages().notFoundFor(owner, name)));
        });
    }

    // asks in the confirm GUI when it is on, then teleports
    private void travel(Invocation invocation, Home home) {
        Player player = invocation.player();
        UUID owner = home.owner();
        boolean own = owner.equals(player.getUniqueId());

        Map<String, String> placeholders = own ? new LinkedHashMap<>() : feedback().targetPlaceholders(owner);
        placeholders.putAll(GuiPlaceholders.homeWithIcon(configs(), home));

        screens().confirm(player,
                new Screen(
                        own ? GuiIds.CONFIRM_HOME : GuiIds.CONFIRM_PLAYER_HOME,
                        own ? Map.of(SessionKeys.ID, home.name())
                                : Map.of(SessionKeys.ID, home.name(), GuiSession.ATTR_TARGET, owner),
                        placeholders,
                        Lines.NO_FLAGS),
                () -> services().notices().report(player,
                        modules().homes().teleport(player, home, () -> completeCooldown(invocation))));
    }
}