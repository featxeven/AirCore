package com.ftxeven.aircore.module.events;

import com.ftxeven.aircore.core.message.Messenger;
import com.ftxeven.aircore.core.message.Messenger.Message;
import com.ftxeven.aircore.module.ModuleContext;
import com.ftxeven.aircore.util.ItemDisplay;
import org.bukkit.Material;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.Map;

// which line of lang.yml fits how a player died
final class DeathMessages {

    private final ModuleContext context;

    DeathMessages(ModuleContext context) {
        this.context = context;
    }

    void broadcast(Player player) {
        Map<String, String> placeholders = context.named("player", player);
        String key = key(player.getLastDamageCause(), placeholders);

        context.messenger().broadcast(
                Message.of(context.configs().lang().get("death." + key), placeholders).about(player),
                Messenger.EVERYONE);
    }

    // the key under 'death.', filling in what its message names
    private String key(@Nullable EntityDamageEvent damage,
                       Map<String, String> placeholders) {
        if (damage == null) {
            return "generic";
        }

        Entity damager = damage instanceof EntityDamageByEntityEvent hit ? hit.getDamager() : null;

        return switch (damage.getCause()) {
            case ENTITY_ATTACK, ENTITY_SWEEP_ATTACK ->
                    damager != null ? killedBy(damager, placeholders) : "generic";
            case PROJECTILE ->
                    damager instanceof Projectile projectile ? shotBy(projectile, placeholders) : "generic";
            case THORNS -> damager != null ? thorns(damager, placeholders) : "generic";
            case FALLING_BLOCK -> damager instanceof FallingBlock block
                    && block.getBlockData().getMaterial() == Material.POINTED_DRIPSTONE
                    ? "environmental.stalactite"
                    : "environmental.falling-block";
            case BLOCK_EXPLOSION, ENTITY_EXPLOSION ->
                    damager instanceof EnderCrystal ? "explosions.crystal" : "explosions.generic";
            case SUICIDE -> "special.suicide";
            case FIRE, FIRE_TICK -> "environmental.fire";
            case WITHER -> "environmental.withering";
            case FALL, VOID, LAVA, DROWNING, LIGHTNING, SUFFOCATION, STARVATION, POISON, MAGIC, CONTACT,
                 DRAGON_BREATH, FREEZE, HOT_FLOOR, DRYOUT, SONIC_BOOM, FLY_INTO_WALL, CRAMMING, WORLD_BORDER ->
                    "environmental." + damage.getCause().name().toLowerCase(Locale.ROOT).replace('_', '-');
            default -> "generic";
        };
    }

    private String killedBy(Entity killer,
                            Map<String, String> placeholders) {
        if (!(killer instanceof Player player)) {
            placeholders.put("mob", name("mobs", killer));
            return "by-mob";
        }

        context.services().names().cached(player).writeTo(placeholders, "killer");
        ItemStack weapon = weapon(player);

        if (weapon != null) {
            ItemDisplay.formatInto(placeholders, "item", weapon, context.configs().lang());
        } else {
            String unarmed = context.line("death.entities.unarmed");
            placeholders.put("item", unarmed);
            placeholders.put("item_no_tooltip", unarmed);
        }

        return "by-player";
    }

    private String shotBy(Projectile projectile,
                          Map<String, String> placeholders) {
        if (projectile.getShooter() instanceof LivingEntity shooter) {
            return killedBy(shooter, placeholders);
        }

        placeholders.put("projectile", name("projectiles", projectile));
        return "by-projectile";
    }

    private String thorns(Entity wearer,
                          Map<String, String> placeholders) {
        if (wearer instanceof Player player) {
            context.services().names().cached(player).writeTo(placeholders, "target");
        } else {
            placeholders.put("target", name("mobs", wearer));
        }

        return "environmental.thorns";
    }

    private String name(String group,
                        Entity entity) {
        return context.line("death.entities." + group + "." + entity.getType().getKey().getKey());
    }

    private static @Nullable ItemStack weapon(Player player) {
        ItemStack main = player.getInventory().getItemInMainHand();
        ItemStack held = main.getType().isAir() ? player.getInventory().getItemInOffHand() : main;

        return held.getType().isAir() ? null : held;
    }
}