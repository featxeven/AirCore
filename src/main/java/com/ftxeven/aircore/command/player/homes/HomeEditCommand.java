package com.ftxeven.aircore.command.player.homes;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.command.Screens.Screen;
import com.ftxeven.aircore.gui.GuiIds;
import com.ftxeven.aircore.gui.SessionKeys;
import com.ftxeven.aircore.gui.render.GuiFlags;
import com.ftxeven.aircore.gui.render.GuiPlaceholders;
import com.ftxeven.aircore.model.Home;
import com.ftxeven.aircore.module.homes.HomeMessages;
import com.ftxeven.aircore.module.homes.HomesModule;
import com.ftxeven.aircore.service.Outcome;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.UUID;

public final class HomeEditCommand extends BaseCommand {

    private final boolean deletes;

    private HomeEditCommand(Context ctx, String key, boolean deletes) {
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
            case Outcome.Ok<HomesModule.Saved>(HomesModule.Saved saved) -> {
                completeCooldown(invocation);
                homes.messages().saved(player, saved);
            }
            case Outcome.Denied<HomesModule.Saved> denied -> services().notices().report(player, denied);
        }
    }

    private void remove(Invocation invocation) {
        Player player = invocation.player();
        UUID owner = player.getUniqueId();
        HomesModule homes = modules().homes();
        String name = invocation.args()[0];
        Home home = homes.find(owner, name).orElse(null);

        if (home == null) {
            services().notices().send(player, HomeMessages.notFound(name));
            return;
        }

        screens().confirm(player,
                new Screen(GuiIds.CONFIRM_DELETE_HOME,
                        Map.of(SessionKeys.ID, home.name()),
                        GuiPlaceholders.homeWithIcon(configs(), home),
                        GuiFlags.forHome(player, configs().filter(), owner, home,
                                other -> homes.find(owner, other))),
                () -> {
                    if (homes.delete(owner, home.name())) {
                        completeCooldown(invocation);
                        homes.messages().deleted(player, owner, home.name());
                    }
                });
    }
}