package com.ftxeven.aircore.service;

import com.ftxeven.aircore.AirCore;
import com.ftxeven.aircore.model.PlayerProfile;
import com.ftxeven.aircore.service.confirmation.ConfirmationService;
import com.ftxeven.aircore.service.cooldown.CommandCooldownService;
import com.ftxeven.aircore.service.holding.HoldingService;
import com.ftxeven.aircore.service.inventory.InventoryService;
import com.ftxeven.aircore.service.item.ItemMatcher;
import com.ftxeven.aircore.service.leaderboard.LeaderboardService;
import com.ftxeven.aircore.service.player.BalanceService;
import com.ftxeven.aircore.service.player.BlockService;
import com.ftxeven.aircore.service.player.PlayerNames;
import com.ftxeven.aircore.service.player.ProfileApplier;
import com.ftxeven.aircore.service.player.ProfileService;
import com.ftxeven.aircore.service.player.SessionService;
import com.ftxeven.aircore.service.text.ProfanityService;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.PlayerDeathEvent;

import java.util.UUID;
import java.util.function.BiConsumer;

// builds the services, and passes the server's lifecycle on to the ones that need it
public final class ServiceManager {

    private final Notices notices;

    private final ProfileService profiles;
    private final PlayerNames names;
    private final ProfileApplier applier;
    private final SessionService sessions;
    private final BalanceService balances;
    private final BlockService blocks;

    private final InventoryService inventories;
    private final HoldingService holding;
    private final ItemMatcher matcher;
    private final ProfanityService profanity;

    private final ConfirmationService confirmations;
    private final CommandCooldownService commandCooldowns;
    private final LeaderboardService leaderboards;

    public ServiceManager(AirCore plugin) {
        notices = new Notices(plugin.configs(), plugin.messenger());

        profiles = new ProfileService(plugin.cache(), plugin.database());
        names = new PlayerNames(profiles, plugin.configs());
        applier = new ProfileApplier(profiles, plugin.configs());
        sessions = new SessionService(plugin.cache(), plugin.database(), plugin.configs(), profiles, applier);
        balances = new BalanceService(plugin.cache(), plugin.database(), profiles);
        blocks = new BlockService(plugin.cache(), plugin.configs(), profiles);

        inventories = new InventoryService(
                plugin.getLogger(),
                plugin.database().inventories(),
                plugin.cache().writes());
        holding = new HoldingService();
        matcher = new ItemMatcher(plugin.hooks());
        profanity = new ProfanityService(plugin, () -> plugin.configs().chat().filters().profanity().wordsFile());

        confirmations = new ConfirmationService();
        commandCooldowns = new CommandCooldownService(plugin.cache(), plugin.configs());
        leaderboards = new LeaderboardService(
                plugin.getLogger(),
                plugin.configs(),
                profiles,
                balances,
                sessions);
    }

    // Lifecycle

    public void load() {
        leaderboards.load();
    }

    public void reload() {
        load();
    }

    // plugins are disabled before players are dropped, so no quit follows and nothing can be scheduled
    public void stop() {
        Bukkit.getOnlinePlayers().forEach(holding::quit); // first, as in 'quit'
        inventories.saveAll();
        sessions.saveAll();
    }

    // Players, all on the player's own thread

    public void join(Player player,
                     BiConsumer<PlayerProfile, Boolean> onResolved) {
        sessions.join(player, onResolved);
        inventories.join(player);
    }

    // call before the GUIs close, or what a menu holds goes back into an inventory the death may be about to empty
    public void death(PlayerDeathEvent event) {
        holding.death(event);
    }

    // call after the GUIs disconnected them, so anything a menu still held is handed back
    public void quit(Player player) {
        UUID uuid = player.getUniqueId();

        holding.quit(player); // first, so what is handed back gets saved with the inventory
        inventories.closeViewer(uuid);
        inventories.quit(player);
        confirmations.clear(uuid);
        blocks.release(uuid);
        sessions.quit(player); // last, as it drops the cached profile
    }

    // Accessors

    public Notices notices() {
        return notices;
    }

    public ProfileService profiles() {
        return profiles;
    }

    public PlayerNames names() {
        return names;
    }

    public ProfileApplier applier() {
        return applier;
    }

    public SessionService sessions() {
        return sessions;
    }

    public BalanceService balances() {
        return balances;
    }

    public BlockService blocks() {
        return blocks;
    }

    public InventoryService inventories() {
        return inventories;
    }

    public HoldingService holding() {
        return holding;
    }

    public ItemMatcher matcher() {
        return matcher;
    }

    public ProfanityService profanity() {
        return profanity;
    }

    public ConfirmationService confirmations() {
        return confirmations;
    }

    public CommandCooldownService commandCooldowns() {
        return commandCooldowns;
    }

    public LeaderboardService leaderboards() {
        return leaderboards;
    }
}