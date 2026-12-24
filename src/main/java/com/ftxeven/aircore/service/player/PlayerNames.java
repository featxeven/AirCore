package com.ftxeven.aircore.service.player;

import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.database.repository.PlayerRepository;
import com.ftxeven.aircore.model.PlayerProfile;
import com.ftxeven.aircore.core.message.MiniText;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;

// how players are named in messages
public final class PlayerNames {

    private final ProfileService profiles;
    private final ConfigManager configs;

    public PlayerNames(ProfileService profiles,
                       ConfigManager configs) {
        this.profiles = profiles;
        this.configs = configs;
    }

    // cache, then database. The raw uuid when there is no profile
    public Name lookup(UUID uuid) {
        return profiles.find(uuid)
                .map(this::of)
                .orElseGet(() -> Name.plain(uuid.toString()));
    }

    // never loads: a player not cached yet goes by their live name. The console has its own
    public Name cached(CommandSender who) {
        if (who instanceof Player player) {
            return profiles.peek(player.getUniqueId())
                    .map(this::of)
                    .orElseGet(() -> Name.plain(player.getName()));
        }

        return Name.plain(configs.lang().get("general.console-name").getFirst());
    }

    public Name of(PlayerProfile profile) {
        return compose(profile.name(), profile.nickname());
    }

    public Name of(PlayerRepository.Identity identity) {
        return compose(identity.name(), identity.nickname());
    }

    // the form nicknames are compared by, null when there is none
    public static @Nullable String normalizeNickname(@Nullable String nickname) {
        if (nickname == null || nickname.isEmpty()) {
            return null;
        }

        try {
            return MiniText.plain(nickname).toLowerCase(Locale.ROOT);
        } catch (Exception e) {
            return nickname.toLowerCase(Locale.ROOT);
        }
    }

    // Internals

    private Name compose(String name,
                         @Nullable String nickname) {
        return nickname == null || nickname.isEmpty()
                ? Name.plain(name)
                : new Name(configs.chat().nicknames().prefix() + nickname, name);
    }

    // Types

    // %key% is what gets shown, %key_realname% what commands take
    public record Name(String display,
                       String real) {

        static Name plain(String name) {
            return new Name(name, name);
        }

        public void writeTo(Map<String, String> placeholders,
                            String key) {
            placeholders.put(key, display);
            placeholders.put(key + "_realname", real);
        }
    }
}