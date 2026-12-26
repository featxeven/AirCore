package com.ftxeven.aircore.permission;

import com.ftxeven.aircore.core.util.Scheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.milkbowl.vault.permission.Permission;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

public final class OfflinePermissions {

    private OfflinePermissions() {
    }

    public static void has(UUID uuid,
                           String node,
                           Consumer<Boolean> callback) {
        Player online = Bukkit.getPlayer(uuid);

        if (online != null) {
            AtomicBoolean ran = new AtomicBoolean();

            // falls back to the async lookup if the player left before the task ran
            ScheduledTask task = Scheduler.runEntity(online,
                    () -> {
                        ran.set(true);
                        callback.accept(online.hasPermission(node));
                    },
                    () -> resolveAsync(uuid, node, callback));

            if (task != null || ran.get()) {
                return;
            }
        }

        resolveAsync(uuid, node, callback);
    }

    public static boolean hasOffline(UUID uuid,
                                     String node) {
        OfflinePlayer offline = Bukkit.getOfflinePlayer(uuid);

        if (offline.isOp()) {
            return true;
        }

        Permission provider = provider();

        return provider != null && provider.playerHas(null, offline, node);
    }

    private static void resolveAsync(UUID uuid,
                                     String node,
                                     Consumer<Boolean> callback) {
        Scheduler.runAsync(() -> callback.accept(hasOffline(uuid, node)));
    }

    private static @Nullable Permission provider() {
        if (!Bukkit.getPluginManager().isPluginEnabled("Vault")) {
            return null;
        }

        RegisteredServiceProvider<Permission> registration = Bukkit.getServicesManager().getRegistration(Permission.class);

        return registration != null
                ? registration.getProvider()
                : null;
    }
}