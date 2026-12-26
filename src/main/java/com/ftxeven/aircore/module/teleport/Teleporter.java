package com.ftxeven.aircore.module.teleport;

import com.ftxeven.aircore.model.Position;
import com.ftxeven.aircore.model.TeleportType;
import com.ftxeven.aircore.module.Countdowns;
import com.ftxeven.aircore.module.ModuleContext;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.service.Outcome;
import com.ftxeven.aircore.core.util.Cooldowns;
import com.ftxeven.aircore.core.util.Scheduler;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

// moves players: countdown, safe landing, then the move itself. Every teleport goes through here
final class Teleporter {

    private final ModuleContext context;
    private final TeleportConfig config;
    private final TeleportMessages messages;
    private final Map<UUID, List<Position>> history = new ConcurrentHashMap<>(); // /back, newest last
    private final Cooldowns<UUID> immunity = new Cooldowns<>();

    Teleporter(ModuleContext context,
               TeleportMessages messages) {
        this.context = context;
        this.config = context.configs().teleport();
        this.messages = messages;
    }

    // Teleporting

    void teleport(Teleport teleport) {
        locate(teleport, destination -> Scheduler.runEntity(teleport.mover, () -> countdown(teleport)));
    }

    void teleportNow(Teleport teleport) {
        locate(teleport, destination -> SafeLanding.find(destination, config.general(), teleport.type)
                .thenAccept(landing -> landing.ifPresentOrElse(
                        spot -> Scheduler.runEntity(teleport.mover, () -> move(teleport, spot)),
                        () -> refuse(teleport, Outcome.denied(TeleportMessages.unsafeDestination())))));
    }

    // Back

    // false where /back isn't saved
    boolean remember(Player player) {
        if (!player.hasPermission(Permissions.Bypass.teleportDisabledWorlds("back"))
                && config.back().disabledWorlds().contains(player.getWorld().getName())) {
            return false;
        }

        int max = Math.max(1, config.back().maxHistory());

        history.merge(player.getUniqueId(), List.of(Position.of(player.getLocation())), (old, added) -> {
            List<Position> next = new ArrayList<>(old);
            next.addAll(added);

            return List.copyOf(next.subList(Math.max(0, next.size() - max), next.size()));
        });

        return true;
    }

    Optional<Position> lastLocation(UUID uuid) {
        return Optional.ofNullable(history.get(uuid)).map(List::getLast);
    }

    void forget(UUID uuid,
                Position position) {
        history.computeIfPresent(uuid, (ignored, positions) -> {
            List<Position> next = new ArrayList<>(positions);
            int index = next.lastIndexOf(position);

            if (index >= 0) {
                next.remove(index);
            }

            return next.isEmpty() ? null : List.copyOf(next);
        });
    }

    int historySize(UUID uuid) {
        return history.getOrDefault(uuid, List.of()).size();
    }

    // Players

    boolean immune(UUID uuid) {
        int seconds = config.immunitySeconds();

        return seconds > 0 && immunity.remainingSeconds(uuid, seconds) > 0;
    }

    void quit(UUID uuid) {
        immunity.clear(uuid);
        history.remove(uuid);
    }

    // Internals

    // hands on where it leads, or tells the initiator why it can't happen
    private void locate(Teleport teleport,
                        Consumer<Location> next) {
        teleport.destination.get().thenAccept(found -> {
            if (!(found instanceof Outcome.Ok<Location>(Location destination))) {
                refuse(teleport, found);
            } else if (blocks(teleport, destination.getWorld())) {
                refuse(teleport, Outcome.denied(TeleportMessages.blockedWorld(destination.getWorld().getName())));
            } else {
                next.accept(destination);
            }
        });
    }

    private void countdown(Teleport teleport) {
        Player mover = teleport.mover;
        TeleportConfig.Countdown settings = config.countdown();
        boolean skip = config.general().exempts(teleport.type)
                || mover.hasPermission(Permissions.Bypass.COUNTDOWN)
                || teleport.initiator.hasPermission(Permissions.Bypass.COUNTDOWN);
        int seconds = skip ? 0 : settings.seconds(mover.getWorld().getName(), teleport.type);

        context.countdowns().start(mover, seconds, settings.repeatMessage(), settings.cancelOn(), new Countdowns.Task() {
            @Override
            public void tick(int secondsLeft) {
                messages.countdown(mover, secondsLeft);
            }

            @Override
            public void cancelled(Countdowns.Reason reason) {
                if (reason == Countdowns.Reason.QUIT) {
                    teleport.onQuit.run();
                } else if (reason != Countdowns.Reason.REPLACED) {
                    say(mover, teleport.cancelledKey, teleport.placeholders);
                }
            }

            @Override
            public void complete() {
                teleportNow(teleport);
            }
        });
    }

    // on the mover's thread
    // on the mover's thread
    private void move(Teleport teleport,
                      Location landing) {
        Player mover = teleport.mover;

        if (config.back().saveOnTeleport() && teleport.type != TeleportType.BACK) {
            remember(mover);
        }

        immunity.start(mover.getUniqueId());

        mover.teleportAsync(landing, PlayerTeleportEvent.TeleportCause.PLUGIN).thenAccept(moved -> {
            if (moved) {
                Scheduler.runEntity(mover, () -> {
                    say(mover, teleport.successKey, teleport.placeholders);
                    teleport.onSuccess.run();
                });
            }
        });
    }

    private boolean blocks(Teleport teleport,
                           World world) {
        String bypass = Permissions.Bypass.teleportDisabledWorlds("general");

        return !config.general().exempts(teleport.type)
                && !teleport.mover.hasPermission(bypass)
                && !teleport.initiator.hasPermission(bypass)
                && config.general().disabledWorlds().contains(world.getName());
    }

    private void refuse(Teleport teleport,
                        Outcome<?> why) {
        context.services().notices().report(teleport.initiator, why, teleport.placeholders);
    }

    // nothing is sent for a null key
    private void say(Player player,
                     @Nullable String langKey,
                     Map<String, String> placeholders) {
        if (langKey != null) {
            context.send(player, langKey, placeholders);
        }
    }
}