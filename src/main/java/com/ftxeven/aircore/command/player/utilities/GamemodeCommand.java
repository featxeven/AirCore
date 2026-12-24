package com.ftxeven.aircore.command.player.utilities;

import com.ftxeven.aircore.service.player.ProfileService;
import org.bukkit.GameMode;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public final class GamemodeCommand extends SettingCommand {

    private static final String LANG = "utilities.gamemode";

    public GamemodeCommand(Context ctx) {
        super(ctx, "gamemode");
    }

    @Override
    public Arity arity(CommandSender sender) {
        return arityWithTarget(sender, 1);
    }

    @Override
    protected Optional<Change> read(Invocation invocation) {
        String action = action(invocation.args());

        if (action.isEmpty()) {
            sendUsage(invocation);
            return Optional.empty();
        }

        GameMode mode = GameMode.valueOf(action.toUpperCase(Locale.ROOT));
        Map<String, String> placeholders = Map.of("gamemode", feedback().text(LANG + ".values." + action));

        return Optional.of(new Change(
                invocation.arg(1),
                LANG,
                null,
                LANG + ".errors.same",
                placeholders,
                (uuid, online, stored) -> new Edit(
                        (online != null ? online.getGameMode() : stored == null ? null : stored.gameMode()) != mode,
                        () -> setMode(uuid, online, mode),
                        placeholders),
                uuid -> save(uuid, mode)
        ));
    }

    private boolean setMode(UUID uuid,
                            @Nullable Player online,
                            GameMode mode) {
        if (online != null && !services().applier().changeGameMode(online, mode)) {
            return false; // another plugin cancelled it
        }

        save(uuid, mode);
        return true;
    }

    private void save(UUID uuid,
                      GameMode mode) {
        services().profiles().set(uuid, ProfileService.Setting.GAME_MODE, mode);
    }
}