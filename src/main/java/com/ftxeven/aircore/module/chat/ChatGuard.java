package com.ftxeven.aircore.module.chat;

import com.ftxeven.aircore.module.ModuleContext;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.service.Outcome;
import com.ftxeven.aircore.service.text.ProfanityService;
import com.ftxeven.aircore.service.text.TextRules;
import com.ftxeven.aircore.core.util.Cooldowns;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

// what a message has to get through: the cooldown, then the filters
final class ChatGuard {

    private static final Pattern IPV4 = Pattern.compile(
            "\\b(?:(?:25[0-5]|2[0-4][0-9]|[01]?[0-9][0-9]?)\\.){3}(?:25[0-5]|2[0-4][0-9]|[01]?[0-9][0-9]?)\\b");
    private static final Pattern IPV6 = Pattern.compile(
            "\\[?(?:(?:[0-9a-fA-F]{1,4}:){7}[0-9a-fA-F]{1,4}"
                    + "|(?:[0-9a-fA-F]{1,4}(?::[0-9a-fA-F]{1,4})*)?::(?:[0-9a-fA-F]{1,4}(?::[0-9a-fA-F]{1,4})*)?)]?");
    private static final Pattern DOMAIN = Pattern.compile(
            "(?i)\\b[a-z0-9-]+(?:\\.[a-z0-9-]+)*\\.(?:com|net|org|gg|io|co|me|xyz|dev|fun|shop|store|pl|de|ru|uk)\\b");

    // the message as it may go out, null when it is blocked
    @FunctionalInterface
    private interface Filter {
        @Nullable String apply(Player sender,
                               String text);
    }

    private record Stage(String name,
                         Filter filter) {}

    private record Sent(long at,
                        String text) {}

    private final ModuleContext context;
    private final ChatConfig config;
    private final Warnings warnings;
    private final Cooldowns<UUID> cooldowns = new Cooldowns<>();
    private final Map<UUID, Deque<Sent>> history = new ConcurrentHashMap<>();

    // a filter's name is also its lang key, bypass permission and warning weight
    private final List<Stage> stages = List.of(
            new Stage("unicode", this::unicode),
            new Stage("caps", this::caps),
            new Stage("advertising", this::advertising),
            new Stage("profanity", this::profanity),
            new Stage("spam", this::spam));

    ChatGuard(ModuleContext context) {
        this.context = context;
        this.config = context.configs().chat();
        this.warnings = new Warnings(context);
    }

    Outcome<Void> checkCooldown(Player player) {
        if (player.hasPermission(Permissions.Bypass.CHAT_COOLDOWN)) {
            return Outcome.success();
        }

        double remaining = cooldowns.remainingSeconds(player.getUniqueId(), config.general().cooldown());

        return remaining > 0
                ? Outcome.denied("chat.errors.cooldown", Map.of("timeout", context.duration(remaining)))
                : Outcome.success();
    }

    void startCooldown(Player player) {
        if (!player.hasPermission(Permissions.Bypass.CHAT_COOLDOWN)) {
            cooldowns.start(player.getUniqueId());
        }
    }

    // the message as it may go out. Whatever it breaks counts toward warnings
    Outcome<String> filter(Player sender,
                           String text) {
        String body = text;

        for (Stage stage : stages) {
            if (sender.hasPermission(Permissions.Bypass.filter(stage.name()))) {
                continue;
            }

            String next = stage.filter().apply(sender, body);

            if (next == null) {
                warnings.add(sender, stage.name(), true);
                return Outcome.denied("chat.errors.filters." + stage.name());
            }

            if (!next.equals(body)) {
                warnings.add(sender, stage.name(), false);
                body = next;
            }
        }

        return Outcome.success(body);
    }

    void quit(UUID uuid) {
        history.remove(uuid);
        warnings.quit(uuid);
    }

    // Filters

    private @Nullable String unicode(Player sender,
                                     String text) {
        ChatConfig.Unicode rules = config.filters().unicode();

        if (!rules.enabled()) {
            return text;
        }

        StringBuilder cleaned = new StringBuilder(text.length());
        text.codePoints()
                .filter(point -> !offends(point, rules.allowLatinExtended()))
                .forEach(cleaned::appendCodePoint);

        if (cleaned.length() == text.length()) {
            return text;
        }

        String result = cleaned.toString();

        return rules.action() == ChatConfig.FilterAction.BLOCK || result.isBlank() ? null : result;
    }

