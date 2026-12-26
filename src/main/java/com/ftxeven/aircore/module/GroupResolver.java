package com.ftxeven.aircore.module;

import com.ftxeven.aircore.core.util.Scheduler;
import net.milkbowl.vault.permission.Permission;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.jetbrains.annotations.Nullable;

import java.util.Map;

// a player's primary permission group, for what configs vary by group
@FunctionalInterface
public interface GroupResolver {

    String DEFAULT_KEY = "_DEFAULT_";

    @Nullable String primaryGroup(Player player);

    // the entry of the player's group, else the _DEFAULT_ one, else null
    default <T> @Nullable T pick(Map<String, T> byGroup,
                                 Player player) {
        String group = primaryGroup(player);
        T value = group != null ? byGroup.get(group) : null;

        return value != null ? value : byGroup.get(DEFAULT_KEY);
    }

    static GroupResolver create(Plugin plugin) {
        if (!Bukkit.getPluginManager().isPluginEnabled("Vault")) {
            return player -> null;
        }

        VaultGroups vault = new VaultGroups();

        Scheduler.runGlobalLater(() -> {
            if (!vault.hook()) {
                plugin.getLogger().warning("Vault is present but no permission plugin ever registered with it, "
                        + "group-based features will use " + DEFAULT_KEY + " for everyone");
            }
        }, 100L);

        return vault;
    }

    final class VaultGroups implements GroupResolver {

        private volatile Permission permission;

        @Override
        public @Nullable String primaryGroup(Player player) {
            if (!hook()) {
                return null;
            }

            String group = permission.getPrimaryGroup(player);

            return group == null || group.isBlank() ? null : group;
        }

        private boolean hook() {
            if (permission == null) {
                RegisteredServiceProvider<Permission> provider =
                        Bukkit.getServicesManager().getRegistration(Permission.class);
                permission = provider != null ? provider.getProvider() : null;
            }

            return permission != null;
        }
    }
}