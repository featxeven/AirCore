package com.ftxeven.aircore.module.kits;

import com.ftxeven.aircore.database.cache.CacheManager;
import com.ftxeven.aircore.database.repository.CooldownRepository;
import com.ftxeven.aircore.model.Cooldown;
import com.ftxeven.aircore.model.CooldownScope;
import com.ftxeven.aircore.model.Kit;
import com.ftxeven.aircore.model.PlayerProfile;
import com.ftxeven.aircore.module.ModuleContext;
import com.ftxeven.aircore.module.PluginModule;
import com.ftxeven.aircore.permission.PermissionTiers;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.service.Outcome;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.permissions.Permissible;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.UUID;
import java.util.function.Predicate;

// kits: who may claim one and when, and what they are made of
public final class KitsModule implements PluginModule, Listener {

    // what a create or edit sets, null keeping the default or current value
    public record Overrides(@Nullable Integer cooldownSeconds,
                            @Nullable Boolean oneTime,
                            @Nullable Boolean dropOnFullInventory,
                            @Nullable Boolean exactSlots,
                            @Nullable Boolean requiresPermission) {}

    private final ModuleContext context;
    private final KitsConfig config;
    private final CacheManager cache;
    private final KitDelivery delivery;
    private final KitMessages messages;

    public KitsModule(ModuleContext context) {
        this.context = context;
        this.config = context.configs().kits();
        this.cache = context.plugin().cache();
        this.delivery = new KitDelivery(context);
        this.messages = new KitMessages(context);
    }

    public KitMessages messages() {
        return messages;
    }

    // Reads

    public Optional<Kit> find(String name) {
        return cache.kits().find(name);
    }

    public List<Kit> findAll() {
        return cache.kits().findAll();
    }

    public List<Kit> accessible(Permissible who) {
        return findAll().stream()
                .filter(kit -> canAccess(who, kit))
                .toList();
    }

    public boolean canAccess(Permissible who,
                             Kit kit) {
        return !kit.requiresPermission() || Permissions.Access.hasKit(who, kit.name());
    }

    // Claiming, on the player's thread

    // why 'player' can't claim 'kit' right now
    public Outcome<Void> check(Player player,
                               Kit kit) {
        if (!canAccess(player, kit)) {
            return Outcome.denied(KitMessages.noPermission(kit));
        }

        if (blocksWorld(player)) {
            return Outcome.denied(KitMessages.blockedWorld(player.getWorld().getName()));
        }

        Optional<Cooldown> claim = activeClaim(player, kit);

        if (claim.isPresent()) {
            return Outcome.denied(kit.oneTime()
                    ? KitMessages.oneTime(kit)
                    : messages.onCooldown(kit, claim.get().expiresAt()));
        }

        int missing = delivery.missingSlots(player, kit);

        return missing > 0
                ? Outcome.denied(KitMessages.inventoryFull(kit, missing))
                : Outcome.success();
    }

    public boolean canClaim(Player player,
                            Kit kit) {
        return check(player, kit).ok();
    }

    public boolean hasInventorySpace(Player player,
                                     Kit kit) {
        return delivery.missingSlots(player, kit) == 0;
    }

    public boolean isOnCooldown(Player player,
                                Kit kit) {
        return !kit.oneTime() && activeClaim(player, kit).isPresent();
    }

    // true when some of it was dropped
    public Outcome<Boolean> claim(Player player,
                                  Kit kit) {
        if (check(player, kit) instanceof Outcome.Denied<Void> denied) {
            return denied.as();
        }

        boolean dropped = delivery.deliver(player, kit);
        markClaimed(player, kit);

        return Outcome.success(dropped);
    }

    // handed out by someone else: no permission or cooldown, refusals name the recipient
    public Outcome<Boolean> give(Player recipient,
                                 Kit kit) {
        if (blocksWorld(recipient)) {
            return Outcome.denied(messages.blockedWorldFor(recipient));
        }

        int missing = delivery.missingSlots(recipient, kit);

        return missing > 0
                ? Outcome.denied(messages.inventoryFullFor(recipient, kit, missing))
                : Outcome.success(delivery.deliver(recipient, kit));
    }

    // when the claim holding them back ends, empty when nothing does
    public Optional<Instant> claimedUntil(Player player, Kit kit) {
        return activeClaim(player, kit).map(Cooldown::expiresAt);
    }

    // Editing

