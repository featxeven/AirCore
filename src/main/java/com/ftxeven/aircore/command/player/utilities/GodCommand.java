package com.ftxeven.aircore.command.player.utilities;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.command.Scopes.Scope;
import com.ftxeven.aircore.command.Scopes.ScopeAccess;
import com.ftxeven.aircore.config.MainConfig;
import com.ftxeven.aircore.core.command.CommandDispatch;
import com.ftxeven.aircore.core.command.CommandDispatch.Availability;
import com.ftxeven.aircore.permission.Permissions;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class GodCommand extends BaseCommand {

    private static final String KEY = "god";
    private static final ScopeAccess ACCESS = ScopeAccess.othersOnly(KEY);

    public GodCommand(Context ctx) {
        super(ctx, KEY);
    }

    @Override
    public String permission() {
        return Permissions.Command.of(KEY);
    }

    @Override
    public int minArgs(CommandSender sender) {
        return sender instanceof Player ? 0 : 1;
    }

    @Override
    public int maxArgs(CommandSender sender) {
        return CommandDispatch.maxArgs(0, Availability.ofPermission(sender, ACCESS.others()))
                + ForcedState.extraArgs(sender);
    }

    @Override
    public String usage(CommandSender sender) {
        return CommandDispatch.usage(config(), sender.hasPermission(ACCESS.others()));
    }

    @Override
    public List<String> tabComplete(CommandSender sender,
                                    String[] args) {
        return ForcedState.suggest(sender, args, 1).orElseGet(() -> super.tabComplete(sender, args));
    }

    @Override
    public void execute(CommandSender sender,
                        String label,
                        String subLabel,
                        String[] args) {
        Optional<ForcedState> forced = ForcedState.parse(sender, args, 1);
        if (forced.isEmpty()) {
            sendUsageError(sender, label, subLabel);
            return;
        }

        String typed = args.length > 0 ? args[0] : null;
        resolveScope(sender, typed, ACCESS, scope -> {
            if (scope instanceof Scope.Single single) {
                apply(sender, single, forced.get(), args);
            }
        });
    }

    private void apply(CommandSender sender,
                       Scope.Single target,
                       ForcedState forced,
                       String[] args) {
        boolean enabled = forced.resolve(target.profile().godMode());
        boolean changed = enabled != target.profile().godMode();
        runOnOwner(target, online -> {
            if (enabled && online.isPresent()
                    && blockedByWorldRestriction(sender, online.get(), target.self(), MainConfig.RestrictedFeature.GOD)) {
                return;
            }
            services().players().updateGodMode(target.uuid(), enabled);
            online.ifPresent(player -> player.setInvulnerable(enabled));
            completeCooldown(sender, args);

            String suffix = enabled ? "enabled" : "disabled";
            announce(sender, target.uuid(), target.self(), changed,
                    "utilities.god." + suffix, "utilities.god." + suffix + "-for",
                    "utilities.god." + suffix + "-by", Map.of());
        });
    }
}