    private @Nullable String caps(Player sender,
                                  String text) {
        ChatConfig.Caps rules = config.filters().caps();

        if (!rules.enabled() || text.strip().length() < rules.minLength()) {
            return text;
        }

        long letters = text.chars().filter(Character::isLetter).count();
        long upper = text.chars().filter(c -> Character.isLetter(c) && Character.isUpperCase(c)).count();

        if (letters == 0 || upper * 100 / letters < rules.threshold()) {
            return text;
        }

        return rules.action() == ChatConfig.FilterAction.BLOCK ? null : text.toLowerCase(Locale.ROOT);
    }

    private @Nullable String advertising(Player sender,
                                         String text) {
        ChatConfig.Advertising rules = config.filters().advertising();

        if (!rules.enabled() || TextRules.matchesAny(rules.whitelist(), text)) {
            return text;
        }

        boolean found = rules.blockIps() && (IPV4.matcher(text).find() || IPV6.matcher(text).find())
                || rules.blockDomains() && DOMAIN.matcher(text).find()
                || TextRules.matchesAny(rules.patterns(), text);

        return found ? null : text;
    }

    private @Nullable String profanity(Player sender,
                                       String text) {
        ChatConfig.Profanity rules = config.filters().profanity();
        ProfanityService words = context.services().profanity();

        if (!rules.enabled() || !words.matches(text)) {
            return text;
        }

        if (rules.action() == ChatConfig.FilterAction.BLOCK) {
            return null;
        }

        String masked = words.mask(text, rules.replacement());

        return masked.isBlank() ? null : masked;
    }

    private @Nullable String spam(Player sender,
                                  String text) {
        ChatConfig.Spam rules = config.filters().spam();

        if (!rules.enabled()) {
            return text;
        }

        long now = System.currentTimeMillis();
        Deque<Sent> recent = history.computeIfAbsent(sender.getUniqueId(), ignored -> new ArrayDeque<>());

        synchronized (recent) {
            recent.removeIf(sent -> now - sent.at() > rules.window() * 1000L);

            if (recent.size() >= rules.maxMessages()
                    || rules.similarityCheck() && recent.stream()
                    .anyMatch(sent -> similarity(sent.text(), text) >= rules.similarityThreshold())) {
                return null;
            }

            recent.addLast(new Sent(now, text));
        }

        return text;
    }

    // Internals

    // invisible characters, stacked marks, and scripts outside the latin ones
    private static boolean offends(int point,
                                   boolean allowLatinExtended) {
        if (point < 0x80) {
            return false;
        }

        int type = Character.getType(point);

        if (type == Character.FORMAT
                || type == Character.NON_SPACING_MARK
                || type == Character.ENCLOSING_MARK
                || type == Character.COMBINING_SPACING_MARK) {
            return true;
        }

        Character.UnicodeBlock block = Character.UnicodeBlock.of(point);

        if (block == Character.UnicodeBlock.LATIN_1_SUPPLEMENT
                || block == Character.UnicodeBlock.GENERAL_PUNCTUATION) {
            return false;
        }

        return !allowLatinExtended
                || block != Character.UnicodeBlock.LATIN_EXTENDED_A
                && block != Character.UnicodeBlock.LATIN_EXTENDED_B
                && block != Character.UnicodeBlock.LATIN_EXTENDED_ADDITIONAL;
    }

    // 0 to 100, by edit distance
    private static int similarity(String a,
                                  String b) {
        String left = a.toLowerCase(Locale.ROOT);
        String right = b.toLowerCase(Locale.ROOT);
        int longest = Math.max(left.length(), right.length());

        if (longest == 0) {
            return 100;
        }

        int[] previous = new int[right.length() + 1];
        int[] current = new int[right.length() + 1];

        for (int j = 0; j <= right.length(); j++) {
            previous[j] = j;
        }

        for (int i = 1; i <= left.length(); i++) {
            current[0] = i;

            for (int j = 1; j <= right.length(); j++) {
                int cost = left.charAt(i - 1) == right.charAt(j - 1) ? 0 : 1;
                current[j] = Math.min(Math.min(current[j - 1] + 1, previous[j] + 1), previous[j - 1] + cost);
            }

            int[] swap = previous;
            previous = current;
            current = swap;
        }

        return (int) Math.round((1 - (double) previous[right.length()] / longest) * 100);
    }
}