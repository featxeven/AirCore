package com.ftxeven.aircore.gui;

import com.ftxeven.aircore.command.Feedback;
import com.ftxeven.aircore.command.player.PlayerLookup;
import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.core.animation.AnimationManager;
import com.ftxeven.aircore.core.command.argument.Targets;
import com.ftxeven.aircore.core.gui.GuiManager;
import com.ftxeven.aircore.core.gui.GuiSession;
import com.ftxeven.aircore.core.gui.OpenOptions;
import com.ftxeven.aircore.core.hook.HookRegistry;
import com.ftxeven.aircore.core.message.Messenger;
import com.ftxeven.aircore.core.message.Messenger.Message;
import com.ftxeven.aircore.gui.action.GuiActions;
import com.ftxeven.aircore.gui.config.LayoutConfig;
import com.ftxeven.aircore.gui.config.Layouts;
import com.ftxeven.aircore.gui.container.RemoteContainer;
import com.ftxeven.aircore.gui.render.PlayerHeadResolver;
import com.ftxeven.aircore.gui.screen.ConfirmScreen;
import com.ftxeven.aircore.gui.screen.GuiScreen;
import com.ftxeven.aircore.gui.screen.HoldingScreen;
import com.ftxeven.aircore.gui.screen.HomeScreen;
import com.ftxeven.aircore.gui.screen.LeaderboardScreen;
import com.ftxeven.aircore.gui.screen.LiveScreen;
import com.ftxeven.aircore.gui.screen.MenuScreen;
import com.ftxeven.aircore.gui.screen.PreviewScreen;
import com.ftxeven.aircore.gui.screen.WorthScreen;
import com.ftxeven.aircore.model.PlayerProfile;
import com.ftxeven.aircore.module.ModuleManager;
import com.ftxeven.aircore.service.ServiceManager;
import com.ftxeven.aircore.service.holding.HoldingKind;
import com.ftxeven.aircore.service.inventory.InventoryHandle;
import com.ftxeven.aircore.service.inventory.InventoryKind;
import com.ftxeven.aircore.core.util.Scheduler;
import com.ftxeven.aircore.util.TimeFormatter;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.*;
import java.util.logging.Logger;

// The GUI engine with this plugin's screens and actions on it
public final class PluginGuiManager {

    private final GuiManager guis;
    private final ConfigManager configs;
    private final ServiceManager services;
    private final ModuleManager modules;
    private final Messenger messenger;
    private final Logger logger;
    private final Layouts layouts;
    private final Map<String, GuiScreen> screens = new HashMap<>(); // the ones known by their GUI's id

    private PluginGuiManager(GuiManager guis,
                             ConfigManager configs,
                             ServiceManager services,
                             ModuleManager modules,
                             Messenger messenger,
                             Logger logger) {
        this.guis = guis;
        this.configs = configs;
        this.services = services;
        this.modules = modules;
        this.messenger = messenger;
        this.logger = logger;
        this.layouts = new Layouts(guis);
    }

    public static @Nullable PluginGuiManager create(JavaPlugin plugin,
                                                    Messenger messenger,
                                                    ConfigManager configs,
                                                    HookRegistry hooks,
                                                    ServiceManager services,
                                                    ModuleManager modules,
                                                    AnimationManager animations) {
        Targets targets = new Targets(
                new PlayerLookup(services.profiles(), configs::main),
                () -> configs.commands().selectors(),
                new Feedback(configs, messenger, services));

        GuiManager guis = GuiManager.builder(plugin, messenger, animations, targets)
                .hooks(hooks)
                .heads(new PlayerHeadResolver(services.profiles()))
                .players(name -> services.profiles().findByName(name).map(PlayerProfile::uuid).orElse(null))
                .cooldownFormatter(seconds -> TimeFormatter.duration(
                        Duration.ofSeconds(Math.max(1L, (long) Math.ceil(seconds))),
                        configs.main().formatting(),
                        configs.lang()))
                .layoutReplaceKeys(LayoutConfig.TEMPLATE_BLOCKS)
                .build();

        if (guis == null) {
            return null;
        }

        guis.onStaleClick((viewer, session) -> messenger.send(viewer,
                Message.of(configs.lang().get("errors.general.stale-entry"), session.placeholders())));

        PluginGuiManager manager = new PluginGuiManager(
                guis, configs, services, modules, messenger, plugin.getLogger());

        manager.layouts.load();
        GuiActions.register(manager);
        manager.registerScreens();
        manager.bind();

        return manager;
    }

