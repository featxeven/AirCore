package com.ftxeven.aircore.command.player.teleport;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.core.command.argument.FlagTokens;
import com.ftxeven.aircore.core.command.argument.FlagTokens.Flag;
import com.ftxeven.aircore.database.repository.LocationRepository;
import com.ftxeven.aircore.model.NamedLocation;
import com.ftxeven.aircore.model.Position;
import com.ftxeven.aircore.module.teleport.TeleportMessages;
import com.ftxeven.aircore.module.teleport.TeleportModule;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.List;

public final class SpawnEditCommand extends BaseCommand {

    private final boolean deletes;
    private final Flag<Boolean> firstJoin = Flag.bool("first_join");
    private final Flag<String> group;
    private final List<Flag<?>> flags;

    private SpawnEditCommand(Context ctx, String key, boolean deletes) {
        super(ctx, key);
        this.deletes = deletes;
        this.group = Flag.text("group", () -> deletes ? teleport().spawnGroups() : List.of());
        this.flags = List.of(firstJoin, group);
    }

    public static SpawnEditCommand set(Context ctx) {
        return new SpawnEditCommand(ctx, "setspawn", false);
    }

    public static SpawnEditCommand delete(Context ctx) {
        return new SpawnEditCommand(ctx, "deletespawn", true);
    }

    @Override
    public boolean playerOnly() {
        return !deletes;
    }

    @Override
    public Arity arity(CommandSender sender) {
        return Arity.ANY;
    }

    @Override
    public List<String> tabComplete(CommandSender sender, String[] args) {
        return FlagTokens.suggest(args, 0, flags);
    }

    @Override
    public void execute(Invocation invocation) {
        withFlags(invocation, 0, flags, values -> {
            Spawn spawn = new Spawn(Boolean.TRUE.equals(values.get(firstJoin)), values.get(group));

            if (spawn.firstJoin() && spawn.group() != null) {
                feedback().send(invocation.sender(), "errors.access.conflicting-params");
            } else if (deletes) {
                remove(invocation, spawn);
            } else {
                save(invocation, spawn);
            }
        });
    }

    private void save(Invocation invocation, Spawn spawn) {
        Player player = invocation.player();

        teleport().spawns().save(spawn.key(), Position.of(player.getLocation()), player.getUniqueId());
        completeCooldown(invocation);

        String key = teleport().spawns().find(spawn.key()).map(NamedLocation::key).orElse(spawn.key());
        teleport().messages().spawnSet(player, key);
    }

    private void remove(Invocation invocation, Spawn spawn) {
        NamedLocation stored = teleport().spawns().find(spawn.key()).orElse(null);

        if (stored == null || !teleport().spawns().delete(stored.key())) {
            services().notices().send(invocation.sender(), TeleportMessages.spawnNotSet());
            return;
        }

        completeCooldown(invocation);
        teleport().messages().spawnDeleted(invocation.sender(), stored.key());
    }

    private TeleportModule teleport() {
        return modules().teleport();
    }

    private record Spawn(boolean firstJoin, @Nullable String group) {

        String key() {
            if (firstJoin) {
                return LocationRepository.SPAWN_FIRST_JOIN;
            }

            return group != null
                    ? LocationRepository.spawnGroup(group)
                    : LocationRepository.SPAWN_DEFAULT;
        }
    }
}