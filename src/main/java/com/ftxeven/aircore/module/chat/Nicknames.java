package com.ftxeven.aircore.module.chat;

import com.ftxeven.aircore.model.PlayerProfile;
import com.ftxeven.aircore.module.ModuleContext;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.service.Outcome;
import com.ftxeven.aircore.service.player.ProfileService;
import com.ftxeven.aircore.service.text.PlayerText;
import com.ftxeven.aircore.core.message.MiniText;
import com.ftxeven.aircore.core.util.Scheduler;
import org.bukkit.command.CommandSender;
import org.bukkit.permissions.Permissible;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

// what players go by instead of their name
public final class Nicknames {

    private record Candidate(String tagged,
                             String plain) {}

    private final ModuleContext context;
    private final ChatMessages messages;

    Nicknames(ModuleContext context,
              ChatMessages messages) {
        this.context = context;
        this.messages = messages;
    }

    // call on the sender's thread, completes off it once the name is known to be free
    public CompletableFuture<Outcome<String>> set(CommandSender by,
                                                  UUID target,
                                                  String requested) {
        boolean own = ChatMessages.isSelf(by, target);

        return switch (check(by, requested)) {
            case Outcome.Denied<Candidate> denied -> CompletableFuture.completedFuture(denied.as());
            case Outcome.Ok<Candidate>(Candidate candidate) ->
                    CompletableFuture.supplyAsync(() -> claim(target, candidate, own), Scheduler::runAsync);
        };
    }

    public Outcome<Void> reset(CommandSender by,
                               UUID target) {
        boolean named = context.services().profiles().find(target)
                .map(PlayerProfile::nickname)
                .filter(nickname -> !nickname.isEmpty())
                .isPresent();

        if (!named) {
            return Outcome.denied(messages.noNickname(target, ChatMessages.isSelf(by, target)));
        }

        context.services().profiles().set(target, ProfileService.Setting.NICKNAME, null);

        return Outcome.success();
    }

    // the formatting the sender may use, and the rules on the plain text
    private Outcome<Candidate> check(Permissible sender,
                                     String requested) {
        String tagged = PlayerText.sanitize(
                requested, context.configs().main().formatting().messageFormat(), sender).strip();
        String plain;

        try {
            plain = MiniText.plain(tagged);
        } catch (Exception e) {
            return Outcome.denied(ChatMessages.NICKNAME_ERRORS.invalid(),
                    Map.of("name", MiniText.mini().escapeTags(requested)));
        }

        Outcome<String> checked = context.configs().chat().nicknames().rules().check(
                plain,
                sender,
                Permissions.Bypass.NICKNAME_BLACKLIST,
                context.services().profanity(),
                ChatMessages.NICKNAME_ERRORS);

        return switch (checked) {
            case Outcome.Denied<String> denied -> denied.as();
            case Outcome.Ok<String>(String text) -> Outcome.success(new Candidate(tagged, text));
        };
    }

    // blocks on the database
    private Outcome<String> claim(UUID target,
                                  Candidate candidate,
                                  boolean own) {
        ProfileService profiles = context.services().profiles();
        PlayerProfile holder = profiles.findByNickname(candidate.plain()).orElse(null);

        if (holder != null) {
            if (!holder.uuid().equals(target)) {
                return Outcome.denied(ChatMessages.nicknameTaken(holder.nickname()));
            }

            if (candidate.tagged().equalsIgnoreCase(holder.nickname())) {
                return Outcome.denied(messages.sameNickname(target, holder.nickname(), own));
            }
        }

        profiles.set(target, ProfileService.Setting.NICKNAME, candidate.tagged());

        return Outcome.success(candidate.tagged());
    }
}