    // Screens

    private void registerScreens() {
        screen(new HomeScreen(this, HomeScreen.Type.BROWSE), GuiIds.HOMES, GuiIds.PLAYER_HOMES);
        screen(new HomeScreen(this, HomeScreen.Type.SEARCH), GuiIds.HOME_SEARCH);
        screen(new HomeScreen(this, HomeScreen.Type.CONFIRM), GuiIds.CONFIRM_HOME, GuiIds.CONFIRM_DELETE_HOME);
        screen(new HomeScreen(this, HomeScreen.Type.CUSTOMIZE), GuiIds.CUSTOMIZE_HOME);

        screen(new PreviewScreen(this, PreviewScreen.Type.ITEM), GuiIds.PREVIEW_ITEM);
        screen(new PreviewScreen(this, PreviewScreen.Type.INVENTORY), GuiIds.PREVIEW_INVENTORY);
        screen(new PreviewScreen(this, PreviewScreen.Type.ENDERCHEST), GuiIds.PREVIEW_ENDERCHEST);
        screen(new PreviewScreen(this, PreviewScreen.Type.SHULKER), GuiIds.PREVIEW_SHULKER);
        screen(new PreviewScreen(this, PreviewScreen.Type.KIT), GuiIds.KIT_PREVIEW, GuiIds.CONFIRM_KIT);

        screen(new ConfirmScreen(this, ConfirmScreen.Type.TARGET),
                GuiIds.CONFIRM_TPA,
                GuiIds.CONFIRM_TPAHERE,
                GuiIds.CONFIRM_TPAHERE_ALL,
                GuiIds.CONFIRM_CLEARINVENTORY,
                GuiIds.CONFIRM_CLEARINVENTORY_ALL);
        screen(new ConfirmScreen(this, ConfirmScreen.Type.PAY), GuiIds.CONFIRM_PAY);
        screen(new ConfirmScreen(this, ConfirmScreen.Type.WARP), GuiIds.CONFIRM_WARP);
        screen(new ConfirmScreen(this, ConfirmScreen.Type.BACK), GuiIds.CONFIRM_BACK);

        screen(HoldingScreen.menu(this, HoldingKind.SELL), GuiIds.SELL);
        screen(HoldingScreen.confirmation(this, HoldingKind.SELL),
                GuiIds.CONFIRM_SELL, GuiIds.CONFIRM_SELL_ALL);
        screen(HoldingScreen.menu(this, HoldingKind.DISPOSAL), GuiIds.DISPOSAL);
        screen(HoldingScreen.confirmation(this, HoldingKind.DISPOSAL),
                GuiIds.CONFIRM_DISPOSE, GuiIds.CONFIRM_DISPOSE_ALL);

        screen(LiveScreen.inventory(this), GuiIds.INVSEE_INVENTORY);
        screen(LiveScreen.enderChest(this), GuiIds.INVSEE_ENDERCHEST, GuiIds.ENDERCHEST);

        screen(WorthScreen.list(this), GuiIds.WORTH);
        screen(WorthScreen.search(this), GuiIds.WORTH_SEARCH);
        screen(LeaderboardScreen.search(this), GuiIds.LEADERBOARD_SEARCH);
    }

    private void screen(GuiScreen screen, String... ids) {
        for (String id : ids) {
            screens.put(id, screen);
        }
    }

