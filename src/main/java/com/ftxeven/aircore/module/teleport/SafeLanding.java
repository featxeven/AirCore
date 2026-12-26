package com.ftxeven.aircore.module.teleport;

import com.ftxeven.aircore.model.TeleportType;
import com.ftxeven.aircore.core.util.Scheduler;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;

// where a teleport really ends up: centred on its block, then moved to the nearest spot that won't hurt
final class SafeLanding {

    private SafeLanding() {
    }

    // empty when nothing within reach is safe
    static CompletableFuture<Optional<Location>> find(Location destination,
                                                      TeleportConfig.General general,
                                                      TeleportType type) {
        Location wanted = destination.clone();

        if (general.teleportToCenter()) {
            wanted.setX(wanted.getBlockX() + 0.5);
            wanted.setZ(wanted.getBlockZ() + 0.5);
        }

        if (!general.safeLanding() || general.exempts(type)) {
            return CompletableFuture.completedFuture(Optional.of(wanted));
        }

        CompletableFuture<Optional<Location>> found = new CompletableFuture<>();

        wanted.getWorld().getChunkAtAsync(wanted)
                .thenRun(() -> Scheduler.runRegion(wanted,
                        () -> found.complete(nearest(wanted, general.safeLandingRadius()))))
                .exceptionally(error -> {
                    found.complete(Optional.empty());
                    return null;
                });

        return found;
    }

    private static Optional<Location> nearest(Location wanted,
                                              int radius) {
        if (isSafe(wanted)) {
            return Optional.of(wanted);
        }

        Location best = null;
        int bestDistance = radius * radius + 1;
        int minY = wanted.getWorld().getMinHeight();
        int maxY = wanted.getWorld().getMaxHeight() - 1;

        for (int x = -radius; x <= radius; x++) {
            for (int y = -radius; y <= radius; y++) {
                for (int z = -radius; z <= radius; z++) {
                    int distance = x * x + y * y + z * z;
                    int height = wanted.getBlockY() + y;

                    // outside the sphere, no closer than what was found, or outside the world
                    if (distance >= bestDistance || height < minY || height > maxY) {
                        continue;
                    }

                    Location spot = wanted.clone().add(x, y, z);

                    if (isSafe(spot)) {
                        best = spot;
                        bestDistance = distance;
                    }
                }
            }
        }

        return Optional.ofNullable(best);
    }

    private static boolean isSafe(Location location) {
        Block feet = location.getBlock();
        Material ground = feet.getRelative(0, -1, 0).getType();

        return isPassable(feet.getType())
                && isPassable(feet.getRelative(0, 1, 0).getType())
                && !isHarmful(ground)
                && (ground.isSolid() || ground == Material.WATER);
    }

    private static boolean isPassable(Material type) {
        return !type.isSolid() && !isHarmful(type);
    }

    private static boolean isHarmful(Material type) {
        return switch (type) {
            case LAVA, FIRE, SOUL_FIRE, MAGMA_BLOCK, CACTUS, POWDER_SNOW, WITHER_ROSE -> true;
            default -> false;
        };
    }
}