package com.ftxeven.aircore.command.player.utilities;

import com.ftxeven.aircore.config.MainConfig.RestrictedFeature;
import com.ftxeven.aircore.model.PlayerProfile;
import com.ftxeven.aircore.service.player.ProfileService;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public final class SpeedCommand extends SettingCommand {

    private static final String LANG = "utilities.speed";
    private static final int MIN_LEVEL = 1;
    private static final int MAX_LEVEL = 10;
    private static final float WALK_SPEED = 0.2f;
    private static final float FLY_SPEED = 0.1f;

    private enum Kind {
        WALK,
        FLY,
        BOTH
    }

    public SpeedCommand(Context ctx) {
        super(ctx, "speed");
    }

    @Override
    public Arity arity(CommandSender sender,
                       String[] args) {
        boolean kindTyped = args.length > 1 && spec().action(args[1]).isPresent();
        return arityWithTarget(sender, kindTyped ? 2 : 1);
    }

    @Override
    protected Optional<Change> read(Invocation invocation) {
        int level = level(invocation.args()[0]);

        if (level < MIN_LEVEL || level > MAX_LEVEL) {
            feedback().send(invocation.sender(), LANG + ".errors.range",
                    Map.of("min", String.valueOf(MIN_LEVEL), "max", String.valueOf(MAX_LEVEL)));
            return Optional.empty();
        }

        Kind requested = Optional.ofNullable(invocation.arg(1))
                .flatMap(spec()::action)
                .map(action -> action.equals("fly") ? Kind.FLY : Kind.WALK)
                .orElse(null);
        Kind shown = requested == null ? Kind.BOTH : requested;

        return Optional.of(new Change(
                invocation.arg(requested == null ? 1 : 2),
                LANG,
                RestrictedFeature.SPEED,
                LANG + ".errors.same",
                placeholders(level, shown),
                (uuid, online, stored) -> edit(level, requested, uuid, online, stored),
                uuid -> commit(uuid, null, shown, level)
        ));
    }

    private Edit edit(int level,
                      @Nullable Kind requested,
                      UUID uuid,
                      @Nullable Player online,
                      @Nullable PlayerProfile stored) {
        // unless one was typed: whichever they are using, or both when they aren't on
        Kind kind = requested != null ? requested
                : online == null ? Kind.BOTH
                  : online.isFlying() ? Kind.FLY : Kind.WALK;
        float walk = online != null ? online.getWalkSpeed() : stored != null ? stored.walkSpeed() : Float.NaN;
        float fly = online != null ? online.getFlySpeed() : stored != null ? stored.flySpeed() : Float.NaN;
        boolean changes = kind != Kind.FLY && walk != speed(level, WALK_SPEED)
                || kind != Kind.WALK && fly != speed(level, FLY_SPEED);

        return new Edit(changes, () -> commit(uuid, online, kind, level), placeholders(level, kind));
    }

    private boolean commit(UUID uuid,
                           @Nullable Player online,
                           Kind kind,
                           int level) {
        if (kind != Kind.FLY) {
            float walk = speed(level, WALK_SPEED);

            if (online != null) {
                online.setWalkSpeed(walk);
            }

            services().profiles().set(uuid, ProfileService.Setting.WALK_SPEED, walk);
        }

        if (kind != Kind.WALK) {
            float fly = speed(level, FLY_SPEED);

            if (online != null) {
                online.setFlySpeed(fly);
            }

            services().profiles().set(uuid, ProfileService.Setting.FLY_SPEED, fly);
        }

        return true;
    }

    private Map<String, String> placeholders(int level,
                                             Kind kind) {
        return Map.of(
                "speed", String.valueOf(level),
                "type", feedback().text(LANG + ".values." + kind.name().toLowerCase(Locale.ROOT))
        );
    }

    // level 1 is the vanilla speed, level 10 the maximum
    private static float speed(int level,
                               float base) {
        return base + (level - MIN_LEVEL) * (1.0f - base) / (MAX_LEVEL - MIN_LEVEL);
    }

    private static int level(String raw) {
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}