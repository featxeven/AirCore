package com.ftxeven.aircore.gui.screen;

import com.ftxeven.aircore.core.gui.GuiSession;
import com.ftxeven.aircore.gui.PluginGuiManager;
import com.ftxeven.aircore.gui.render.GuiFlags;
import org.bukkit.entity.Player;

import java.util.function.Function;

// Every GUI with no screen of its own: '=has:' and the flags that name a kit or warp
public final class MenuScreen extends GuiScreen {

    public MenuScreen(PluginGuiManager guis) {
        super(guis);
    }

    @Override
    public void prepare(Player viewer, GuiSession session) {
        super.prepare(viewer, session);

        Function<String, String> kits = GuiFlags.forKit(viewer, modules.kits(), null);
        Function<String, String> warps = GuiFlags.forWarp(viewer, modules.teleport(), null);

        session.flagResolver(key -> {
            String result = kits.apply(key);
            return result != null ? result : warps.apply(key);
        });
    }
}