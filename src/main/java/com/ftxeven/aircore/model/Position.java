package com.ftxeven.aircore.model;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.jetbrains.annotations.Nullable;

import java.util.Map;

// shared by anything that persists a world location
public record Position(String world,
                       double x,
                       double y,
                       double z,
                       float yaw,
                       float pitch) {

    public static Position of(Location location) {
        return new Position(
                location.getWorld().getName(),
                location.getX(),
                location.getY(),
                location.getZ(),
                location.getYaw(),
                location.getPitch());
    }

    // null while its world isn't loaded
    public @Nullable Location toLocation() {
        World loaded = Bukkit.getWorld(world);

        return loaded != null
                ? new Location(loaded, x, y, z, yaw, pitch)
                : null;
    }

    public double distanceSquared(Position other) {
        double dx = x - other.x;
        double dy = y - other.y;
        double dz = z - other.z;

        return dx * dx + dy * dy + dz * dz;
    }

    // %world%, %x%, %y%, %z%
    public void writeTo(Map<String, String> placeholders) {
        placeholders.put("world", world);
        placeholders.put("x", block(x));
        placeholders.put("y", block(y));
        placeholders.put("z", block(z));
    }

    private static String block(double coordinate) {
        return String.valueOf((long) Math.floor(coordinate));
    }
}