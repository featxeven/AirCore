package com.ftxeven.aircore.command.player.chat;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.service.Outcome;
import com.ftxeven.aircore.core.util.Scheduler;
import org.bukkit.command.CommandSender;

public final class NicknameCommand extends BaseCommand {

    private static final String KEY = "nickname";
    private static final String SET = "set";
    private static final String RESET = "reset";

    public NicknameCommand(Context ctx) {
        super(ctx, KEY, othersAccess(KEY));
    }

    @Override
    public Arity arity(CommandSender sender, String[] args) {
        String action = action(args);
        int beforePlayer = action.equals(RESET) ? 1 : 2;

        return Arity.between(
                action.equals(SET) ? 2 : 1,
                access().canTargetOthers(sender) ? beforePlayer + 1 : beforePlayer);
    }

    @Override
    public void execute(Invocation invocation) {
        switch (action(invocation.args())) {
            case SET -> set(invocation);
            case RESET -> reset(invocation);
            default -> sendUsage(invocation);
        }
    }

    private void set(Invocation invocation) {
        CommandSender sender = invocation.sender();

        withPlayer(sender, invocation.arg(2), access(), (target, profile) -> Scheduler.continueOn(sender,
                modules().chat().nicknames().set(sender, target.uuid(), invocation.args()[1]),
                (result, error) -> {
                    if (error != null) {
                        feedback().send(sender, "errors.database");
                        return;
                    }

                    switch (result) {
                        case Outcome.Ok<String>(String nickname) -> {
                            completeCooldown(invocation);
                            modules().chat().messages().nicknameSet(sender, target.uuid(), nickname);
                        }
                        case Outcome.Denied<String> denied -> services().notices().report(sender, denied);
                    }
                }));
    }

    private void reset(Invocation invocation) {
        CommandSender sender = invocation.sender();

        withPlayer(sender, invocation.arg(1), access(), (target, profile) -> {
            if (services().notices().report(sender,
                    modules().chat().nicknames().reset(sender, target.uuid()))) {
                return;
            }

            completeCooldown(invocation);
            modules().chat().messages().nicknameReset(sender, target.uuid());
        });
    }
}