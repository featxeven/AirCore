package com.ftxeven.aircore.module.teleport;

import com.ftxeven.aircore.config.MainConfig;
import com.ftxeven.aircore.model.PlayerProfile;
import com.ftxeven.aircore.model.TeleportType;
import com.ftxeven.aircore.module.ModuleContext;
import com.ftxeven.aircore.module.afk.AfkConfig;
import com.ftxeven.aircore.module.afk.AfkModule;
import com.ftxeven.aircore.permission.PermissionTiers;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.service.Denial;
import com.ftxeven.aircore.service.Outcome;
import com.ftxeven.aircore.service.player.BlockService;
import com.ftxeven.aircore.core.util.Cooldowns;
import com.ftxeven.aircore.core.util.Scheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.permissions.Permissible;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

// tpa and tpahere: who asked whom
public final class TeleportRequests {

    public record Request(UUID sender,
                          UUID target,
                          TeleportType type) {

        public UUID traveller() {
            return type == TeleportType.TPAHERE ? target : sender;
        }

        public UUID anchor() {
            return type == TeleportType.TPAHERE ? sender : target;
        }
    }

    private record Pair(UUID sender,
                        UUID target) {}

    private record Pending(Request request,
                           @Nullable ScheduledTask expiry) {}

    private final ModuleContext context;
    private final TeleportConfig config;
    private final Teleporter teleporter;
    private final TeleportMessages messages;
    private final AfkModule afk;

    private final Map<Pair, Pending> pending = new LinkedHashMap<>(); // oldest first, guarded by 'this'
    private final Cooldowns<Pair> cooldowns = new Cooldowns<>();
    private final Cooldowns<UUID> everyoneCooldowns = new Cooldowns<>();

    TeleportRequests(ModuleContext context,
                     Teleporter teleporter,
                     TeleportMessages messages,
                     AfkModule afk) {
        this.context = context;
        this.config = context.configs().teleport();
        this.teleporter = teleporter;
        this.messages = messages;
        this.afk = afk;
    }

    // Sending

    // why 'sender' can't ask 'target' right now
    public Outcome<Void> check(Player sender,
                               Player target) {
        UUID from = sender.getUniqueId();
        UUID to = target.getUniqueId();

        if (from.equals(to)) {
            return Outcome.denied(TeleportMessages.selfRequest());
        }

        if (context.services().blocks().prevents(
                MainConfig.BlockAction.TELEPORT_REQUESTS, to, BlockService.Actor.of(sender))) {
            return Outcome.denied(messages.blockedBy(target));
        }

        if (!sender.hasPermission(Permissions.Bypass.TELEPORT_TOGGLE)
                && !toggled(target, PlayerProfile.Toggles::tp, true)) {
            return Outcome.denied(messages.requestsDisabled(target));
        }

        if (!sender.hasPermission(Permissions.Bypass.TELEPORT_COOLDOWN)) {
            double remaining = cooldowns.remainingSeconds(new Pair(from, to), config.requests().cooldown());

            if (remaining > 0) {
                return Outcome.denied(messages.requestCooldown(target, remaining));
            }
        }

        int limit = limit(target);
        int count = incoming(to).size();

        return limit >= 0 && count >= limit
                ? Outcome.denied(messages.tooManyRequests(target, count, limit))
                : Outcome.success();
    }

    // TPA or TPAHERE
    public Outcome<Void> send(Player sender,
                              Player target,
                              TeleportType type) {
        Outcome<Void> allowed = check(sender, target);

        if (allowed.ok()) {
            ask(sender, target, type, false);
        }

        return allowed;
    }

    public Outcome<Void> checkHereToAll(Player anchor) {
        String permission = Permissions.Command.all("tpahere");

        if (!anchor.hasPermission(permission)) {
            return Outcome.denied(TeleportMessages.noPermission(permission));
        }

        if (!anchor.hasPermission(Permissions.Bypass.TELEPORT_COOLDOWN)) {
            double remaining = everyoneCooldowns.remainingSeconds(anchor.getUniqueId(), config.requests().cooldown());

            if (remaining > 0) {
                return Outcome.denied(messages.everyoneCooldown(remaining));
            }
        }

        return Bukkit.getOnlinePlayers().size() > 1
                ? Outcome.success()
                : Outcome.denied(Denial.NO_PLAYERS_ONLINE);
    }

