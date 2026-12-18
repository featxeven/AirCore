package com.ftxeven.aircore.service;

import com.ftxeven.aircore.AirCore;
import com.ftxeven.aircore.module.chat.filter.ProfanityFilter;
import com.ftxeven.aircore.module.economy.worth.ItemMatcher;
import com.ftxeven.aircore.service.inventory.InventoryService;
import com.ftxeven.aircore.service.item.HoldingService;
import com.ftxeven.aircore.service.item.ItemTaker;
import com.ftxeven.aircore.service.item.ItemTextService;

public final class ServiceManager {

    private final PlayerService players;
    private final BlockService blocks;
    private final ProfanityFilter profanity;
    private final InventoryService inventories;
    private final HoldingService holding;
    private final ItemTextService itemText;
    private final ItemTaker itemTaker;
    private final ConfirmationService confirmations;
    private final CommandCooldownService commandCooldowns;
    private final LeaderboardService leaderboards;

    public ServiceManager(AirCore plugin) {
        players = new PlayerService(
                plugin.cache(),
                plugin.database(),
                plugin.configs());
        blocks = new BlockService(
                plugin.cache(),
                plugin.configs(),
                players);
        profanity = new ProfanityFilter(
                plugin);
        inventories = new InventoryService(
                plugin.getLogger(),
                plugin.database().inventories(),
                plugin.cache().writes());
        holding = new HoldingService();
        itemText = new ItemTextService(
                plugin.configs(),
                profanity);
        itemTaker = new ItemTaker(
                new ItemMatcher(plugin.hooks()));
        confirmations = new ConfirmationService();
        commandCooldowns = new CommandCooldownService(
                plugin.cache(),
                plugin.configs());
        leaderboards = new LeaderboardService(
                plugin.getLogger(),
                plugin.configs(),
                players,
                () -> plugin.modules().variables());
    }

    public PlayerService players() {
        return players;
    }

    public BlockService blocks() {
        return blocks;
    }

    public ProfanityFilter profanity() {
        return profanity;
    }

    public InventoryService inventories() {
        return inventories;
    }

    public HoldingService holding() {
        return holding;
    }

    public ItemTextService itemText() {
        return itemText;
    }

    public ItemTaker itemTaker() {
        return itemTaker;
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


    // Lifecycle

    public void load() {
        leaderboards.load();
    }

    public void reload() {
        load();
    }

    public void stop() {
        if (players != null) {
            players.handleShutdown();
        }
    }
}