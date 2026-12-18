package com.ftxeven.aircore.module.commands;

import com.ftxeven.aircore.util.Scheduler;
import org.bukkit.Bukkit;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.plugin.PluginManager;

import java.util.HashSet;
import java.util.Set;

final class CommandPermissions {

    private static final String DESCRIPTION = "Defined by a custom command in modules/commands";

    // only touched on the global thread
    private final Set<String> registered = new HashSet<>();

    // makes the nodes this class registered equal the given set: new ones are added (default op), gone ones removed
    void sync(Set<String> nodes) {
        if (Bukkit.isGlobalTickThread()) {
            apply(nodes);
        } else {
            Scheduler.runGlobal(() -> apply(nodes));
        }
    }

    private void apply(Set<String> nodes) {
        PluginManager manager = Bukkit.getPluginManager();

        registered.removeIf(node -> {
            if (nodes.contains(node)) {
                return false;
            }

            manager.removePermission(node);

            return true;
        });

        for (String node : nodes) {
            // a node already defined elsewhere (plugin.yml, another plugin) keeps its own definition
            if (registered.contains(node) || manager.getPermission(node) != null) {
                continue;
            }

            manager.addPermission(new Permission(node, DESCRIPTION, PermissionDefault.OP));
            registered.add(node);
        }
    }
}