package com.ftxeven.aircore.command.player.homes;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.command.Screens.Screen;
import com.ftxeven.aircore.gui.GuiIds;
import com.ftxeven.aircore.gui.render.GuiFlags;
import com.ftxeven.aircore.gui.render.GuiPlaceholders;
import com.ftxeven.aircore.model.Home;
import com.ftxeven.aircore.module.NameValidator;
import com.ftxeven.aircore.module.homes.HomesModule;
import com.ftxeven.aircore.permission.PermissionTiers;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

// "/sethome <name>" and "/deletehome <name>"
public final class HomeEditCommand extends BaseCommand {

    private final boolean deletes;

    private HomeEditCommand(Context ctx,
                            String key,
                            boolean deletes) {
        super(ctx, key);
        this.deletes = deletes;
    }

    public static HomeEditCommand set(Context ctx) {
        return new HomeEditCommand(ctx, "sethome", false);
    }

    public static HomeEditCommand delete(Context ctx) {
        return new HomeEditCommand(ctx, "deletehome", true);
    }

    @Override
    public boolean playerOnly() {
        return true;
    }

    @Override
    public Arity arity(CommandSender sender) {
        return deletes || configs().homes().naming().enabled() ? Arity.exactly(1) : Arity.NONE;
    }

    @Override
    public void execute(Invocation invocation) {
        if (deletes) {
            remove(invocation);
        } else {
            save(invocation);
        }
    }

    private void save(Invocation invocation) {
        Player player = invocation.player();
        HomesModule homes = modules().homes();
        String name = configs().homes().naming().enabled() ? invocation.args()[0] : null;

        switch (homes.set(player, name)) {
            case HomesModule.SetVerdict.Created(String created) -> saved(invocation, "homes.created", created);
            case HomesModule.SetVerdict.Overwritten(String replaced) ->
                    saved(invocation, "homes.overwritten", replaced);
            case HomesModule.SetVerdict.AlreadyExists(String existing) -> feedback().send(player,
                    "homes.errors.already-exists", Map.of("name", escapeUserInput(existing)));
            case HomesModule.SetVerdict.LimitReached(int count, int limit) -> feedback().send(player,
                    "homes.errors.limit-reached",
                    Map.of("count", String.valueOf(count), "limit", String.valueOf(limit)));
            case HomesModule.SetVerdict.BlockedWorld() -> feedback().send(player,
                    "homes.errors.blocked-world", Map.of("world", player.getWorld().getName()));
            case HomesModule.SetVerdict.InvalidName(NameValidator.Reason reason) -> {
                String typed = Objects.requireNonNullElse(name, "");
                feedback().send(player, homes.naming().langKeyFor(reason), rejection(reason, typed,
                        configs().homes().naming().maxLength(), "name", escapeUserInput(typed)));
            }
        }
    }

    private void saved(Invocation invocation,
                       String langKey,
                       String name) {
        Player player = invocation.player();
        HomesModule homes = modules().homes();

        completeCooldown(invocation);
        feedback().send(player, langKey, Map.of(
                "name", escapeUserInput(name),
                "count", String.valueOf(homes.count(player.getUniqueId())),
                "limit", PermissionTiers.display(homes.limitFor(player), configs().lang())
        ));
    }

    private void remove(Invocation invocation) {
        Player player = invocation.player();
        UUID owner = player.getUniqueId();
        HomesModule homes = modules().homes();
        String name = invocation.args()[0];
        Optional<Home> found = homes.find(owner, name);

        if (found.isEmpty()) {
            feedback().send(player, "homes.errors.not-found", Map.of("name", escapeUserInput(name)));
            return;
        }

        Home home = found.get();

        screens().confirm(player,
                new Screen(
                        GuiIds.CONFIRM_DELETE_HOME,
                        Map.of("id", home.name()),
                        GuiPlaceholders.homeWithIcon(configs(), home),
                        GuiFlags.forHome(player, configs().filter(), owner, home, homes.homeResolver(owner))
                ),
                () -> {
                    homes.delete(owner, home.name());
                    completeCooldown(invocation);
                    feedback().send(player, "homes.deleted.self", Map.of("name", home.name()));
                });
    }
}