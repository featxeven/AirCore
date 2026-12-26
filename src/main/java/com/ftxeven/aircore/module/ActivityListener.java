package com.ftxeven.aircore.module;

import com.ftxeven.aircore.module.ActivityRules.Trigger;
import com.ftxeven.aircore.core.util.Scheduler;
import io.papermc.paper.event.player.AsyncChatEvent;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;

// the one place Bukkit events become player activity, always handed on in the player's thread
final class ActivityListener implements Listener {

    private final ModuleManager modules;

    ActivityListener(ModuleManager modules) {
        this.modules = modules;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        modules.forEnabled(module -> module.moved(event));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.PHYSICAL) {
            report(event.getPlayer(), Trigger.INTERACT);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        report(event.getPlayer(), Trigger.INTERACT);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onInventoryClick(InventoryClickEvent event) {
        if (event.getWhoClicked() instanceof Player player) {
            report(player, Trigger.INVENTORY);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player) {
            report(player, Trigger.DAMAGE);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        String typed = event.getMessage().substring(1).split(" ", 2)[0];
        String label = typed.substring(typed.indexOf(':') + 1);

        modules.forEnabled(module -> module.command(event.getPlayer(), label));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChat(AsyncChatEvent event) {
        Scheduler.runEntity(event.getPlayer(), () -> report(event.getPlayer(), Trigger.CHAT));
    }

    private void report(Player player,
                        Trigger trigger) {
        modules.forEnabled(module -> module.activity(player, trigger));
    }
}