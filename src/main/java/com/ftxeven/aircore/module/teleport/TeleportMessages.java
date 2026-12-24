package com.ftxeven.aircore.module.teleport;

import com.ftxeven.aircore.database.repository.LocationRepository;
import com.ftxeven.aircore.model.NamedLocation;
import com.ftxeven.aircore.model.Position;
import com.ftxeven.aircore.model.TeleportType;
import com.ftxeven.aircore.module.ModuleContext;
import com.ftxeven.aircore.permission.PermissionTiers;
import com.ftxeven.aircore.service.Denial;
import com.ftxeven.aircore.core.message.MiniText;
import com.ftxeven.aircore.util.TimeFormatter;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

// everything said about teleporting
public final class TeleportMessages {

    // a teleport someone else puts a player through. A new one is a single constant here
    public enum Move {
        HERE("player", "teleport.tp.other.to-self", "teleport.tp.all", "teleport.tp.by.to-self"),
        TO_PLAYER("player", "teleport.tp.other.to-player", null, "teleport.tp.by.to-player"),
        POSITION("target", "teleport.tppos.other", "teleport.tppos.all", "teleport.tppos.by"),
        WARP("target", "teleport.warps.teleported.other", "teleport.warps.teleported.all",
                "teleport.warps.teleported.by"),
        SPAWN("target", "teleport.spawn.teleported.other", "teleport.spawn.teleported.all",
                "teleport.spawn.teleported.by");

        private final String movedAs; // what the actor's message calls the moved player
        private final String one;
        private final @Nullable String all;
        private final String by;

        Move(String movedAs,
             String one,
             @Nullable String all,
             String by) {
            this.movedAs = movedAs;
            this.one = one;
            this.all = all;
            this.by = by;
        }
    }

    // what someone does with a request
    public enum Answer {
        ACCEPTED, DENIED, CANCELLED;

        private String key(String side) {
            return "teleport.tpa." + name().toLowerCase(Locale.ROOT) + "." + side;
        }
    }

    private final ModuleContext context;

    TeleportMessages(ModuleContext context) {
        this.context = context;
    }

    // Placeholders

    // %name%
    public static Map<String, String> details(NamedLocation warp) {
        return Map.of("name", safe(warp.key()));
    }

    // %world%, %x%, %y%, %z%
    public static Map<String, String> details(Position position) {
        Map<String, String> placeholders = new LinkedHashMap<>();
        position.writeTo(placeholders);

        return placeholders;
    }

    // %target% and %target_realname%
    public Map<String, String> destination(Player target) {
        return context.named("target", target);
    }

    // What a trip says to its mover

    public Teleport toPlayer(Teleport teleport,
                             Player target) {
        return teleport.with(destination(target))
                .messages("teleport.tp.self", "teleport.tp.cancelled");
    }

    public Teleport toPosition(Teleport teleport,
                               Position position) {
        return teleport.with(details(position))
                .messages("teleport.tppos.self", "teleport.tppos.cancelled");
    }

    // an offline player's last known location
    public Teleport toLastKnown(Teleport teleport,
                                UUID target) {
        return teleport.with(context.named("target", target))
                .messages("teleport.tpoffline.success", "teleport.tpoffline.cancelled");
    }

    Teleport toBack(Teleport teleport) {
        return teleport.messages("teleport.back.success", "teleport.back.cancelled");
    }

    Teleport toWarp(Teleport teleport,
                    NamedLocation warp) {
        return teleport.with(details(warp))
                .messages("teleport.warps.teleported.self", "teleport.warps.cancelled");
    }

    // 'group' is null for the default spawn
    Teleport toSpawn(Teleport teleport,
                     @Nullable String group) {
        if (group != null) {
            teleport.with("group", group);
        }

        return teleport.messages(
                group != null ? "teleport.spawn.teleported.group" : "teleport.spawn.teleported.self",
                "teleport.spawn.cancelled");
    }

    // the anchor hears how it ended, the traveller's name read while they are surely here
    Teleport toRequest(Teleport teleport,
                       Player traveller,
                       Player anchor) {
        Map<String, String> mover = context.named("player", traveller);

        return teleport.with(destination(anchor))
                .messages("teleport.tpa.teleported.self", "teleport.tpa.teleported.cancelled")
                .then(() -> context.send(anchor, "teleport.tpa.teleported.other", mover))
                .onQuit(() -> context.send(anchor, "teleport.tpa.errors.mover-offline", mover));
    }

    // Moving others

    // tells whoever did it, and the player it was done to
    public void moved(CommandSender by,
                      Player player,
                      Move move,
                      Map<String, String> details) {
        Map<String, String> placeholders = context.named(move.movedAs, player);
        placeholders.putAll(details);

        context.send(by, move.one, placeholders);
        movedBy(by, player, move, details);
    }

