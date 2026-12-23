package com.ftxeven.aircore.command.player.chat;

import com.ftxeven.aircore.command.BaseCommand;
import com.ftxeven.aircore.module.NameValidator;
import com.ftxeven.aircore.module.chat.nickname.NicknameHandler;
import org.bukkit.command.CommandSender;

import java.util.Map;
import java.util.UUID;

public final class NicknameCommand extends BaseCommand {

    private static final String KEY = "nickname";
    private static final String LANG = "chat.nickname.";
    private static final String SET = "set";
    private static final String RESET = "reset";

    public NicknameCommand(Context ctx) {
        super(ctx, KEY, othersAccess(KEY));
    }

    @Override
    public Arity arity(CommandSender sender,
                       String[] args) {
        String action = action(args);
        int beforePlayer = action.equals(RESET) ? 1 : 2;

        return Arity.between(
                action.equals(SET) ? 2 : 1,
                access().canTargetOthers(sender) ? beforePlayer + 1 : beforePlayer
        );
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
        NicknameHandler nicknames = modules().chat().nicknames();
        NicknameHandler.FormatVerdict verdict = nicknames.validateFormat(sender, invocation.args()[1]);

        if (verdict instanceof NicknameHandler.FormatVerdict.Invalid(
                NameValidator.Reason reason, String tagged, String plain)) {
            feedback().send(sender, nicknames.langKeyFor(reason),
                    rejection(reason, plain, configs().chat().nicknames().maxLength(), "name", tagged));
            return;
        }

        NicknameHandler.FormatVerdict.Valid valid = (NicknameHandler.FormatVerdict.Valid) verdict;

        withPlayer(sender, invocation.arg(2), access(), (target, profile) -> {
            UUID uuid = target.uuid();

            switch (nicknames.finishSet(uuid, valid)) {
                case NicknameHandler.Verdict.AlreadyTaken(String taken) ->
                        feedback().send(sender, LANG + "errors.already-taken", Map.of("nickname", taken));
                case NicknameHandler.Verdict.Unchanged(String current) ->
                        feedback().refuse(sender, uuid, target.self(), LANG + "errors.same",
                                Map.of("nickname", current));
                case NicknameHandler.Verdict.Allow(String nickname) -> {
                    completeCooldown(invocation);
                    feedback().announce(sender, uuid, target.self(), true,
                            LANG + "set.self", LANG + "set.other", LANG + "set.by", Map.of("nick", nickname));
                }
                case NicknameHandler.Verdict.Invalid ignored -> {
                }
            }
        });
    }

    private void reset(Invocation invocation) {
        CommandSender sender = invocation.sender();

        withPlayer(sender, invocation.arg(1), access(), (target, profile) -> {
            if (modules().chat().nicknames().reset(target.uuid()) == NicknameHandler.ResetVerdict.NOT_SET) {
                feedback().refuse(sender, target.uuid(), target.self(), LANG + "errors.none-set", Map.of());
                return;
            }

            completeCooldown(invocation);
            feedback().announce(sender, target.uuid(), target.self(), true,
                    LANG + "reset.self", LANG + "reset.other", LANG + "reset.by", Map.of());
        });
    }
}