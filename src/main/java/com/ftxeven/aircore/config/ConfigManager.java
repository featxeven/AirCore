package com.ftxeven.aircore.config;

import com.ftxeven.aircore.module.afk.AfkConfig;
import com.ftxeven.aircore.module.announcements.AnnouncementsConfig;
import com.ftxeven.aircore.module.chat.ChatConfig;
import com.ftxeven.aircore.module.commands.CustomCommandsConfig;
import com.ftxeven.aircore.module.economy.EconomyConfig;
import com.ftxeven.aircore.module.economy.worth.WorthItemsConfig;
import com.ftxeven.aircore.module.economy.worth.WorthModifiersConfig;
import com.ftxeven.aircore.module.events.EventsConfig;
import com.ftxeven.aircore.module.homes.HomesConfig;
import com.ftxeven.aircore.module.kits.KitsConfig;
import com.ftxeven.aircore.module.placeholders.PlaceholdersConfig;
import com.ftxeven.aircore.module.teleport.TeleportConfig;
import com.ftxeven.aircore.module.variables.VariablesConfig;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

public final class ConfigManager {

    // Folders of modules/ where nothing is looked up by file name: bundled files only fill them while they don't exist
    private static final Set<String> SEEDED_FOLDERS = Set.of("announcements", "commands", "placeholders", "variables");

    private final JavaPlugin plugin;
    private final List<BaseConfig> configs = new ArrayList<>();

    private final MainConfig main;
    private final StorageConfig storage;
    private final CommandsConfig commands;
    private final AnimationsConfig animations;
    private final LangConfig lang;
    private final FilterConfig filter;
    private final LeaderboardsConfig leaderboards;

    private final ChatConfig chat;
    private final EconomyConfig economy;
    private final WorthItemsConfig worthItems;
    private final WorthModifiersConfig worthModifiers;
    private final TeleportConfig teleport;
    private final HomesConfig homes;
    private final KitsConfig kits;
    private final EventsConfig events;
    private final AfkConfig afk;
    private final AnnouncementsConfig announcements;
    private final PlaceholdersConfig placeholders;
    private final VariablesConfig variables;
    private final CustomCommandsConfig customCommands;

    public ConfigManager(JavaPlugin plugin) {
        this.plugin = plugin;

        main = register(new MainConfig(plugin));
        storage = register(new StorageConfig(plugin));
        commands = register(new CommandsConfig(plugin));
        animations = register(new AnimationsConfig(plugin));
        filter = register(new FilterConfig(plugin));
        leaderboards = register(new LeaderboardsConfig(plugin));
        lang = new LangConfig(plugin, animations);

        chat = register(new ChatConfig(plugin));
        economy = register(new EconomyConfig(plugin));
        worthItems = register(new WorthItemsConfig(plugin));
        worthModifiers = register(new WorthModifiersConfig(plugin));
        teleport = register(new TeleportConfig(plugin));
        homes = register(new HomesConfig(plugin));
        kits = register(new KitsConfig(plugin));
        events = register(new EventsConfig(plugin));
        afk = register(new AfkConfig(plugin));

        announcements = new AnnouncementsConfig(plugin);
        placeholders = new PlaceholdersConfig(plugin);
        variables = new VariablesConfig(plugin);
        customCommands = new CustomCommandsConfig(plugin);
    }

    public boolean load() {
        new ResourceExtractor(plugin).extract("modules/", SEEDED_FOLDERS);

        boolean ok = true;

        for (BaseConfig config : configs) {
            ok &= tryLoad(config.fileName(), config::load);
        }

        ok &= tryLoad(AnnouncementsConfig.FOLDER, announcements::load);
        ok &= tryLoad(PlaceholdersConfig.FOLDER, placeholders::load);
        ok &= tryLoad(VariablesConfig.FOLDER, variables::load);
        ok &= tryLoad(CustomCommandsConfig.FOLDER, customCommands::load);

        // lang needs general.lang/items-lang out of config.yml, so it loads last
        if (main.general() == null) {
            plugin.getLogger().severe(
                    "Skipping lang load, " + main.fileName() + " never loaded successfully"
            );
            return false;
        }

        try {
            lang.load(main.general().lang(), main.general().itemsLang());
        } catch (Exception e) {
            plugin.getLogger().severe("Failed to load lang files: " + e.getMessage());
            ok = false;
        }

        return ok;
    }

    public boolean reload() {
        return load();
    }

    public MainConfig main() {
        return main;
    }

    public StorageConfig storage() {
        return storage;
    }

    public CommandsConfig commands() {
        return commands;
    }

    public AnimationsConfig animations() {
        return animations;
    }

    public LangConfig lang() {
        return lang;
    }

    public FilterConfig filter() {
        return filter;
    }

    public LeaderboardsConfig leaderboards() {
        return leaderboards;
    }

    public ChatConfig chat() {
        return chat;
    }

    public EconomyConfig economy() {
        return economy;
    }

    public WorthItemsConfig worthItems() {
        return worthItems;
    }

    public WorthModifiersConfig worthModifiers() {
        return worthModifiers;
    }

    public TeleportConfig teleport() {
        return teleport;
    }

    public HomesConfig homes() {
        return homes;
    }

    public KitsConfig kits() {
        return kits;
    }

    public EventsConfig events() {
        return events;
    }

    public AfkConfig afk() {
        return afk;
    }

    public AnnouncementsConfig announcements() {
        return announcements;
    }

    public PlaceholdersConfig placeholders() {
        return placeholders;
    }

    public VariablesConfig variables() {
        return variables;
    }

    public CustomCommandsConfig customCommands() {
        return customCommands;
    }

    private <T extends BaseConfig> T register(T config) {
        configs.add(config);
        return config;
    }

    private boolean tryLoad(String name, Runnable loader) {
        try {
            loader.run();
            return true;
        } catch (Exception e) {
            plugin.getLogger().severe("Failed to load " + name + ": " + e.getMessage());
            return false;
        }
    }
}