    // only the moved player's side, for moving everyone
    public void movedBy(CommandSender by,
                        Player player,
                        Move move,
                        Map<String, String> details) {
        tell(by, player.getUniqueId(), move.by, details);
    }

    public void movedAll(CommandSender by,
                         Move move,
                         Map<String, String> details) {
        if (move.all != null) {
            context.send(by, move.all, details);
        }
    }

    // Countdown and back

    void countdown(Player mover,
                   int secondsLeft) {
        context.send(mover, "teleport.countdown", Map.of("time", context.duration(secondsLeft)));
    }

    void deathHint(Player player) {
        context.send(player, "teleport.back.death-hint", Map.of());
    }

    // Requests

    void requestSent(Player sender,
                     Player target,
                     TeleportType type) {
        Map<String, String> placeholders = context.named("target", target);
        placeholders.put("expires", expires());

        context.send(sender, here(type) ? "teleport.tpa.here-sent-to" : "teleport.tpa.sent-to", placeholders);
    }

    void requestReceived(Player target,
                         Player sender,
                         TeleportType type,
                         int count,
                         int limit) {
        Map<String, String> placeholders = context.named("player", sender);
        placeholders.put("count", String.valueOf(count));
        placeholders.put("limit", PermissionTiers.display(limit, context.configs().lang()));
        placeholders.put("expires", expires());

        context.send(target,
                here(type) ? "teleport.tpa.here-received-from" : "teleport.tpa.received-from",
                placeholders);
    }

    // 'bulk' keeps the sender's side quiet
    void autoAccepted(Player sender,
                      Player target,
                      boolean bulk) {
        context.send(target, "teleport.tpa.auto-accepted.to-you", context.named("player", sender));

        if (!bulk) {
            context.send(sender, "teleport.tpa.auto-accepted.by-target", context.named("player", target));
        }
    }

    void sentHereToAll(Player anchor) {
        context.send(anchor, "teleport.tpa.here-sent-all", Map.of());
    }

    void expired(TeleportRequests.Request request) {
        Player sender = Bukkit.getPlayer(request.sender());
        Player target = Bukkit.getPlayer(request.target());

        if (sender != null) {
            context.send(sender, "teleport.tpa.expired.outgoing", context.named("target", request.target()));
        }

        if (target != null) {
            context.send(target, "teleport.tpa.expired.incoming", context.named("player", request.sender()));
        }
    }

    // tells both sides
    public void answered(Player by,
                         UUID other,
                         Answer answer) {
        context.send(by, answer.key("by-you"),
                context.named(answer == Answer.CANCELLED ? "target" : "player", other));
        tell(by, other, answer.key("by-them"), Map.of());
    }

    public void answeredAll(Player by,
                            List<TeleportRequests.Request> requests,
                            Answer answer) {
        context.send(by, answer.key("all"), Map.of());

        requests.forEach(request -> tell(
                by,
                request.sender().equals(by.getUniqueId()) ? request.target() : request.sender(),
                answer.key("by-them"),
                Map.of()));
    }

    // Confirmation prompts, for when the GUI is disabled. A null target is everyone (tpahere only)

    public void confirm(Player sender,
                        @Nullable UUID target,
                        TeleportType type) {
        Map<String, String> placeholders = target != null
                ? context.named("player", target)
                : new LinkedHashMap<>();
        placeholders.put("timeout",
                context.duration(context.configs().teleport().requests().confirmationTimeout()));

        context.send(sender, confirmation(type, "request", target), placeholders);
    }

    public void confirmExpired(Player sender,
                               @Nullable UUID target,
                               TeleportType type) {
        context.send(sender, confirmation(type, "expired", target),
                target != null ? context.named("player", target) : Map.of());
    }

    // Warps

    public void warpCreated(CommandSender to,
                            String name) {
        context.send(to, "teleport.warps.created", Map.of("name", safe(name)));
    }

    public void warpDeleted(CommandSender to,
                            String name) {
        context.send(to, "teleport.warps.deleted", Map.of("name", safe(name)));
    }

    public void warpList(CommandSender viewer,
                         List<String> names) {
        List<String> entries = names.stream()
                .map(name -> context.line("teleport.warps.list.entry").replace("%name%", safe(name)))
                .toList();

        context.sendList(viewer, "teleport.warps.list", "warps", entries, Map.of());
    }

    // Spawns, 'key' being the one LocationRepository stores it under

    public void spawnSet(CommandSender to,
                         String key) {
        spawnChanged(to, "teleport.spawn.set", key);
    }

    public void spawnDeleted(CommandSender to,
                             String key) {
        spawnChanged(to, "teleport.spawn.deleted", key);
    }

    // Refusals

