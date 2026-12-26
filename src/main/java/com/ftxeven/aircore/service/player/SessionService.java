package com.ftxeven.aircore.service.player;

import com.destroystokyo.paper.profile.ProfileProperty;
import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.config.MainConfig;
import com.ftxeven.aircore.database.DatabaseManager;
import com.ftxeven.aircore.database.cache.CacheManager;
import com.ftxeven.aircore.database.repository.PlayerRepository;
import com.ftxeven.aircore.model.PlayerProfile;
import com.ftxeven.aircore.model.Position;
import com.ftxeven.aircore.core.util.Scheduler;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;

// players coming and going, and the playtime that comes with it
public final class SessionService {

    private final CacheManager cache;
    private final DatabaseManager database;
    private final ConfigManager configs;
    private final ProfileService profiles;
    private final ProfileApplier states;
    private final Map<UUID, Instant> joinedAt = new ConcurrentHashMap<>();

    public SessionService(CacheManager cache,
                          DatabaseManager database,
                          ConfigManager configs,
                          ProfileService profiles,
                          ProfileApplier states) {
        this.cache = cache;
        this.database = database;
        this.configs = configs;
        this.profiles = profiles;
        this.states = states;
    }

    // Lifecycle

    // 'onResolved' runs on the player's thread once the profile is applied, with true on a first join
    public void join(Player player,
                     BiConsumer<PlayerProfile, Boolean> onResolved) {
        UUID uuid = player.getUniqueId();
        String name = player.getName();
        PlayerProfile.Skin skin = skinOf(player);
        PlayerProfile.Toggles toggles = defaultToggles();
        double balance = configs.economy().balance().defaultBalance();

        Instant now = Instant.now();
        cache.cooldowns().warm(uuid, now);
        joinedAt.put(uuid, now);

        Scheduler.runAsync(() -> {
            cache.writes().flush(); // a quick rejoin must not read past what the last quit queued

            PlayerRepository.JoinResult result = database.players().upsert(uuid, name, skin, toggles, balance);
            cache.players().warm(result.profile());

            // left while loading. Checked after warming, so either this or 'quit' drops the profile
            if (!joinedAt.containsKey(uuid)) {
                cache.players().invalidate(uuid);
                return;
            }

            Scheduler.runEntity(player, () -> {
                states.apply(player, result.profile());
                onResolved.accept(result.profile(), result.firstJoin());
            });
        });
    }

    public void quit(Player player) {
        save(player);
        cache.players().invalidate(player.getUniqueId());
        cache.cooldowns().invalidate(player.getUniqueId());
    }

    public void saveAll() {
        Bukkit.getOnlinePlayers().forEach(this::save);
    }

    // Playtime

    // stored time plus the running session
    public long playtimeSeconds(PlayerProfile profile) {
        Instant startedAt = joinedAt.get(profile.uuid());
        long running = startedAt != null
                ? Math.max(0, Duration.between(startedAt, Instant.now()).getSeconds())
                : 0;

        return profile.playtimeSeconds() + running;
    }

    public List<PlayerRepository.PlaytimeEntry> topPlaytimes(boolean descending,
                                                             int limit,
                                                             long minSeconds) {
        List<PlayerRepository.PlaytimeEntry> ranked = database.players().topPlaytimes(descending, limit, minSeconds);

        cache.players().admitIdentities(ranked.stream()
                .map(PlayerRepository.PlaytimeEntry::holder)
                .toList());

        return ranked;
    }

    // Internals

    private void save(Player player) {
        UUID uuid = player.getUniqueId();
        Instant now = Instant.now();

        profiles.set(uuid, ProfileService.Setting.LAST_SEEN, now);
        profiles.set(uuid, ProfileService.Setting.LAST_LOCATION, Position.of(player.getLocation()));
        addPlaytime(uuid, now);
    }

    private void addPlaytime(UUID uuid,
                             Instant endedAt) {
        Instant startedAt = joinedAt.remove(uuid);

        if (startedAt == null) {
            return;
        }

        long seconds = Duration.between(startedAt, endedAt).getSeconds();

        if (seconds > 0) {
            profiles.accumulate(uuid,
                    profile -> profile.withPlaytimeSeconds(profile.playtimeSeconds() + seconds),
                    () -> database.players().addPlaytime(uuid, seconds));
        }
    }

    private static PlayerProfile.Skin skinOf(Player player) {
        for (ProfileProperty property : player.getPlayerProfile().getProperties()) {
            if ("textures".equals(property.getName())
                    && property.getSignature() != null
                    && !property.getSignature().isEmpty()) {
                return new PlayerProfile.Skin(property.getValue(), property.getSignature());
            }
        }

        return PlayerProfile.Skin.EMPTY;
    }

    private PlayerProfile.Toggles defaultToggles() {
        MainConfig.ToggleDefaults defaults = configs.main().toggleDefaults();

        return new PlayerProfile.Toggles(
                defaults.msgToggle(),
                defaults.socialSpy(),
                defaults.chatToggle(),
                defaults.mentionToggle(),
                defaults.announceToggle(),
                defaults.payToggle(),
                defaults.payConfirmToggle(),
                defaults.tpToggle(),
                defaults.tpAutoAccept(),
                defaults.tpConfirmToggle());
    }
}