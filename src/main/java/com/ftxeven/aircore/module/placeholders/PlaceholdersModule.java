package com.ftxeven.aircore.module.placeholders;

import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;

public final class PlaceholdersModule {

    private final PlaceholderEngine engine;

    public PlaceholdersModule(JavaPlugin plugin,
                              PlaceholdersConfig config) {
        this.engine = new PlaceholderEngine(plugin, config);
    }

    public String resolve(CommandSender viewer,
                          String rawParams) {
        return engine.resolve(viewer, rawParams);
    }

    public void invalidateCache() {
        engine.invalidateCache();
    }
}