    public static Denial noBackLocation() {
        return new Denial("teleport.back.errors.no-location");
    }

    public static Denial warpNotFound(String name) {
        return new Denial("teleport.warps.errors.not-found", Map.of("name", safe(name)));
    }

    public static Denial warpExists(String name) {
        return new Denial("teleport.warps.errors.already-exists", Map.of("name", safe(name)));
    }

    public static Denial spawnNotSet() {
        return new Denial("teleport.spawn.errors.not-set");
    }

    public static Denial invalidCoordinates() {
        return new Denial("teleport.tppos.errors.invalid-coords");
    }

    public Denial noLastKnown(UUID target) {
        return new Denial("teleport.tpoffline.errors.no-location", context.named("target", target));
    }

    public static Denial noRequests() {
        return new Denial("teleport.tpa.errors.no-requests");
    }

    public Denial noRequestFrom(UUID sender) {
        return new Denial("teleport.tpa.errors.no-request-from", context.named("player", sender));
    }

    public Denial noRequestTo(UUID target) {
        return new Denial("teleport.tpa.errors.no-request-to", context.named("target", target));
    }

    static Denial warpNoPermission(NamedLocation warp) {
        return new Denial("teleport.warps.errors.no-permission", details(warp));
    }

    static Denial warpBlockedWorld(String world) {
        return new Denial("teleport.warps.errors.blocked-world", Map.of("world", world));
    }

    static Denial worldNotFound(String world) {
        return new Denial("errors.general.world-not-found", Map.of("world", world));
    }

    static Denial blockedWorld(String world) {
        return new Denial("teleport.errors.blocked-world", Map.of("world", world));
    }

    static Denial unsafeDestination() {
        return new Denial("teleport.errors.unsafe-destination");
    }

    // %target% comes from the trip itself
    static Denial destinationOffline() {
        return new Denial("teleport.errors.destination-offline");
    }

    static Denial selfRequest() {
        return new Denial("teleport.tpa.errors.self");
    }

    static Denial noPermission(String permission) {
        return new Denial("errors.access.no-permission", Map.of("permission", permission));
    }

    Denial anchorOffline(UUID anchor) {
        return new Denial("teleport.errors.destination-offline", context.named("target", anchor));
    }

    Denial moverOffline(UUID mover) {
        return new Denial("teleport.tpa.errors.mover-offline", context.named("player", mover));
    }

    Denial blockedBy(Player target) {
        return new Denial("utilities.block.errors.blocked-by", context.named("player", target));
    }

    Denial requestsDisabled(Player target) {
        return new Denial("teleport.tpa.errors.disabled", context.named("target", target));
    }

    Denial requestCooldown(Player target,
                           double seconds) {
        Map<String, String> placeholders = context.named("target", target);
        placeholders.put("timeout", context.duration(seconds));

        return new Denial("teleport.tpa.errors.cooldown", placeholders);
    }

    Denial everyoneCooldown(double seconds) {
        return new Denial("teleport.tpa.errors.cooldown-all",
                Map.of("timeout", context.duration(Math.ceil(seconds))));
    }

    Denial tooManyRequests(Player target,
                           int count,
                           int limit) {
        Map<String, String> placeholders = context.named("target", target);
        placeholders.put("count", String.valueOf(count));
        placeholders.put("limit", String.valueOf(limit));

        return new Denial("teleport.tpa.errors.max-pending", placeholders);
    }

    // Internals

    // %player% is filled in with 'by'
    private void tell(CommandSender by,
                      UUID target,
                      String langKey,
                      Map<String, String> placeholders) {
        context.feedback().notifyTarget(by, target, context.configs().lang().get(langKey), placeholders);
    }

    // '<base>', '<base>-first-join' or '<base>-group'
    private void spawnChanged(CommandSender to,
                              String base,
                              String key) {
        if (key.equals(LocationRepository.SPAWN_FIRST_JOIN)) {
            context.send(to, base + "-first-join", Map.of());
            return;
        }

        LocationRepository.groupNameFromSpawnKey(key).ifPresentOrElse(
                group -> context.send(to, base + "-group", Map.of("group", group)),
                () -> context.send(to, base, Map.of()));
    }

    private String expires() {
        return TimeFormatter.expiresIn(
                context.configs().teleport().requests().expireAfter(),
                context.configs().main().formatting(),
                context.configs().lang());
    }

    private static String confirmation(TeleportType type,
                                       String step,
                                       @Nullable UUID target) {
        return "teleport.tpa.confirmation." + (here(type) ? "here." : "to.") + step + (target == null ? "-all" : "");
    }

    private static boolean here(TeleportType type) {
        return type == TeleportType.TPAHERE;
    }

    private static String safe(String name) {
        return MiniText.mini().escapeTags(name);
    }
}