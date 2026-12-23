package com.ftxeven.aircore.command.player.kits;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.model.Kit;
import com.ftxeven.aircore.module.kits.KitParams;
import com.ftxeven.aircore.module.kits.KitsModule;
import com.ftxeven.aircore.util.TimeFormatter;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

// "/createkit", "/editkit" and "/deletekit"
public final class KitEditCommand extends BaseCommand {

    private enum Mode {
        CREATE,
        EDIT,
        DELETE
    }

    private final Mode mode;

    private KitEditCommand(Context ctx,
                           String key,
                           Mode mode) {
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
    public List<String> tabComplete(CommandSender sender,
                                    String[] args) {
        if (mode == Mode.DELETE || args.length <= 1) {
            return super.tabComplete(sender, args);
        }

        return KitParams.suggestTokens(Arrays.copyOfRange(args, 1, args.length - 1), args[args.length - 1]);
    }

    @Override
    public void execute(Invocation invocation) {
        CommandSender sender = invocation.sender();
        String name = invocation.args()[0];
        Optional<Kit> existing = kits().find(name);

        if (mode == Mode.CREATE && existing.isPresent()) {
            feedback().send(sender, "kits.errors.already-exists",
                    Map.of("name", escapeUserInput(existing.get().name())));
        } else if (mode != Mode.CREATE && existing.isEmpty()) {
            notFound(sender, name);
        } else if (mode == Mode.DELETE) {
            remove(invocation, existing.get());
        } else {
            write(invocation, name, existing.orElse(null));
        }
    }

    // 'existing' is null when creating
    private void write(Invocation invocation,
                       String name,
                       @Nullable Kit existing) {
        Player player = invocation.player();
        String[] params = Arrays.copyOfRange(invocation.args(), 1, invocation.args().length);

        switch (KitParams.parse(params)) {
            case KitParams.Result.UnknownParam(String token) -> feedback().send(player,
                    "errors.access.invalid-param", Map.of("param", escapeUserInput(token)));

            case KitParams.Result.InvalidValue(String param, String value) -> feedback().send(player,
                    "errors.access.invalid-param-value",
                    Map.of("param", param, "value", escapeUserInput(value)));

            case KitParams.Result.Success(KitParams parsed) -> {
                ItemStack[] items = KitsModule.captureItems(player);
                Kit kit = existing == null
                        ? kits().build(name, items, parsed, player.getUniqueId())
                        : kits().applyEdits(existing, parsed, items);
                kits().save(kit);
                completeCooldown(invocation);

                if (existing != null) {
                    feedback().send(player, "kits.edited", Map.of("name", escapeUserInput(kit.name())));
                    return;
                }

                feedback().send(player, "kits.created", Map.of(
                        "name", escapeUserInput(kit.name()),
                        "cooldown", TimeFormatter.duration(
                                Duration.ofSeconds(kits().cooldownSeconds(kit)),
                                configs().main().formatting(),
                                configs().lang())
                ));
            }
        }
    }

    private void remove(Invocation invocation,
                        Kit kit) {
        CommandSender sender = invocation.sender();

        if (!kits().delete(kit.name())) {
            notFound(sender, kit.name());
            return;
        }

        completeCooldown(invocation);
        feedback().send(sender, "kits.deleted", Map.of("name", escapeUserInput(kit.name())));
    }

    private void notFound(CommandSender sender,
                          String name) {
        feedback().send(sender, "kits.errors.not-found", Map.of("name", escapeUserInput(name)));
    }

    private KitsModule kits() {
        return modules().kits();
    }
}