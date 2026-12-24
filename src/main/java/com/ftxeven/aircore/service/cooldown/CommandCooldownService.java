package com.ftxeven.aircore.service.cooldown;

import com.ftxeven.aircore.config.CommandsConfig;
import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.database.cache.CacheManager;
import com.ftxeven.aircore.model.CooldownScope;
import com.ftxeven.aircore.permission.PermissionTiers;
import com.ftxeven.aircore.permission.Permissions;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.UUID;

// commands.yml cooldowns: 'active' before a command runs, 'start' once it did something
public final class CommandCooldownService {

    private static final int MAX_ARG_LENGTH = 64;

    private final CacheManager cache;
    private final ConfigManager configs;

    public CommandCooldownService(CacheManager cache,
                                  ConfigManager configs) {
        this.cache = cache;
        this.configs = configs;
    }

    public Optional<Active> active(String commandName,
                                   CommandSender sender,
                                   String[] args) {
        return rule(commandName, sender, args).flatMap(rule -> cache.cooldowns()
                .peek(CooldownScope.COMMAND, rule.player(), rule.command(), rule.arg(), Instant.now())
                .map(running -> new Active(running.expiresAt(), rule.message())));
    }

    public void start(String commandName,
                      CommandSender sender,
                      String[] args) {
        rule(commandName, sender, args).ifPresent(rule -> cache.cooldowns().start(
                CooldownScope.COMMAND,
                rule.player(),
                rule.command(),
                rule.arg(),
                Instant.now().plusSeconds(rule.seconds())));
    }

    // Internals

    // the cooldown one run falls under, empty when none does
    private Optional<Rule> rule(String commandName,
                                CommandSender sender,
                                String[] args) {
        String command = commandName.toLowerCase(Locale.ROOT);
        CommandsConfig.CommandCooldown config = configs.commands().cooldowns().get(command);

        // strict: only the bare command counts
        if (config == null
                || !(sender instanceof Player player)
                || config.strict() && args.length > 0) {
            return Optional.empty();
        }

        int seconds = seconds(player, command, config.seconds());

        if (seconds <= 0) {
            return Optional.empty();
        }

        String arg = config.perArg() && args.length > 0 ? normalize(args[0]) : "";

        return Optional.of(new Rule(player.getUniqueId(), command, arg, seconds, config.message()));
    }

    private static int seconds(Player player,
                               String command,
                               int configured) {
        String bypass = Permissions.Bypass.command(command);

        if (player.hasPermission(bypass) || player.hasPermission(Permissions.Bypass.command("*"))) {
            return 0;
        }

        OptionalDouble tier = PermissionTiers.resolve(player, bypass, PermissionTiers.Pick.LOWEST);

        return tier.isPresent() ? Math.clamp((int) tier.getAsDouble(), 0, configured) : configured;
    }

    private static String normalize(String arg) {
        String lower = arg.trim().toLowerCase(Locale.ROOT);

        return lower.length() > MAX_ARG_LENGTH ? lower.substring(0, MAX_ARG_LENGTH) : lower;
    }

    // Types

    // a cooldown still running. 'message' replaces the default one when set
    public record Active(Instant expiresAt,
                         @Nullable String message) {}

    private record Rule(UUID player,
                        String command,
                        String arg,
                        int seconds,
                        @Nullable String message) {}
}