    // every loaded GUI gets a screen: the one for its id, a board when its layout names one, otherwise a menu
    private void bind() {
        GuiScreen board = LeaderboardScreen.board(this);
        GuiScreen menu = new MenuScreen(this);

        for (String id : guis.ids()) {
            guis.definition(id).ifPresent(config -> guis.dynamicRenderer(id, screens.getOrDefault(
                    id, layouts.of(config).leaderboard() != null ? board : menu)));
        }

        screens.keySet().stream()
                .filter(id -> guis.definition(id).isEmpty())
                .forEach(id -> logger.warning("No GUI was loaded from guis/" + id + ".yml, check the file name"));
    }

    // Entry

    // From outside a GUI, such as a command: starts a new history. 'target' is whose data the screen shows
    public void open(Player viewer,
                     String guiId,
                     @Nullable UUID target,
                     Map<String, Object> attributes) {
        if (!GuiActions.enabled(guis, guiId)) {
            logger.warning("Can't open GUI '" + guiId + "' for " + viewer.getName() + ": it isn't loaded and enabled");
            return;
        }

        if (screens.get(guiId) instanceof LiveScreen) {
            logger.warning("Can't open GUI '" + guiId + "' for " + viewer.getName()
                    + ": it shows a live inventory, which has to be loaded first");
            return;
        }

        Map<String, Object> seeded = new HashMap<>(attributes);

        if (target != null) {
            seeded.put(GuiSession.ATTR_TARGET, target);
        }

        guis.open(viewer, guiId, Map.of(), OpenOptions.entry(seeded, List.of()));
    }

    // Live inventories

    public void openOwnEnderChest(Player player, @Nullable String guiId) {
        openLiveInventory(player, player.getUniqueId(), InventoryKind.ENDER, true, guiId);
    }

    public void openLiveInventory(Player viewer,
                                  UUID target,
                                  InventoryKind kind,
                                  boolean canModify,
                                  @Nullable String guiId) {
        if (guiId == null || !GuiActions.enabled(guis, guiId)) {
            logger.warning("Can't show a live inventory to " + viewer.getName() + ": GUI '" + guiId
                    + "' isn't loaded and enabled");
            return;
        }

        services.inventories()
                .open(viewer.getUniqueId(), target, kind, canModify,
                        change -> Scheduler.runEntity(viewer, () -> applyRemoteChange(viewer, change)))
                .thenAccept(opened -> Scheduler.runEntity(viewer, () -> guis.open(
                        viewer,
                        guiId,
                        Map.of(),
                        OpenOptions.entry(Map.of(
                                GuiSession.ATTR_TARGET, target,
                                SessionKeys.LIVE_HANDLE, opened.handle(),
                                SessionKeys.LIVE_CONTENTS, opened.initialContents(),
                                SessionKeys.LIVE_CAN_MODIFY, canModify), List.of()))))
                .exceptionally(error -> {
                    logger.warning("Could not open " + guiId + " for " + viewer.getName() + ": " + error.getMessage());
                    return null;
                });
    }

    private void applyRemoteChange(Player viewer, InventoryHandle.SlotChange change) {
        GuiSession session = guis.session(viewer);

        if (session != null && session.liveContainer() instanceof RemoteContainer container) {
            container.applyRemoteChange(session, change);
        }
    }

    // Lifecycle

    public boolean reload() {
        boolean loaded = guis.reload();
        layouts.reload();
        bind();
        return loaded;
    }

    public void shutdown() {
        guis.shutdown();
    }

    // Accessors

    public GuiManager guis() {
        return guis;
    }

    public Layouts layouts() {
        return layouts;
    }

    public ConfigManager configs() {
        return configs;
    }

    public ServiceManager services() {
        return services;
    }

    public ModuleManager modules() {
        return modules;
    }

    public Messenger messenger() {
        return messenger;
    }

    public Logger logger() {
        return logger;
    }
}