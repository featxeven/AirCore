package com.ftxeven.aircore.command;

import com.ftxeven.aircore.command.player.PlayerLookup;
import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.core.command.argument.DurationUnits;
import com.ftxeven.aircore.core.command.argument.Targets;
import com.ftxeven.aircore.core.command.tabcomplete.TabSources;
import com.ftxeven.aircore.model.Home;
import com.ftxeven.aircore.model.Kit;
import com.ftxeven.aircore.module.homes.HomesModule;
import com.ftxeven.aircore.module.kits.KitsModule;
import com.ftxeven.aircore.module.teleport.TeleportModule;
import com.ftxeven.aircore.service.player.BlockService;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.util.RayTraceResult;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;

public final class PluginTabSources {

    public static final String WORLD_IDS = "WORLD_IDS";

    private static final List<String> RELATIVE_COORDINATE = List.of("~");
    private static final double TARGET_BLOCK_MAX_DISTANCE = 5.0D;

    private PluginTabSources() {
    }

    public static TabSources build(ConfigManager configs,
                                   DurationUnits durations,
                                   Targets targets,
                                   PlayerLookup resolver,
                                   Supplier<BlockService> blocks,
                                   Supplier<KitsModule> kits,
                                   Supplier<TeleportModule> teleport,
                                   Supplier<HomesModule> homes,
                                   Consumer<String> warn) {
        return TabSources.builtins(durations, targets::token)
                .register(WORLD_IDS, (context, param) -> Bukkit.getWorlds().stream().map(World::getName).toList())
                .register("CHANNEL_IDS", (context, param) -> configs.chat().channels().joinableBy(context.sender()))
                .register("KIT_IDS", (context, param) -> resolveScoped("KIT_IDS", param, warn,
                        () -> kits.get().accessible(context.sender()).stream().map(Kit::name).toList(),
                        () -> kits.get().findAll().stream().map(Kit::name).toList()))
                .register("WARP_IDS", (context, param) -> resolveScoped("WARP_IDS", param, warn,
                        () -> teleport.get().accessibleWarps(context.sender()),
                        () -> teleport.get().warps().names()))
                .register("HOME_IDS", (context, param) -> homeIds(context.sender(), param, homes, resolver))
                .register("BLOCKED_PLAYERS", (context, param) -> context.sender() instanceof Player viewer
                        ? blocks.get().blockedNames(viewer.getUniqueId(), limit(param))
                        : List.of())
                .registerRegionBound("COORDS_X", (context, param) -> coordinates(context.sender(), Block::getX))
                .registerRegionBound("COORDS_Y", (context, param) -> coordinates(context.sender(), Block::getY))
                .registerRegionBound("COORDS_Z", (context, param) -> coordinates(context.sender(), Block::getZ));
    }

    // no limit unless the parameter is a number
    private static long limit(String param) {
        if (param == null || param.isBlank()) {
            return Long.MAX_VALUE;
        }

        try {
            return Math.max(0L, Long.parseLong(param.trim()));
        } catch (NumberFormatException e) {
            return Long.MAX_VALUE;
        }
    }

    private static List<String> coordinates(CommandSender sender,
                                            ToIntFunction<Block> axis) {
        if (!(sender instanceof Player player)) {
            return RELATIVE_COORDINATE;
        }

        return targetedBlock(player)
                .map(block -> List.of(String.valueOf(axis.applyAsInt(block))))
                .orElse(RELATIVE_COORDINATE);
    }

    private static Optional<Block> targetedBlock(Player player) {
        return Optional.ofNullable(player.rayTraceBlocks(TARGET_BLOCK_MAX_DISTANCE, FluidCollisionMode.NEVER))
                .map(RayTraceResult::getHitBlock);
    }

    private static List<String> resolveScoped(String sourceName,
                                              String param,
                                              Consumer<String> warn,
                                              Supplier<List<String>> accessible,
                                              Supplier<List<String>> all) {
        Optional<ItemScope> scope = ItemScope.parse(param);

        if (scope.isEmpty()) {
            warn.accept(
                    "Tab-complete source '" + sourceName + "' requires an explicit scope of "
                            + "':accessible' or ':all' (got '" + param + "') - no suggestions will be offered "
                            + "for this argument until commands.yml is corrected."
            );
            return List.of();
        }

        return scope.get() == ItemScope.ALL ? all.get() : accessible.get();
    }

    private static List<String> homeIds(CommandSender sender,
                                        String param,
                                        Supplier<HomesModule> homes,
                                        PlayerLookup resolver) {
        if (param == null || param.isBlank()) {
            return sender instanceof Player player
                    ? homeNamesOf(homes.get(), player.getUniqueId())
                    : List.of();
        }

        return resolver.find(param)
                .map(found -> homeNamesOf(homes.get(), found.uuid()))
                .orElse(List.of());
    }

    private static List<String> homeNamesOf(HomesModule homes,
                                            UUID owner) {
        return homes.findAll(owner).stream().map(Home::name).toList();
    }

    private enum ItemScope {
        ACCESSIBLE,
        ALL;

        static Optional<ItemScope> parse(String param) {
            if ("accessible".equalsIgnoreCase(param)) {
                return Optional.of(ACCESSIBLE);
            }

            return "all".equalsIgnoreCase(param) ? Optional.of(ALL) : Optional.empty();
        }
    }
}