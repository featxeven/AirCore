package com.ftxeven.aircore.module.teleport;

import com.ftxeven.aircore.database.cache.LocationCache;
import com.ftxeven.aircore.database.repository.LocationRepository;
import com.ftxeven.aircore.model.NamedLocation;
import com.ftxeven.aircore.model.PlayerProfile;
import com.ftxeven.aircore.model.Position;
import com.ftxeven.aircore.model.TeleportType;
import com.ftxeven.aircore.module.ModuleContext;
import com.ftxeven.aircore.module.PluginModule;
import com.ftxeven.aircore.module.afk.AfkModule;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.service.Outcome;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.permissions.Permissible;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

// teleporting, /back, warps and spawns
public final class TeleportModule implements PluginModule, Listener {

    // 'group' is null for the default spawn
    public record Spawn(@Nullable String group,
                        Position position) {}

    private final ModuleContext context;
    private final TeleportConfig config;
    private final TeleportMessages messages;
    private final Teleporter teleporter;
    private final TeleportRequests requests;
    private final Places warps;
    private final Places spawns;

    public TeleportModule(ModuleContext context,
                          AfkModule afk) {
        this.context = context;
        this.config = context.configs().teleport();
        this.messages = new TeleportMessages(context);
        this.teleporter = new Teleporter(context, messages);
        this.requests = new TeleportRequests(context, teleporter, messages, afk);

        LocationCache locations = context.plugin().cache().locations();
        this.warps = new Places(locations, LocationRepository.Category.WARP);
        this.spawns = new Places(locations, LocationRepository.Category.SPAWN);
    }

    public TeleportMessages messages() {
        return messages;
    }

    public TeleportRequests requests() {
        return requests;
    }

    public Places warps() {
        return warps;
    }

    public Places spawns() {
        return spawns;
    }

    // Teleporting

    // after the countdown
    public void teleport(Teleport teleport) {
        teleporter.teleport(teleport);
    }

    // without a countdown
    public void teleportNow(Teleport teleport) {
        teleporter.teleportNow(teleport);
    }

    // Back

    public Optional<Position> lastLocation(UUID uuid) {
        return teleporter.lastLocation(uuid);
    }

    public boolean canBack(Player player) {
        return lastLocation(player.getUniqueId())
                .map(position -> position.toLocation() != null)
                .orElse(false);
    }

    // 'onSuccess' runs once they are there
    public Outcome<Void> back(Player player,
                              Runnable onSuccess) {
        UUID uuid = player.getUniqueId();
        Position position = lastLocation(uuid).orElse(null);

        if (position == null) {
            return Outcome.denied(TeleportMessages.noBackLocation());
        }

        teleport(messages.toBack(Teleport.to(player, position, TeleportType.BACK))
                .then(() -> {
                    teleporter.forget(uuid, position);
                    onSuccess.run();
                }));

        return Outcome.success();
    }

    public int backCount(UUID uuid) {
        return teleporter.historySize(uuid);
    }

    // Warps

    // why 'sender' can't use 'warp'
    public Outcome<Void> checkWarp(Permissible sender,
                                   NamedLocation warp) {
        if (!Permissions.Access.hasWarp(sender, warp.key())) {
            return Outcome.denied(TeleportMessages.warpNoPermission(warp));
        }

        String world = warp.position().world();

        return config.warpDisabledWorlds().contains(world)
                && !sender.hasPermission(Permissions.Bypass.teleportDisabledWorlds("warp"))
                ? Outcome.denied(TeleportMessages.warpBlockedWorld(world))
                : Outcome.success();
    }

    // 'onSuccess' runs once they are there
    public Outcome<Void> warp(Player player,
                              NamedLocation warp,
                              Runnable onSuccess) {
        Outcome<Void> allowed = checkWarp(player, warp);

        if (allowed.ok()) {
            teleport(messages.toWarp(Teleport.to(player, warp.position(), TeleportType.WARP), warp)
                    .then(onSuccess));
        }

        return allowed;
    }

    public List<String> accessibleWarps(Permissible sender) {
        return warps.names().stream()
                .filter(name -> Permissions.Access.hasWarp(sender, name))
                .toList();
    }

    // Spawns

    // the spawn of the player's group, else the default one
    public Optional<Spawn> spawnFor(Player player) {
        Optional<Spawn> own = Optional.ofNullable(context.groups().primaryGroup(player))
                .flatMap(group -> spawns.find(LocationRepository.spawnGroup(group))
                        .map(found -> new Spawn(group, found.position())));

        return own.or(() -> defaultSpawn()
                .map(found -> new Spawn(null, found.position())));
    }

    // /spawn
    public Outcome<Void> spawn(Player player) {
        Spawn spawn = spawnFor(player).orElse(null);

        if (spawn == null) {
            return Outcome.denied(TeleportMessages.spawnNotSet());
        }

        teleport(messages.toSpawn(Teleport.to(player, spawn.position(), TeleportType.SPAWN), spawn.group()));

        return Outcome.success();
    }

    public List<String> spawnGroups() {
        return spawns.all().stream()
                .flatMap(location -> LocationRepository.groupNameFromSpawnKey(location.key()).stream())
                .toList();
    }

    // Players

    @Override
    public void ready(Player player,
                      PlayerProfile profile,
                      boolean firstJoin) {
        Optional<NamedLocation> spawn = firstJoin
                ? spawns.find(LocationRepository.SPAWN_FIRST_JOIN).or(this::defaultSpawn)
                : config.spawn().onJoin() ? defaultSpawn() : Optional.empty();

        spawn.ifPresent(found -> teleportNow(Teleport.to(player, found.position(), TeleportType.SPAWN)));
    }

    @Override
    public void quit(Player player) {
        requests.quit(player.getUniqueId());
        teleporter.quit(player.getUniqueId());
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        TeleportConfig.Back back = config.back();

        if (back.saveOnDeath()
                && teleporter.remember(player)
                && back.notifyOnDeath()
                && player.hasPermission(Permissions.Command.of("back"))) {
            messages.deathHint(player);
        }
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent event) {
        TeleportConfig.Respawn respawn = config.respawn();

        if (!config.spawn().onDeath()
                || event.isBedSpawn() && respawn.preferBed()
                || event.isAnchorSpawn() && respawn.preferAnchor()) {
            return;
        }

        defaultSpawn()
                .map(spawn -> spawn.position().toLocation())
                .ifPresent(event::setRespawnLocation);
    }

    // early, so a blocked hit doesn't break a countdown
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player && teleporter.immune(player.getUniqueId())) {
            event.setCancelled(true);
        }
    }

    // Internals

    private Optional<NamedLocation> defaultSpawn() {
        return spawns.find(LocationRepository.SPAWN_DEFAULT);
    }
}