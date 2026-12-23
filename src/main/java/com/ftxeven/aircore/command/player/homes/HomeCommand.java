package com.ftxeven.aircore.command.player.homes;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.command.Screens.Screen;
import com.ftxeven.aircore.core.command.argument.Targets.Target;
import com.ftxeven.aircore.core.gui.GuiSession;
import com.ftxeven.aircore.gui.GuiIds;
import com.ftxeven.aircore.gui.render.GuiFlags;
import com.ftxeven.aircore.gui.render.GuiPlaceholders;
import com.ftxeven.aircore.model.Home;
import com.ftxeven.aircore.module.homes.HomeTeleporter;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.util.Scheduler;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

// "/home [name]" goes to the sender's homes, "/playerhome <player> [name]" to someone else's
public final class HomeCommand extends BaseCommand {

    private static final String TELEPORT_PERMISSION = Permissions.Command.teleport("playerhome");

    private final boolean ofOthers;

    private HomeCommand(Context ctx,
                        String key,
                        boolean ofOthers) {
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

    private void visitOwn(Invocation invocation,
                          @Nullable String name) {
        Player player = invocation.player();
        UUID owner = player.getUniqueId();

        if (name == null) {
            if (!screens().open(player, Screen.of(GuiIds.HOMES))) {
                HomeTeleporter.browse(messenger(), configs(), services(), modules()::homes, modules()::teleport,
                        player, () -> completeCooldown(invocation));
            }
            return;
        }

        modules().homes().find(owner, name).ifPresentOrElse(
                home -> travel(invocation, owner, home, new LinkedHashMap<>()),
                () -> feedback().send(player, "homes.errors.not-found", Map.of("name", escapeUserInput(name)))
        );
    }

    private void visitOther(Invocation invocation,
                            UUID owner,
                            @Nullable String name) {
        Player player = invocation.player();

        Scheduler.continueOn(player, modules().homes().warm(owner), (ignored, error) -> {
            if (name == null) {
                String guiId = screens().idIfEnabled(GuiIds.PLAYER_HOMES);

                if (guiId != null) {
                    completeCooldown(invocation);
                }

                guis().openForTarget(player, key(), guiId, owner, Map.of());
                return;
            }

            Map<String, String> placeholders = feedback().targetPlaceholders(owner);

            modules().homes().find(owner, name).ifPresentOrElse(
                    home -> travel(invocation, owner, home, placeholders),
                    () -> {
                        placeholders.put("name", escapeUserInput(name));
                        feedback().send(player, "homes.errors.not-found-for", placeholders);
                    }
            );
        });
    }

    // asks in the confirm GUI when it is on, then teleports
    private void travel(Invocation invocation,
                        UUID owner,
                        Home home,
                        Map<String, String> placeholders) {
        Player player = invocation.player();
        boolean own = owner.equals(player.getUniqueId());
        String variant = own ? "self" : "other";

        placeholders.putAll(GuiPlaceholders.homeWithIcon(configs(), home));
        placeholders.putIfAbsent("name", home.name());

        screens().confirm(player,
                new Screen(
                        own ? GuiIds.CONFIRM_HOME : GuiIds.CONFIRM_PLAYER_HOME,
                        own ? Map.of("id", home.name())
                                : Map.of("id", home.name(), GuiSession.ATTR_TARGET, owner),
                        placeholders,
                        GuiFlags.forHome(player, configs().filter(), owner, home,
                                modules().homes().homeResolver(owner))
                ),
                () -> HomeTeleporter.to(messenger(), configs(), services(), modules()::homes, modules()::teleport,
                        player, home.position(), "homes.teleported." + variant, "homes.cancelled." + variant,
                        placeholders, () -> completeCooldown(invocation)));
    }
}