package com.ftxeven.aircore.command.player.economy;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.command.Screens.Screen;
import com.ftxeven.aircore.gui.GuiIds;
import com.ftxeven.aircore.gui.render.GuiFlags;
import com.ftxeven.aircore.module.economy.EconomyModule;
import com.ftxeven.aircore.module.economy.sell.SellHandler;
import org.bukkit.entity.Player;

import java.util.LinkedHashMap;
import java.util.Map;

public final class SellCommand extends BaseCommand {

    public SellCommand(Context ctx) {
        super(ctx, "sell");
    }

    @Override
    public boolean playerOnly() {
        return true;
    }

    @Override
    public void execute(Invocation invocation) {
        Player player = invocation.player();
        Screen menu = new Screen(GuiIds.SELL, Map.of(), Map.of(), GuiFlags.builder(player).build());

        if (!screens().open(player, menu)) {
            sellHand(invocation);
        }
    }

    private void sellHand(Invocation invocation) {
        Player player = invocation.player();
        EconomyModule economy = modules().economy();

        switch (economy.sell().sellHand(player)) {
            case SellHandler.Verdict.Sold sold -> {
                completeCooldown(invocation);
                Map<String, String> placeholders = new LinkedHashMap<>();
                economy.formatter().formatInto(placeholders, "amount", sold.amount());
                economy.formatter().formatOptionalInto(placeholders, "tax", sold.tax(), "placeholders.empty.tax");
                feedback().send(player, "economy.sell.success", placeholders);
            }
            case SellHandler.Verdict.Nothing ignored -> feedback().send(player, "economy.sell.errors.nothing");
            case SellHandler.Verdict.Invalid ignored -> feedback().send(player, "economy.sell.errors.invalid");
            case SellHandler.Verdict.ExceedsMax exceeds -> {
                Map<String, String> placeholders = new LinkedHashMap<>();
                economy.formatter().formatInto(placeholders, "limit", exceeds.limit());
                feedback().send(player, "economy.sell.errors.exceed-max", placeholders);
            }
        }
    }
}