    public Outcome<Void> sendHereToAll(Player anchor) {
        Outcome<Void> allowed = checkHereToAll(anchor);

        if (!allowed.ok()) {
            return allowed;
        }

        everyoneCooldowns.start(anchor.getUniqueId());

        for (Player target : Bukkit.getOnlinePlayers()) {
            if (check(anchor, target).ok()) {
                ask(anchor, target, TeleportType.TPAHERE, true);
            }
        }

        messages.sentHereToAll(anchor);

        return allowed;
    }

    // Pending requests

    // newest first
    public List<Request> incoming(UUID target) {
        return matching(request -> request.target().equals(target));
    }

    // newest first
    public List<Request> outgoing(UUID sender) {
        return matching(request -> request.sender().equals(sender));
    }

    // removes it: to deny, cancel or accept it
    public synchronized Optional<Request> take(UUID target,
                                               UUID sender) {
        Pending removed = pending.remove(new Pair(sender, target));

        if (removed == null) {
            return Optional.empty();
        }

        if (removed.expiry() != null) {
            removed.expiry().cancel();
        }

        return Optional.of(removed.request());
    }

    public synchronized List<Request> takeIncoming(UUID target) {
        return takeAll(incoming(target));
    }

    public synchronized List<Request> takeOutgoing(UUID sender) {
        return takeAll(outgoing(sender));
    }

    // starts the teleport of a request that was just taken
    public Outcome<Void> accept(Request request) {
        Player traveller = Bukkit.getPlayer(request.traveller());
        Player anchor = Bukkit.getPlayer(request.anchor());

        if (traveller == null) {
            return Outcome.denied(messages.moverOffline(request.traveller()));
        }

        if (anchor == null) {
            return Outcome.denied(messages.anchorOffline(request.anchor()));
        }

        teleporter.teleport(messages.toRequest(
                Teleport.toPlayer(traveller, anchor.getUniqueId(), request.type()),
                traveller,
                anchor));

        return Outcome.success();
    }

    // whether 'sender' confirms before a request goes out
    public boolean confirms(Player sender) {
        return config.requests().requireConfirmation()
                && toggled(sender, PlayerProfile.Toggles::tpConfirm, true);
    }

    public int limit(Permissible target) {
        return (int) PermissionTiers.resolveTier(
                target, Permissions.Bypass.MAX_PENDING, config.requests().maxPending());
    }

    void quit(UUID uuid) {
        if (!config.requests().retainOnLogout()) {
            takeIncoming(uuid);
            takeOutgoing(uuid);
        }
    }

    // Internals

    // 'bulk' keeps the sender's side to the one summary
    private void ask(Player sender,
                     Player target,
                     TeleportType type,
                     boolean bulk) {
        Request request = new Request(sender.getUniqueId(), target.getUniqueId(), type);

        cooldowns.start(new Pair(request.sender(), request.target()));
        store(request);

        if (toggled(target, PlayerProfile.Toggles::tpAutoAccept, false)) {
            messages.autoAccepted(sender, target, bulk);
            take(request.target(), request.sender()).ifPresent(this::accept);
            return;
        }

        messages.requestReceived(target, sender, type, incoming(request.target()).size(), limit(target));

        if (!bulk) {
            messages.requestSent(sender, target, type);
            afk.notifyIfAfk(sender, request.target(), AfkConfig.NotifyAction.TELEPORT_REQUESTS);
        }
    }

    private synchronized void store(Request request) {
        take(request.target(), request.sender()); // a repeat replaces the old one and becomes the newest

        int seconds = config.requests().expireAfter();
        ScheduledTask expiry = seconds > 0
                ? Scheduler.runGlobalLater(() -> expire(request), seconds * 20L)
                : null;

        pending.put(new Pair(request.sender(), request.target()), new Pending(request, expiry));
    }

    private void expire(Request request) {
        if (take(request.target(), request.sender()).isPresent()) {
            messages.expired(request);
        }
    }

    private synchronized List<Request> matching(Predicate<Request> wanted) {
        return pending.values().stream()
                .map(Pending::request)
                .filter(wanted)
                .toList()
                .reversed();
    }

    private List<Request> takeAll(List<Request> requests) {
        requests.forEach(request -> take(request.target(), request.sender()));
        return requests;
    }

    private boolean toggled(Player player,
                            Predicate<PlayerProfile.Toggles> toggle,
                            boolean fallback) {
        return context.services().profiles().peek(player.getUniqueId())
                .map(profile -> toggle.test(profile.toggles()))
                .orElse(fallback);
    }
}