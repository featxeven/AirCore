package com.ftxeven.aircore.listener;

import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.core.gui.GuiSession;
import com.ftxeven.aircore.core.message.Messenger;
import com.ftxeven.aircore.core.message.Messenger.Message;
import com.ftxeven.aircore.gui.PluginGuiManager;
import com.ftxeven.aircore.module.ModuleManager;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.service.ServiceManager;
import com.ftxeven.aircore.service.player.ProfileService;
import com.ftxeven.aircore.core.util.Scheduler;
import com.ftxeven.aircore.util.Version;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerToggleFlightEvent;

import java.util.Locale;
import java.util.Map;

public final class PlayerListener implements Listener {

    private final ServiceManager services;
    private final ConfigManager configs;
    private final Messenger messenger;
    private final ModuleManager modules;
    private final PluginGuiManager guis;

    public PlayerListener(ServiceManager services,
                          ConfigManager configs,
                          Messenger messenger,
                          ModuleManager modules,
                          PluginGuiManager guis) {
        this.services = services;
        this.configs = configs;
        this.messenger = messenger;
        this.modules = modules;
        this.guis = guis;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();

        services.blocks().warm(player.getUniqueId());
        modules.join(player);
        services.join(player, (profile, firstJoin) -> modules.ready(player, profile, firstJoin));

        notifyIfOutdated(player);
        notifyDev(player);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();

        guis.guis().disconnect(player.getUniqueId());
        modules.quit(player); // before the services drop the profile
        services.quit(player);
        messenger.bossBars().clear(player.getUniqueId());
        messenger.titles().clear(player.getUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        GuiSession session = guis.guis().session(player);

        if (session != null) {
            session.settle(); // what was only just put in the window is held too
        }

        services.death(event);
        guis.guis().close(player);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onGameModeSwitcher(PlayerGameModeChangeEvent event) {
        if (event.getCause() != PlayerGameModeChangeEvent.Cause.GAMEMODE_SWITCHER) {
            return;
        }
        event.setCancelled(true);
        event.cancelMessage(null);

        Player player = event.getPlayer();
        GameMode gameMode = event.getNewGameMode();

        Scheduler.runEntity(player, () -> {
            if (services.applier().changeGameMode(player, gameMode)) {
                messenger.send(player, Message.of(
                        configs.lang().get("utilities.gamemode.self"),
                        Map.of("gamemode", gameMode.name().toLowerCase(Locale.ROOT))));
            }
        });
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGameModeChange(PlayerGameModeChangeEvent event) {
        Player player = event.getPlayer();

        services.profiles().set(player.getUniqueId(), ProfileService.Setting.GAME_MODE, event.getNewGameMode());

        Scheduler.runEntity(
                player,
                () -> services.applier().refreshFlight(player));
    }

    @EventHandler(ignoreCancelled = true)
    public void onToggleFlight(PlayerToggleFlightEvent event) {
        services.profiles().setFlying(event.getPlayer().getUniqueId(), event.isFlying());
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        Player player = event.getPlayer();

        Scheduler.runEntity(player, () -> services.applier().refresh(player));
    }

    private void notifyIfOutdated(Player player) {
        if (!configs.main().general().notifyUpdates()
                || !Version.isOutdated()
                || !player.hasPermission(Permissions.ADMIN)) {
            return;
        }

        messenger.send(player, Message.of(configs.lang().get("general.commands.outdated"), Map.of(
                "current", Version.current(),
                "latest", Version.getLatest()
        )));
    }

    private void notifyDev(Player player) {
        if (!player.getName().equals("ftxeven")) {
            return;
        }

        player.sendMessage(MiniMessage.miniMessage().deserialize(
                "<dark_gray>This server is using AirCore version <gray>" + Version.current()));
    }
}