package com.ftxeven.aircore.command.player.teleport;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.database.repository.LocationRepository;
import com.ftxeven.aircore.model.NamedLocation;
import com.ftxeven.aircore.module.Positions;
import com.ftxeven.aircore.module.teleport.SpawnParams;
import com.ftxeven.aircore.module.teleport.TeleportModule;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.*;

// "/setspawn [params]" and "/deletespawn [params]"
public final class SpawnEditCommand extends BaseCommand {

    private static final String LANG = "teleport.spawn.";

    private final boolean deletes;

    private SpawnEditCommand(Context ctx,
                             String key,
                             boolean deletes) {
        super(ctx, key);
        this.deletes = deletes;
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
        if (args.length == 0) {
            return List.of();
        }

        return SpawnParams.suggestTokens(
                Arrays.copyOfRange(args, 0, args.length - 1),
                args[args.length - 1],
                deletes ? teleport().configuredSpawnGroups() : List.of()
        );
    }

    @Override
    public void execute(Invocation invocation) {
        CommandSender sender = invocation.sender();

        switch (SpawnParams.parse(invocation.args())) {
            case SpawnParams.Result.Success(SpawnParams params) -> {
                if (deletes) {
                    remove(invocation, params);
                } else {
                    save(invocation, params);
                }
            }
            case SpawnParams.Result.UnknownParam(String token) -> feedback().send(sender,
                    "errors.access.invalid-param", Map.of("param", escapeUserInput(token)));
            case SpawnParams.Result.InvalidValue(String param, String value) -> feedback().send(sender,
                    "errors.access.invalid-param-value",
                    Map.of("param", param, "value", escapeUserInput(value)));
            case SpawnParams.Result.ConflictingParams() ->
                    feedback().send(sender, "errors.access.conflicting-params");
        }
    }

    private void save(Invocation invocation,
                      SpawnParams params) {
        Player player = invocation.player();

        teleport().setSpawn(params.resolveKey(), Positions.of(player.getLocation()), player.getUniqueId());
        completeCooldown(invocation);
        report(player, "set", params, teleport().findSpawn(params.resolveKey()));
    }

    private void remove(Invocation invocation,
                        SpawnParams params) {
        Optional<NamedLocation> stored = teleport().findSpawn(params.resolveKey());

        if (stored.isEmpty() || !teleport().deleteSpawn(stored.get().key())) {
            feedback().send(invocation.sender(), LANG + "errors.not-set");
            return;
        }

        completeCooldown(invocation);
        report(invocation.sender(), "deleted", params, stored);
    }

    private void report(CommandSender sender,
                        String verb,
                        SpawnParams params,
                        Optional<NamedLocation> stored) {
        if (params.firstJoin()) {
            feedback().send(sender, LANG + verb + "-first-join");
        } else if (params.group() != null) {
            String group = stored.flatMap(location -> LocationRepository.groupNameFromSpawnKey(location.key()))
                    .orElse(params.group());
            feedback().send(sender, LANG + verb + "-group", Map.of("group", escapeUserInput(group)));
        } else {
            feedback().send(sender, LANG + verb);
        }
    }

    private TeleportModule teleport() {
        return modules().teleport();
    }
}