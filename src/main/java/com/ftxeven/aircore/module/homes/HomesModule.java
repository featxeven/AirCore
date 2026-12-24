package com.ftxeven.aircore.module.homes;

import com.ftxeven.aircore.database.cache.HomeCache;
import com.ftxeven.aircore.database.query.HomeFacetCounts;
import com.ftxeven.aircore.database.query.HomeQuery;
import com.ftxeven.aircore.database.query.PageResult;
import com.ftxeven.aircore.model.Home;
import com.ftxeven.aircore.model.Position;
import com.ftxeven.aircore.model.TeleportType;
import com.ftxeven.aircore.module.ModuleContext;
import com.ftxeven.aircore.module.PluginModule;
import com.ftxeven.aircore.module.teleport.Teleport;
import com.ftxeven.aircore.module.teleport.TeleportModule;
import com.ftxeven.aircore.permission.PermissionTiers;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.service.Outcome;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.permissions.Permissible;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

// players' homes: setting, finding, going to and removing them
public final class HomesModule implements PluginModule {

    // 'count' is what the owner has after saving
    public record Saved(Home home,
                        boolean overwritten,
                        int count,
                        int limit) {}

    private final ModuleContext context;
    private final HomesConfig config;
    private final HomeCache homes;
    private final TeleportModule teleport;
    private final HomeMessages messages;

    public HomesModule(ModuleContext context,
                       TeleportModule teleport) {
        this.context = context;
        this.config = context.configs().homes();
        this.homes = context.plugin().cache().homes();
        this.teleport = teleport;
        this.messages = new HomeMessages(context);
    }

    public HomeMessages messages() {
        return messages;
    }

    // Players

    @Override
    public void join(Player player) {
        homes.warm(player.getUniqueId());
    }

    @Override
    public void quit(Player player) {
        homes.release(player.getUniqueId());
    }

    // Reads

    public CompletableFuture<Void> warm(UUID owner) {
        return homes.warm(owner);
    }

    public Optional<Home> find(UUID owner,
                               String name) {
        return homes.find(owner, name);
    }

    // by name, else by its number in the list
    public Optional<Home> resolve(UUID owner,
                                  String nameOrNumber) {
        return find(owner, nameOrNumber).or(() -> numbered(owner, nameOrNumber));
    }

    public List<Home> findAll(UUID owner) {
        return homes.findAll(owner);
    }

    public int count(UUID owner) {
        return homes.count(owner);
    }

    public PageResult<Home> query(HomeQuery query) {
        return homes.query(query);
    }

    public HomeFacetCounts facets(HomeQuery query) {
        return homes.facets(query);
    }

    // Rules

    public int limit(Permissible owner) {
        return (int) PermissionTiers.resolveTier(owner, Permissions.Bypass.LIMIT, config.general().maxHomes());
    }

    public boolean blocksWorld(Permissible who,
                               String world) {
        return !who.hasPermission(Permissions.Bypass.HOME_DISABLED_WORLDS)
                && config.general().disabledWorlds().contains(world);
    }

    // Changes

    // 'requested' is ignored when naming is off, homes are then numbered
    public Outcome<Saved> set(Player player,
                              @Nullable String requested) {
        String world = player.getWorld().getName();

        if (blocksWorld(player, world)) {
            return Outcome.denied(HomeMessages.blockedWorld(world));
        }

        Outcome<String> named = config.naming().enabled()
                ? config.naming().rules().check(
                requested != null ? requested : "",
                player,
                Permissions.Bypass.HOME_BLACKLIST,
                context.services().profanity(),
                HomeMessages.NAME_ERRORS)
                : Outcome.success(nextNumber(player.getUniqueId()));

        return switch (named) {
            case Outcome.Denied<String> denied -> denied.as();
            case Outcome.Ok<String>(String name) -> save(player, name);
        };
    }

    public boolean setFavorite(UUID owner,
                               String name,
                               boolean favorite) {
        return homes.setFavorite(owner, name, favorite);
    }

    public boolean setIcon(UUID owner,
                           String name,
                           @Nullable String icon) {
        return homes.setIcon(owner, name, icon);
    }

    public boolean delete(UUID owner,
                          String name) {
        return homes.delete(owner, name);
    }

    public int deleteAll(UUID owner) {
        return homes.deleteAll(owner);
    }

    // Teleporting

    // someone else's home works too, the messages then name its owner
    public Outcome<Void> teleport(Player player,
                                  Home home,
                                  Runnable onSuccess) {
        String world = home.position().world();

        if (blocksWorld(player, world)) {
            return Outcome.denied(HomeMessages.blockedWorld(world));
        }

        Teleport trip = Teleport.to(player, home.position(), TeleportType.HOME).then(onSuccess);
        teleport.teleport(messages.describe(trip, player, home));

        return Outcome.success();
    }

    // /home with no name. A non-empty list means they have several, and nothing happened yet
    public Outcome<List<Home>> teleportOrList(Player player,
                                              Runnable onSuccess) {
        List<Home> own = findAll(player.getUniqueId());

        if (own.size() > 1) {
            return Outcome.success(own);
        }

        Outcome<Void> sent = own.isEmpty()
                ? teleportToBed(player, onSuccess)
                : teleport(player, own.getFirst(), onSuccess);

        return sent instanceof Outcome.Denied<Void> denied
                ? denied.as()
                : Outcome.success(List.of());
    }

    // Internals

    private Outcome<Void> teleportToBed(Player player,
                                        Runnable onSuccess) {
        Location bed = config.behaviour().teleportToBed() ? player.getRespawnLocation() : null;

        if (bed == null) {
            return Outcome.denied(HomeMessages.noHomes());
        }

        String world = bed.getWorld().getName();

        if (blocksWorld(player, world)) {
            return Outcome.denied(HomeMessages.blockedWorld(world));
        }

        teleport.teleport(messages.describeBed(Teleport.to(player, bed, TeleportType.HOME).then(onSuccess)));

        return Outcome.success();
    }

    private Outcome<Saved> save(Player player,
                                String name) {
        UUID owner = player.getUniqueId();
        Position position = Position.of(player.getLocation());
        Home existing = homes.find(owner, name).orElse(null);
        int count = homes.count(owner);
        int limit = limit(player);

        if (existing != null && !config.behaviour().overwriteOnSet()) {
            return Outcome.denied(HomeMessages.alreadyExists(existing.name()));
        }

        if (existing == null && limit >= 0 && count >= limit) {
            return Outcome.denied(messages.limitReached(count, limit));
        }

        Home home = existing != null
                ? existing.withPosition(position)
                : new Home(owner, name, position, null, false, Instant.now());

        homes.save(home);

        return Outcome.success(new Saved(home, existing != null, existing != null ? count : count + 1, limit));
    }

    private Optional<Home> numbered(UUID owner,
                                    String number) {
        try {
            int index = Integer.parseInt(number) - 1;
            List<Home> all = findAll(owner);

            return index >= 0 && index < all.size() ? Optional.of(all.get(index)) : Optional.empty();
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    // the lowest number not taken
    private String nextNumber(UUID owner) {
        Set<String> taken = homes.findAll(owner).stream()
                .map(Home::name)
                .collect(Collectors.toSet());

        return IntStream.iterate(1, number -> number + 1)
                .mapToObj(String::valueOf)
                .filter(number -> !taken.contains(number))
                .findFirst()
                .orElseThrow();
    }
}