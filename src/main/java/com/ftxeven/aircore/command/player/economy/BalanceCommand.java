package com.ftxeven.aircore.command.player.economy;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.command.Screens.Screen;
import com.ftxeven.aircore.core.command.argument.Targets.Access;
import com.ftxeven.aircore.database.repository.PlayerRepository;
import com.ftxeven.aircore.gui.GuiIds;
import com.ftxeven.aircore.module.economy.EconomyConfig;
import com.ftxeven.aircore.util.Scheduler;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

// "/balance [player]" and "/baltop"
public final class BalanceCommand extends BaseCommand {

    private final boolean ranked;

    private BalanceCommand(Context ctx,
                           String key,
                           Access access,
                           boolean ranked) {
        super(ctx, key, access);
        this.ranked = ranked;
    }

    public static BalanceCommand own(Context ctx) {
        return new BalanceCommand(ctx, "balance", othersAccess("balance"), false);
    }

    public static BalanceCommand top(Context ctx) {
        return new BalanceCommand(ctx, "baltop", Access.ANY_PLAYER, true);
    }

    @Override
    public Arity arity(CommandSender sender) {
        return ranked ? Arity.NONE : arityWithTarget(sender, 0);
    }

    @Override
    public void execute(Invocation invocation) {
        if (ranked) {
            showTop(invocation);
        } else {
            showBalance(invocation);
        }
    }

    private void showBalance(Invocation invocation) {
        CommandSender sender = invocation.sender();

        withPlayer(sender, invocation.arg(0), access(), (target, profile) -> {
            completeCooldown(invocation);

            Map<String, String> placeholders = target.self()
                    ? new LinkedHashMap<>()
                    : feedback().targetPlaceholders(target.uuid());
            modules().economy().formatter().formatInto(placeholders, "balance", profile.balance());

            feedback().send(sender, "economy.balance." + (target.self() ? "self" : "other"), placeholders);
        });
    }

    private void showTop(Invocation invocation) {
        CommandSender sender = invocation.sender();
        completeCooldown(invocation);

        if (sender instanceof Player player && screens().open(player, Screen.of(GuiIds.BALTOP))) {
            return;
        }

        EconomyConfig.Baltop settings = configs().economy().baltop();

        Scheduler.runAsync(() -> {
            List<PlayerRepository.BalanceEntry> top = services().players()
                    .topBalances(true, settings.maxEntries(), settings.minBalance());
            Scheduler.runTargetAware(sender, () -> sendTop(sender, top));
        });
    }

    private void sendTop(CommandSender sender,
                         List<PlayerRepository.BalanceEntry> top) {
        List<Integer> indexes = IntStream.range(0, top.size()).boxed().toList();

        feedback().sendList(sender, "economy.baltop.list", "entries", indexes, index -> {
            PlayerRepository.BalanceEntry entry = top.get(index);
            Map<String, String> placeholders = new LinkedHashMap<>();
            services().players().formatDisplayName(placeholders, "player", entry.holder());
            placeholders.put("rank", String.valueOf(index + 1));
            placeholders.put("balance", modules().economy().formatter().format(entry.balance()));

            return feedback().render(sender, "economy.baltop.list.entry", placeholders);
        });
    }
}