package com.ftxeven.aircore.command.player.teleport;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.core.command.argument.FlagTokens;
import com.ftxeven.aircore.core.command.argument.FlagTokens.Flag;
import com.ftxeven.aircore.database.repository.LocationRepository;
import com.ftxeven.aircore.model.NamedLocation;
import com.ftxeven.aircore.module.Positions;
import com.ftxeven.aircore.module.teleport.TeleportModule;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Optional;

// "/setspawn [flags]" and "/deletespawn [flags]"
public final class SpawnEditCommand extends BaseCommand {

    private static final String LANG = "teleport.spawn.";

    private final boolean deletes;

    private final Flag<Boolean> firstJoin = Flag.bool("first_join");
    private final Flag<String> group;
    private final List<Flag<?>> flags;

    private SpawnEditCommand(Context ctx,
                             String key,
                             boolean deletes) {
        super(ctx, key);
        this.deletes = deletes;
        // only deleting has groups to suggest: the ones that have a spawn
        this.group = Flag.text("group", () -> deletes ? teleport().configuredSpawnGroups() : List.of());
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
    public List<String> tabComplete(CommandSender sender,
                                    String[] args) {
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

    private void save(Invocation invocation,
                      Spawn spawn) {
        Player player = invocation.player();

        teleport().setSpawn(spawn.key(), Positions.of(player.getLocation()), player.getUniqueId());
        completeCooldown(invocation);
        report(player, "set", spawn, teleport().findSpawn(spawn.key()));
    }

    private void remove(Invocation invocation,
                        Spawn spawn) {
        Optional<NamedLocation> stored = teleport().findSpawn(spawn.key());

        if (stored.isEmpty() || !teleport().deleteSpawn(stored.get().key())) {
            feedback().send(invocation.sender(), LANG + "errors.not-set");
            return;
        }

        completeCooldown(invocation);
        report(invocation.sender(), "deleted", spawn, stored);
    }

    private void report(CommandSender sender,
                        String verb,
                        Spawn spawn,
                        Optional<NamedLocation> stored) {
        if (spawn.firstJoin()) {
            feedback().send(sender, LANG + verb + "-first-join");
        } else if (spawn.group() != null) {
            String name = stored.flatMap(location -> LocationRepository.groupNameFromSpawnKey(location.key()))
                    .orElse(spawn.group());
            feedback().send(sender, LANG + verb + "-group", Map.of("group", escapeUserInput(name)));
        } else {
            feedback().send(sender, LANG + verb);
        }
    }

    private TeleportModule teleport() {
        return modules().teleport();
    }

    // which spawn the flags point at
    private record Spawn(boolean firstJoin,
                         @Nullable String group) {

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