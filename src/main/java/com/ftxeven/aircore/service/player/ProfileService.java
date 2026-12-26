package com.ftxeven.aircore.service.player;

import com.ftxeven.aircore.core.cache.WriteBehind;
import com.ftxeven.aircore.database.DatabaseManager;
import com.ftxeven.aircore.database.cache.CacheManager;
import com.ftxeven.aircore.database.cache.PlayerCache;
import com.ftxeven.aircore.database.repository.PlayerRepository;
import com.ftxeven.aircore.model.PlayerProfile;
import com.ftxeven.aircore.model.Position;
import com.ftxeven.aircore.core.util.Scheduler;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.UnaryOperator;

// player profiles: reading them, and changing one setting at a time
public final class ProfileService {

    private final CacheManager cache;
    private final DatabaseManager database;
    private final WriteBehind writes;

    public ProfileService(CacheManager cache,
                          DatabaseManager database) {
        this.cache = cache;
        this.database = database;
        this.writes = cache.writes();
    }

    // Lookups

    public Optional<PlayerProfile> find(UUID uuid) {
        return cache.players().find(uuid);
    }

    public Optional<PlayerProfile> peek(UUID uuid) {
        return cache.players().peek(uuid);
    }

    public Map<UUID, PlayerProfile> findAll(Collection<UUID> uuids) {
        return cache.players().findAll(uuids);
    }

    public Optional<PlayerProfile> findByName(String name) {
        return database.players().findByName(name)
                .map(PlayerProfile::uuid)
                .flatMap(this::find);
    }

    public Optional<PlayerProfile> findByNickname(String nickname) {
        return database.players().findByNickname(nickname)
                .flatMap(this::find);
    }

    // online players straight away, the database off-thread otherwise
    public CompletableFuture<Optional<UUID>> resolveUuid(String name) {
        Player online = Bukkit.getPlayerExact(name);

        return online != null
                ? CompletableFuture.completedFuture(Optional.of(online.getUniqueId()))
                : CompletableFuture.supplyAsync(
                () -> database.players().findByName(name).map(PlayerProfile::uuid),
                Scheduler::runAsync);
    }

    public Set<UUID> allUuids() {
        return database.players().findAllUuids();
    }

    // Identities: just the name and skin

    public Optional<PlayerRepository.Identity> identity(UUID uuid) {
        return cache.players().identity(uuid);
    }

    public Optional<PlayerRepository.Identity> identityByName(String name) {
        return cache.players().identityByName(name);
    }

    public Map<UUID, PlayerRepository.Identity> identities(Collection<UUID> uuids) {
        return cache.players().identities(uuids);
    }

    // Residency

    public CompletableFuture<Void> ensureCached(UUID uuid) {
        // 'find' admits into the cache as a side effect
        return peek(uuid).isPresent()
                ? CompletableFuture.completedFuture(null)
                : CompletableFuture.runAsync(() -> find(uuid), Scheduler::runAsync);
    }

    public <R> Optional<R> compute(UUID uuid,
                                   Function<PlayerProfile, PlayerCache.Change<R>> change) {
        Optional<R> result = cache.players().compute(uuid, change);

        if (result.isEmpty()) {
            ensureCached(uuid);
        }

        return result;
    }

    // Changes

    // absolute state for one setting: safe to coalesce, so frequent writes collapse
    public <T> void set(UUID uuid,
                        Setting<T> setting,
                        @Nullable T value) {
        cache.players().update(uuid, profile -> setting.cached().apply(profile, value));
        writes.submit(
                new WriteBehind.Field(uuid, setting.id()),
                () -> setting.store().write(database.players(), uuid, value));
    }

    // does nothing until the profile is cached, as 'allowed' would otherwise be a guess
    public void setFlying(UUID uuid,
                          boolean flying) {
        peek(uuid)
                .map(PlayerProfile::flight)
                .filter(current -> current.flying() != flying)
                .ifPresent(current -> set(uuid, Setting.FLIGHT, new PlayerProfile.Flight(current.allowed(), flying)));
    }

    public int deleteAll(Collection<UUID> uuids) {
        int deleted = database.players().deleteAll(uuids);
        uuids.forEach(cache.players()::invalidate);

        return deleted;
    }

    // deltas and anything order-sensitive, shared with the other player services
    void accumulate(UUID uuid,
                    UnaryOperator<PlayerProfile> change,
                    WriteBehind.Write persist) {
        cache.players().update(uuid, change);
        writes.append(persist);
    }

    // Types

    // one stored setting: how it changes the cached profile, and how it reaches the database.
    // A new one is a single constant here
    public record Setting<T>(String id,
                             BiFunction<PlayerProfile, T, PlayerProfile> cached,
                             Store<T> store) {

        // not part of the cached profile
        public static final Setting<Instant> LAST_SEEN = new Setting<>(
                "last-seen", (profile, at) -> profile, PlayerRepository::updateLastSeen);

        public static final Setting<Position> LAST_LOCATION = new Setting<>(
                "last-location", PlayerProfile::withLastLocation, PlayerRepository::updateLastLocation);

        public static final Setting<String> NICKNAME = new Setting<>(
                "nickname", PlayerProfile::withNickname,
                (repository, uuid, nickname) -> repository.updateNickname(
                        uuid, nickname, PlayerNames.normalizeNickname(nickname)));

        public static final Setting<String> CHAT_CHANNEL = new Setting<>(
                "chat-channel", PlayerProfile::withChatChannel, PlayerRepository::updateChatChannel);

        public static final Setting<GameMode> GAME_MODE = new Setting<>(
                "game-mode", PlayerProfile::withGameMode, PlayerRepository::updateGameMode);

        public static final Setting<Boolean> GOD_MODE = new Setting<>(
                "god-mode", PlayerProfile::withGodMode, PlayerRepository::updateGodMode);

        public static final Setting<PlayerProfile.Flight> FLIGHT = new Setting<>(
                "flight", PlayerProfile::withFlight, PlayerRepository::updateFlight);

        public static final Setting<Float> WALK_SPEED = new Setting<>(
                "walk-speed", PlayerProfile::withWalkSpeed, PlayerRepository::updateWalkSpeed);

        public static final Setting<Float> FLY_SPEED = new Setting<>(
                "fly-speed", PlayerProfile::withFlySpeed, PlayerRepository::updateFlySpeed);

        public static final Setting<Integer> PLAYER_TIME = new Setting<>(
                "player-time", PlayerProfile::withPlayerTime, PlayerRepository::updatePlayerTime);

        public static final Setting<PlayerProfile.PersonalWeather> PLAYER_WEATHER = new Setting<>(
                "player-weather", PlayerProfile::withPlayerWeather, PlayerRepository::updatePlayerWeather);

        public static final Setting<PlayerProfile.Toggles> TOGGLES = new Setting<>(
                "toggles", PlayerProfile::withToggles, PlayerRepository::updateToggles);

        @FunctionalInterface
        public interface Store<T> {
            void write(PlayerRepository repository,
                       UUID uuid,
                       @Nullable T value);
        }
    }
}