package com.ftxeven.aircore.command.player;

import com.ftxeven.aircore.config.MainConfig;
import com.ftxeven.aircore.core.command.argument.Targets;
import com.ftxeven.aircore.model.PlayerProfile;
import com.ftxeven.aircore.service.PlayerService;
import com.ftxeven.aircore.util.MiniText;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.regex.Pattern;

// finds players by real name or, when config allows it, by nickname
public final class PlayerLookup implements Targets.Lookup {

    private static final Pattern LEGACY_CODE = Pattern.compile("[&§][0-9a-fk-orA-FK-OR]");
    private static final Pattern NON_WORD = Pattern.compile("[^a-zA-Z0-9_]");

    private final PlayerService players;
    private final Supplier<MainConfig> mainConfig;

    public PlayerLookup(PlayerService players,
                        Supplier<MainConfig> mainConfig) {
        this.players = players;
        this.mainConfig = mainConfig;
    }

    // Lookup

    @Override
    public Optional<Targets.Known> find(String typed) {
        return online(typed)
                .map(player -> new Targets.Known(player.getUniqueId(), player.getName()))
                .or(() -> stored(typed));
    }

    @Override
    public Optional<Player> online(String typed) {
        Optional<Player> byNickname = nicknameLookupAllowed()
                ? findOnline(player -> hasNickname(player.getUniqueId(), typed))
                : Optional.empty();

        return byNickname.or(() -> findOnline(player -> player.getName().equalsIgnoreCase(typed)));
    }

    @Override
    public boolean isSelf(Player player,
                          String typed) {
        return typed.equalsIgnoreCase(player.getName())
                || nicknameLookupAllowed() && hasNickname(player.getUniqueId(), typed);
    }

    @Override
    public Iterable<UUID> all() {
        return players.allUuids();
    }

    // Internals

    private Optional<Targets.Known> stored(String typed) {
        Optional<PlayerProfile> byNickname = nicknameLookupAllowed()
                ? players.findByNickname(typed)
                : Optional.empty();

        return byNickname.or(() -> players.findByRealName(typed))
                .map(profile -> known(profile.uuid(), typed));
    }

    private static Targets.Known known(UUID uuid,
                                       String typed) {
        String name = Bukkit.getOfflinePlayer(uuid).getName();
        return new Targets.Known(uuid, Objects.requireNonNullElse(name, typed));
    }

    private static Optional<Player> findOnline(Predicate<Player> filter) {
        return Bukkit.getOnlinePlayers().stream()
                .filter(filter)
                .map(Player.class::cast)
                .findFirst();
    }

    private boolean hasNickname(UUID uuid,
                                String typed) {
        return players.peek(uuid)
                .map(PlayerProfile::nickname)
                .filter(nickname -> !nickname.isEmpty())
                .filter(nickname -> normalize(nickname).equals(normalize(typed)))
                .isPresent();
    }

    private boolean nicknameLookupAllowed() {
        return mainConfig.get().general().allowNicknameLookup();
    }

    private String normalize(String value) {
        String stripped = LEGACY_CODE.matcher(MiniText.mini().stripTags(value)).replaceAll("");
        return NON_WORD.matcher(stripped).replaceAll("").toLowerCase(Locale.ROOT);
    }
}