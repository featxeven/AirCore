package com.ftxeven.aircore.gui.screen;

import com.ftxeven.aircore.core.gui.GuiSession;
import com.ftxeven.aircore.gui.PluginGuiManager;
import com.ftxeven.aircore.gui.SessionKeys;
import com.ftxeven.aircore.gui.render.GuiFlags;
import com.ftxeven.aircore.model.NamedLocation;
import com.ftxeven.aircore.module.economy.EconomyModule;
import com.ftxeven.aircore.module.teleport.TeleportMessages;
import com.ftxeven.aircore.module.teleport.TeleportModule;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.UUID;

// Screens that ask before something is done: what is asked about, and the flags its buttons check
public final class ConfirmScreen extends GuiScreen {

    public enum Type {
        TARGET, // tpa, tpahere and clearing an inventory, for one player or everyone
        PAY,
        WARP,
        BACK
    }

    private final Type type;

    public ConfirmScreen(PluginGuiManager guis, Type type) {
        super(guis);
        this.type = type;
    }

    @Override
    public void prepare(Player viewer, GuiSession session) {
        super.prepare(viewer, session);

        switch (type) {
            case TARGET -> session.flagResolver(GuiFlags.builder(viewer)
                    .self(owner(viewer, session))
                    .online(session.target())
                    .build());
            case PAY -> preparePay(viewer, session);
            case WARP -> prepareWarp(viewer, session);
            case BACK -> prepareBack(viewer, session);
        }
    }

    private void preparePay(Player viewer, GuiSession session) {
        UUID target = session.target();
        Double amount = session.attribute(SessionKeys.PAY_AMOUNT, Double.class);

        if (target == null || amount == null) {
            return;
        }

        EconomyModule economy = modules.economy();
        Map<String, String> placeholders = session.placeholders();

        economy.formatter().formatInto(placeholders, "amount", amount);
        economy.formatter().formatOptionalInto(
                placeholders, "tax", economy.pay().tax(viewer, amount), "placeholders.empty.tax");

        session.flagResolver(GuiFlags.forPay(viewer, economy, target, amount));
    }

    private void prepareWarp(Player viewer, GuiSession session) {
        TeleportModule teleport = modules.teleport();
        String id = session.attribute(SessionKeys.ID, String.class);
        NamedLocation warp = id != null ? teleport.findWarp(id).orElse(null) : null;

        if (warp != null) {
            session.placeholders().putAll(TeleportMessages.warpPlaceholders(warp));
        }

        session.flagResolver(GuiFlags.forWarp(viewer, teleport, warp));
    }

    private void prepareBack(Player viewer, GuiSession session) {
        TeleportModule teleport = modules.teleport();

        teleport.back().peek(viewer.getUniqueId()).ifPresent(position ->
                session.placeholders().putAll(TeleportMessages.backPlaceholders(position)));

        session.flagResolver(GuiFlags.forBack(viewer, teleport));
    }
}