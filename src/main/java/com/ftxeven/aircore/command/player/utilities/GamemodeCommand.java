package com.ftxeven.aircore.command.player.utilities;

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
        Map<String, String> placeholders = services().players().gameModePlaceholders(mode);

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
                uuid -> services().players().updateGameMode(uuid, mode)
        ));
    }

    private boolean setMode(UUID uuid,
                            @Nullable Player online,
                            GameMode mode) {
        if (online != null) {
            return services().players().changeGameMode(online, mode);
        }

        services().players().updateGameMode(uuid, mode);
        return true;
    }
}