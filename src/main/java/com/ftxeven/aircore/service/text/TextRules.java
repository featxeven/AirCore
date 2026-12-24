package com.ftxeven.aircore.service.text;

import com.ftxeven.aircore.service.Outcome;
import com.ftxeven.aircore.core.message.MiniText;
import org.bukkit.permissions.Permissible;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

// what text a player chooses has to pass: home names, nicknames, afk reasons
public record TextRules(int maxLength,
                        Pattern pattern,
                        List<Pattern> blacklist,
                        boolean extendProfanity) {

    public static final Pattern ANY = Pattern.compile(".*", Pattern.DOTALL);

    // the lang keys of whoever is asking
    public record Keys(String tooLong,
                       String invalid,
                       String profanity) {}

    public static boolean matchesAny(List<Pattern> patterns,
                                     String text) {
        return patterns.stream().anyMatch(pattern -> pattern.matcher(text).find());
    }

    // the stripped text, or why it can't be used
    public Outcome<String> check(String requested,
                                 Permissible sender,
                                 String blacklistBypass,
                                 ProfanityService profanity,
                                 Keys keys) {
        String text = requested.strip();
        String shown = MiniText.mini().escapeTags(text);
        Map<String, String> placeholders = Map.of(
                "name", shown,
                "text", shown,
                "length", String.valueOf(text.length()),
                "max", String.valueOf(maxLength));

        if (maxLength > 0 && text.length() > maxLength) {
            return Outcome.denied(keys.tooLong(), placeholders);
        }

        if (!pattern.matcher(text).matches()
                || !sender.hasPermission(blacklistBypass) && matchesAny(blacklist, text)) {
            return Outcome.denied(keys.invalid(), placeholders);
        }

        return extendProfanity && profanity.catches(sender, text)
                ? Outcome.denied(keys.profanity(), placeholders)
                : Outcome.success(text);
    }
}