package com.ftxeven.aircore.core.hook.impl;

import com.ftxeven.aircore.core.gui.GuiManager;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.event.UserDisconnectEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerOpenWindow;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

public final class PacketEventsHook extends PacketListenerAbstract implements GuiManager.TitleUpdater {

    private record Window(
            int id,
            int type
    ) {}

    private final Logger logger;
    private final Map<UUID, Window> windows = new ConcurrentHashMap<>();
    private volatile boolean failed;

    public PacketEventsHook(Logger logger) {
        super(PacketListenerPriority.MONITOR); // observe the packet as it's actually sent
        this.logger = logger;
        PacketEvents.getAPI().getEventManager().registerListener(this);
    }

    @Override
    public boolean supported() {
        return !failed;
    }

    @Override
    public boolean update(Player viewer,
                          Component title) {
        Window window = windows.get(viewer.getUniqueId());

        if (window == null) {
            return false;
        }

        try {
            PacketEvents.getAPI().getPlayerManager().sendPacket(
                    viewer,
                    new WrapperPlayServerOpenWindow(
                            window.id(),
                            window.type(),
                            title
                    )
            );

            viewer.updateInventory(); // the client clears the window on a new screen, resend contents and cursor
            return true;
        } catch (RuntimeException | LinkageError e) {
            failed = true;
            logger.warning("PacketEvents could not update a GUI title, GUIs will be reopened instead: " + e);
            return false;
        }
    }

    @Override
    public void close() {
        PacketEvents.getAPI().getEventManager().unregisterListener(this);
        windows.clear();
    }

    // Packet events

    @Override
    public void onPacketSend(PacketSendEvent event) {
        if (event.getPacketType() != PacketType.Play.Server.OPEN_WINDOW) {
            return;
        }

        User user = event.getUser();
        UUID uuid = user != null ? user.getUUID() : null;

        if (uuid == null) {
            return;
        }

        WrapperPlayServerOpenWindow packet = new WrapperPlayServerOpenWindow(event);

        windows.put(uuid, new Window(
                packet.getContainerId(),
                packet.getType()
        ));
    }

    @Override
    public void onUserDisconnect(UserDisconnectEvent event) {
        UUID uuid = event.getUser().getUUID();

        if (uuid != null) {
            windows.remove(uuid);
        }
    }
}