    // made of what 'creator' is carrying
    public Outcome<Kit> create(String name,
                               Player creator,
                               Overrides overrides) {
        if (find(name).isPresent()) {
            return Outcome.denied(KitMessages.alreadyExists(name));
        }

        KitsConfig.Defaults defaults = config.defaults();
        Kit blank = new Kit(
                name,
                new ItemStack[0],
                defaults.oneTime(),
                null, // follows the configured cooldown until one is set
                defaults.dropOnFullInventory(),
                defaults.exactSlots(),
                defaults.requiresPermission(),
                Instant.now(),
                creator.getUniqueId());

        return Outcome.success(edit(blank, creator, overrides));
    }

    // 'source' replaces the items with what they carry, null keeps them
    public Kit edit(Kit kit,
                    @Nullable Player source,
                    Overrides overrides) {
        Kit edited = new Kit(
                kit.name(),
                source != null ? KitDelivery.capture(source) : kit.items(),
                Objects.requireNonNullElse(overrides.oneTime(), kit.oneTime()),
                overrides.cooldownSeconds() != null ? overrides.cooldownSeconds() : kit.cooldownSeconds(),
                Objects.requireNonNullElse(overrides.dropOnFullInventory(), kit.dropOnFullInventory()),
                Objects.requireNonNullElse(overrides.exactSlots(), kit.exactSlots()),
                Objects.requireNonNullElse(overrides.requiresPermission(), kit.requiresPermission()),
                kit.createdAt(),
                kit.createdBy());

        cache.kits().save(edited);

        return edited;
    }

    public boolean delete(Kit kit) {
        if (!cache.kits().delete(kit.name())) {
            return false;
        }

        cache.cooldowns().clearAllForKey(CooldownScope.KIT, kit.name());

        return true;
    }

    // Players

    @Override
    public void ready(Player player,
                      PlayerProfile profile,
                      boolean firstJoin) {
        String name = config.general().firstJoin();

        if (!firstJoin || name.isBlank()) {
            return;
        }

        find(name).ifPresentOrElse(
                kit -> give(player, kit),
                () -> context.logger().warning("general.first-join in modules/kits.yml points at '" + name
                        + "', which isn't a kit"));
    }

    @Override
    public void quit(Player player) {
        reset(player.getUniqueId(), KitsConfig.Resets::onLogout);
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        reset(event.getEntity().getUniqueId(), KitsConfig.Resets::onDeath);
    }

    // Internals

    // the claim still holding them back: a one-time kit's mark, or a running cooldown
    private Optional<Cooldown> activeClaim(Player player,
                                           Kit kit) {
        boolean waived = kit.oneTime()
                ? player.hasPermission(Permissions.Bypass.ONETIME)
                : cooldownSeconds(player, kit) <= 0;

        return waived
                ? Optional.empty()
                : cache.cooldowns().peek(CooldownScope.KIT, player.getUniqueId(), kit.name(), "", Instant.now());
    }

    // the kit's wait, lowered by the player's permissions
    private int cooldownSeconds(Player player,
                                Kit kit) {
        String bypass = Permissions.Bypass.kitCooldown(kit.name());

        if (player.hasPermission(bypass) || player.hasPermission(Permissions.Bypass.kitCooldown("*"))) {
            return 0;
        }

        int configured = Math.max(0, config.cooldownSeconds(kit));
        OptionalDouble tier = PermissionTiers.resolve(player, bypass, PermissionTiers.Pick.LOWEST);

        return tier.isPresent() ? Math.clamp((int) tier.getAsDouble(), 0, configured) : configured;
    }

    private void markClaimed(Player player,
                             Kit kit) {
        int seconds = cooldownSeconds(player, kit);

        if (kit.oneTime() || seconds > 0) {
            cache.cooldowns().start(
                    CooldownScope.KIT,
                    player.getUniqueId(),
                    kit.name(),
                    "",
                    kit.oneTime() ? CooldownRepository.PERMANENT : Instant.now().plusSeconds(seconds));
        }
    }

    private boolean blocksWorld(Player player) {
        return !player.hasPermission(Permissions.Bypass.KIT_DISABLED_WORLDS)
                && config.general().disabledWorlds().contains(player.getWorld().getName());
    }

    // forgets the claims of whichever kinds of kit reset on this
    private void reset(UUID uuid,
                       Predicate<KitsConfig.Resets> on) {
        boolean cooldownKits = on.test(config.cooldownResets());
        boolean oneTimeKits = on.test(config.oneTimeResets());

        if (!cooldownKits && !oneTimeKits) {
            return;
        }

        for (Kit kit : findAll()) {
            if (kit.oneTime() ? oneTimeKits : cooldownKits) {
                cache.cooldowns().clear(CooldownScope.KIT, uuid, kit.name(), "");
            }
        }
    }
}