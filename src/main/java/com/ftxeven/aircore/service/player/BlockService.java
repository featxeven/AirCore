package com.ftxeven.aircore.service.player;

import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.config.MainConfig;
import com.ftxeven.aircore.database.cache.CacheManager;
import com.ftxeven.aircore.model.PlayerProfile;
import com.ftxeven.aircore.permission.OfflinePermissions;
import com.ftxeven.aircore.permission.PermissionTiers;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.core.util.Scheduler;
import org.bukkit.entity.Player;
import org.bukkit.permissions.Permissible;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

// who has blocked whom, and what that stops
public final class BlockService {

    private final CacheManager cache;
    private final ConfigManager configs;
    private final ProfileService profiles;

    public BlockService(CacheManager cache,
                        ConfigManager configs,
                        ProfileService profiles) {
        this.cache = cache;
        this.configs = configs;
        this.profiles = profiles;
    }

    // Residency

    public CompletableFuture<Void> warm(UUID uuid) {
        return cache.blocks().warm(uuid);
    }

    public void release(UUID uuid) {
        cache.blocks().release(uuid);
    }

    // Reads

    public boolean isBlocked(UUID owner,
                             UUID target) {
        return cache.blocks().isBlocked(owner, target);
    }

    public Set<UUID> blockedBy(UUID owner) {
        return cache.blocks().blockedBy(owner);
    }

    public int count(UUID owner) {
        return cache.blocks().countBlocked(owner);
    }

    public List<String> blockedNames(UUID owner,
                                     long limit) {
        Set<UUID> blocked = blockedBy(owner);
        Map<UUID, PlayerProfile> found = profiles.findAll(blocked);

        return blocked.stream()
                .map(found::get)
                .filter(Objects::nonNull)
                .map(PlayerProfile::name)
                .limit(limit)
                .toList();
    }

    // whether the owner's block stops 'actor' from doing 'action' to them
    public boolean prevents(MainConfig.BlockAction action,
                            UUID owner,
                            Actor actor) {
        return !owner.equals(actor.uuid())
                && !actor.bypasses()
                && configs.main().utilityDefaults().blocking().actions().applies(action)
                && isBlocked(owner, actor.uuid());
    }

    // Limits

    public int defaultLimit() {
        return configs.main().utilityDefaults().blocking().maxBlocked();
    }

    public int limitOf(Permissible permissible) {
        return (int) PermissionTiers.resolveTier(permissible, Permissions.Bypass.BLOCK_LIMIT, defaultLimit());
    }

    public boolean atLimit(UUID owner,
                           Permissible permissible) {
        return reached(owner, limitOf(permissible));
    }

    // Changes

    public void block(UUID owner,
                      UUID target,
                      Player initiator,
                      Consumer<Result> callback) {
        if (owner.equals(target)) {
            callback.accept(Result.SELF);
            return;
        }

        // the initiator's permissions, on the initiator's thread
        int limit = limitOf(initiator);

        OfflinePermissions.has(
                target,
                Permissions.Bypass.BLOCK,
                exempt -> Scheduler.runEntity(initiator, () -> callback.accept(exempt
                        ? Result.EXEMPT
                        : add(owner, target, limit))));
    }

    public Result unblock(UUID owner,
                          UUID target) {
        return cache.blocks().unblock(owner, target)
                ? Result.UNBLOCKED
                : Result.NOT_BLOCKED;
    }

    public int unblockAll(UUID owner) {
        return cache.blocks().unblockAll(owner);
    }

    // Internals

    private Result add(UUID owner,
                       UUID target,
                       int limit) {
        if (isBlocked(owner, target)) {
            return Result.ALREADY_BLOCKED;
        }

        if (reached(owner, limit)) {
            return Result.LIMIT_REACHED;
        }

        return cache.blocks().block(owner, target)
                ? Result.BLOCKED
                : Result.ALREADY_BLOCKED;
    }

    private boolean reached(UUID owner,
                            int limit) {
        return limit >= 0 && count(owner) >= limit;
    }

    // Types

    // who is reaching out, captured up front so the check can run on any thread
    public record Actor(UUID uuid,
                        boolean bypasses) {

        // reads permissions, so on the player's own thread
        public static Actor of(Player player) {
            return new Actor(player.getUniqueId(), player.hasPermission(Permissions.Bypass.BLOCK));
        }
    }

    public enum Result {
        BLOCKED("utilities.block.blocked"),
        ALREADY_BLOCKED("utilities.block.already-blocked"),
        LIMIT_REACHED("utilities.block.errors.limit-reached"),
        EXEMPT("utilities.block.errors.cannot"),
        UNBLOCKED("utilities.block.unblocked"),
        NOT_BLOCKED("utilities.block.not-blocked"),
        SELF("utilities.block.errors.self");

        private final String langKey;

        Result(String langKey) {
            this.langKey = langKey;
        }

        public String langKey() {
            return langKey;
        }
    }
}