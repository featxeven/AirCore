package com.ftxeven.aircore.command.player.utilities;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.command.Screens;
import com.ftxeven.aircore.gui.GuiIds;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.util.ItemDisplay;
import org.bukkit.GameMode;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.util.*;
import java.util.function.BiPredicate;

// player-only commands that take nothing: /compass, /hat, /disposal, /enderchest and the workstations
public final class SelfCommand extends BaseCommand {

    private final String permission;
    // true when the command did something, which starts its cooldown
    private final BiPredicate<SelfCommand, Player> action;

    private SelfCommand(Context ctx,
                        String key,
                        String permission,
                        BiPredicate<SelfCommand, Player> action) {
        super(ctx, key);
        this.permission = permission;
        this.action = action;
    }

    public static List<SelfCommand> all(Context ctx) {
        List<SelfCommand> commands = new ArrayList<>(List.of(
                of(ctx, "compass", SelfCommand::compass),
                of(ctx, "hat", SelfCommand::hat),
                of(ctx, "disposal", SelfCommand::disposal),
                of(ctx, "enderchest", SelfCommand::enderchest)
        ));

        for (VirtualWorkstation station : VirtualWorkstation.values()) {
            commands.add(new SelfCommand(ctx, station.commandKey(),
                    Permissions.Command.virtual(station.commandKey()),
                    (command, player) -> {
                        station.open(player);
                        return true;
                    }));
        }

        return commands;
    }

    private static SelfCommand of(Context ctx,
                                  String key,
                                  BiPredicate<SelfCommand, Player> action) {
        return new SelfCommand(ctx, key, Permissions.Command.of(key), action);
    }

    @Override
    public String permission() {
        return permission;
    }

    @Override
    public boolean playerOnly() {
        return true;
    }

    @Override
    public void execute(Invocation invocation) {
        if (action.test(this, invocation.player())) {
            completeCooldown(invocation);
        }
    }

    private boolean compass(Player player) {
        double bearing = Headings.bearing(player.getLocation().getYaw());

        feedback().send(player, "utilities.compass.facing", Map.of(
                "direction", feedback().text("utilities.compass.values." + Headings.key(bearing)),
                "degrees", String.valueOf(Math.round(bearing) % 360)
        ));
        return true;
    }

    private boolean hat(Player player) {
        PlayerInventory inventory = player.getInventory();
        ItemStack held = inventory.getItemInMainHand();

        if (held.getType().isAir()) {
            feedback().send(player, "utilities.hat.errors.no-item");
            return false;
        }

        ItemStack previous = inventory.getHelmet();
        boolean wearing = previous != null && !previous.getType().isAir();

        if (wearing && player.getGameMode() != GameMode.CREATIVE
                && previous.containsEnchantment(Enchantment.BINDING_CURSE)) {
            feedback().send(player, "utilities.hat.errors.bound");
            return false;
        }

        int amount = held.getAmount();
        ItemStack placed = held.asOne();
        ItemStack rest = amount > 1 ? held.asQuantity(amount - 1) : previous; // one item swaps

        inventory.setHelmet(placed);
        inventory.setItemInMainHand(rest);

        if (amount > 1 && wearing) {
            inventory.addItem(previous).values()
                    .forEach(left -> player.getWorld().dropItemNaturally(player.getLocation(), left));
        }

        Map<String, String> placeholders = new LinkedHashMap<>();
        ItemDisplay.formatInto(placeholders, "item", placed, configs().lang());
        feedback().send(player, "utilities.hat.success", placeholders);
        return true;
    }

    private boolean disposal(Player player) {
        String guiId = screens().idIfEnabled(GuiIds.DISPOSAL);
        screens().open(player, Screens.Screen.of(guiId));
        return guiId != null;
    }

    private boolean enderchest(Player player) {
        String guiId = screens().idIfEnabled(GuiIds.ENDERCHEST);
        guis().openOwnEnderChest(player, guiId);
        return guiId != null;
    }
}