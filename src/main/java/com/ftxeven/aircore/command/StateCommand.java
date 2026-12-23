package com.ftxeven.aircore.command;

import com.ftxeven.aircore.core.command.argument.Targets.Target;
import com.ftxeven.aircore.core.command.tabcomplete.TabSources;
import com.ftxeven.aircore.model.PlayerProfile;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Map;

// "/<command> [player]" flipping one on/off state. The console may add enable|disable to force it
public abstract class StateCommand extends BaseCommand {

    private static final String ENABLE = "enable";
    private static final List<String> STATES = List.of(ENABLE, "disable");

    private final String langBase;

    protected StateCommand(Context ctx,
                           String key,
                           String langBase) {
        super(ctx, key, othersAccess(key));
        this.langBase = langBase;
    }

    protected abstract boolean current(PlayerProfile profile);

    // applies and stores 'enabled', then runs 'done'. Not running it means refused, with the sender already told
    protected abstract void apply(CommandSender sender,
                                  Target.Single target,
                                  PlayerProfile profile,
                                  boolean enabled,
                                  Runnable done);

    @Override
    public final Arity arity(CommandSender sender) {
        Arity arity = arityWithTarget(sender, 0);
        return forceable(sender) ? Arity.between(arity.min(), arity.max() + 1) : arity;
    }

    @Override
    public final List<String> tabComplete(CommandSender sender,
                                          String[] args) {
        return forceable(sender) && args.length == 2
                ? TabSources.matching(STATES, args[1])
                : super.tabComplete(sender, args);
    }

    @Override
    public final void execute(Invocation invocation) {
        CommandSender sender = invocation.sender();
        String forced = forceable(sender) ? invocation.arg(1) : null;

        if (forced != null && STATES.stream().noneMatch(forced::equalsIgnoreCase)) {
            sendUsage(invocation);
            return;
        }

        withPlayer(sender, invocation.arg(0), access(), (target, profile) -> {
            boolean was = current(profile);
            boolean enabled = forced == null ? !was : forced.equalsIgnoreCase(ENABLE);

            apply(sender, target, profile, enabled, () -> {
                completeCooldown(invocation);
                String key = langBase + (enabled ? ".enabled" : ".disabled");
                feedback().announce(sender, target.uuid(), target.self(), enabled != was,
                        key, key + "-for", key + "-by", Map.of());
            });
        });
    }

    private static boolean forceable(CommandSender sender) {
        return !(sender instanceof Player);
    }
}