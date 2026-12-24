package com.ftxeven.aircore.command.player.kits;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.core.command.argument.FlagTokens;
import com.ftxeven.aircore.core.command.argument.FlagTokens.Flag;
import com.ftxeven.aircore.model.Kit;
import com.ftxeven.aircore.module.kits.KitMessages;
import com.ftxeven.aircore.module.kits.KitsModule;
import com.ftxeven.aircore.service.Outcome;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;

public final class KitEditCommand extends BaseCommand {

    private enum Mode {
        CREATE,
        EDIT,
        DELETE
    }

    private final Mode mode;

    private final Flag<Integer> cooldown = Flag.duration("cooldown", durations());
    private final Flag<Boolean> oneTime = Flag.bool("one_time");
    private final Flag<Boolean> dropOnFullInventory = Flag.bool("drop_on_full_inventory");
    private final Flag<Boolean> exactSlots = Flag.bool("exact_slots");
    private final Flag<Boolean> requiresPermission = Flag.bool("requires_permission");
    private final List<Flag<?>> flags = List.of(
            cooldown, oneTime, dropOnFullInventory, exactSlots, requiresPermission);

    private KitEditCommand(Context ctx, String key, Mode mode) {
        super(ctx, key);
        this.mode = mode;
    }

    public static KitEditCommand create(Context ctx) {
        return new KitEditCommand(ctx, "createkit", Mode.CREATE);
    }

    public static KitEditCommand edit(Context ctx) {
        return new KitEditCommand(ctx, "editkit", Mode.EDIT);
    }

    public static KitEditCommand delete(Context ctx) {
        return new KitEditCommand(ctx, "deletekit", Mode.DELETE);
    }

    @Override
    public boolean playerOnly() {
        return mode != Mode.DELETE;
    }

    @Override
    public Arity arity(CommandSender sender) {
        return mode == Mode.DELETE ? Arity.exactly(1) : Arity.atLeast(1);
    }

    @Override
    public List<String> tabComplete(CommandSender sender, String[] args) {
        if (mode == Mode.DELETE || args.length <= 1) {
            return super.tabComplete(sender, args);
        }

        return FlagTokens.suggest(args, 1, flags);
    }

    @Override
    public void execute(Invocation invocation) {
        CommandSender sender = invocation.sender();
        String name = invocation.args()[0];
        Kit existing = kits().find(name).orElse(null);

        if (mode == Mode.CREATE && existing != null) {
            feedback().send(sender, "kits.errors.already-exists",
                    Map.of("name", escapeUserInput(existing.name())));
        } else if (mode != Mode.CREATE && existing == null) {
            services().notices().send(sender, KitMessages.notFound(name));
        } else if (mode == Mode.DELETE) {
            remove(invocation, existing);
        } else {
            write(invocation, name, existing);
        }
    }

    // 'existing' is null when creating
    private void write(Invocation invocation, String name, @Nullable Kit existing) {
        Player player = invocation.player();

        withFlags(invocation, 1, flags, values -> {
            KitsModule.Overrides overrides = new KitsModule.Overrides(
                    values.get(cooldown),
                    values.get(oneTime),
                    values.get(dropOnFullInventory),
                    values.get(exactSlots),
                    values.get(requiresPermission));

            if (existing != null) {
                Kit edited = kits().edit(existing, player, overrides);
                completeCooldown(invocation);
                kits().messages().edited(player, edited);
                return;
            }

            switch (kits().create(name, player, overrides)) {
                case Outcome.Ok<Kit>(Kit created) -> {
                    completeCooldown(invocation);
                    kits().messages().created(player, created);
                }
                case Outcome.Denied<Kit> denied -> services().notices().report(player, denied);
            }
        });
    }

    private void remove(Invocation invocation, Kit kit) {
        CommandSender sender = invocation.sender();

        if (!kits().delete(kit)) {
            services().notices().send(sender, KitMessages.notFound(kit.name()));
            return;
        }

        completeCooldown(invocation);
        kits().messages().deleted(sender, kit);
    }

    private KitsModule kits() {
        return modules().kits();
    }
}