package com.ftxeven.aircore.service.text;

import com.ftxeven.aircore.permission.Permissions;
import org.bukkit.permissions.Permissible;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import java.util.stream.Collectors;

// the words list, for chat and anything a player names. Read again whenever the file changes
public final class ProfanityService {

    private static final Pattern PLAIN_WORD = Pattern.compile("[\\p{L}0-9_]+");
    // unicode aware, or \b fails around non-English letters
    private static final int FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS;

    private record Words(Path file,
                         long modified,
                         List<Pattern> patterns) {}

    private final Path folder;
    private final Supplier<String> wordsFile;
    private final Logger logger;
    private volatile Words words;

    public ProfanityService(JavaPlugin plugin,
                            Supplier<String> wordsFile) {
        this.folder = plugin.getDataFolder().toPath();
        this.wordsFile = wordsFile;
        this.logger = plugin.getLogger();
    }

    public boolean bypasses(Permissible sender) {
        return sender.hasPermission(Permissions.Bypass.filter("profanity"));
    }

    // matches, and the sender isn't allowed to
    public boolean catches(Permissible sender,
                           String text) {
        return !bypasses(sender) && matches(text);
    }

    public boolean matches(String text) {
        return patterns().stream().anyMatch(pattern -> pattern.matcher(text).find());
    }

    // every match replaced by 'unit', once per character
    public String mask(String text,
                       String unit) {
        for (Pattern pattern : patterns()) {
            text = pattern.matcher(text).replaceAll(match -> Matcher.quoteReplacement(
                    unit.repeat(match.group().codePointCount(0, match.group().length()))));
        }

        return text;
    }

    // Internals

    private List<Pattern> patterns() {
        Path file = folder.resolve(wordsFile.get());
        long modified = file.toFile().lastModified(); // 0 when missing
        Words current = words;

        if (current == null || !current.file().equals(file) || current.modified() != modified) {
            current = new Words(file, modified, load(file));
            words = current;
        }

        return current.patterns();
    }

    private List<Pattern> load(Path file) {
        if (!Files.isRegularFile(file)) {
            return List.of();
        }

        try {
            return combined(Files.readAllLines(file).stream()
                    .map(String::strip)
                    .filter(word -> !word.isEmpty() && !word.startsWith("#"))
                    .flatMap(word -> compile(word).stream())
                    .toList());
        } catch (IOException e) {
            logger.warning("Could not read " + file + ": " + e.getMessage());
            return List.of();
        }
    }

    private Optional<Pattern> compile(String word) {
        String regex = PLAIN_WORD.matcher(word).matches()
                ? "\\b" + Pattern.quote(word) + "\\b"
                : word;

        try {
            return Optional.of(Pattern.compile(regex, FLAGS));
        } catch (PatternSyntaxException e) {
            logger.warning("Invalid entry '" + word + "' in the profanity words file: " + e.getMessage());
            return Optional.empty();
        }
    }

    // one pass over the text when the entries allow it
    private static List<Pattern> combined(List<Pattern> patterns) {
        if (patterns.size() < 2) {
            return patterns;
        }

        try {
            return List.of(Pattern.compile(patterns.stream()
                    .map(pattern -> "(?:" + pattern.pattern() + ")")
                    .collect(Collectors.joining("|")), FLAGS));
        } catch (PatternSyntaxException e) {
            return patterns;
        }
    }
}