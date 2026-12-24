package com.ftxeven.aircore.module.chat;

import com.ftxeven.aircore.config.BaseConfig;
import com.ftxeven.aircore.core.action.ActionList;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.service.text.TextRules;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.event.EventPriority;
import org.bukkit.permissions.Permissible;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;

public final class ChatConfig extends BaseConfig {

    private volatile boolean enabled;
    private volatile General general;
    private volatile Format format;
    private volatile ChannelSettings channels;
    private volatile PlayerInput playerInput;
    private volatile MentionSettings mentions;
    private volatile Urls urls;
    private volatile Map<String, DisplayTag> displayTags;
    private volatile NicknameSettings nicknames;
    private volatile Filters filters;
    private volatile WarningSettings warnings;
    private volatile MessageSettings privateMessages;

    public ChatConfig(JavaPlugin plugin) {
        super(plugin, "modules/chat.yml");
    }

    @Override
    protected void read(ConfigurationSection yaml) {
        enabled = getBoolean(yaml, "enabled", true);
        general = readGeneral(child(yaml, "general"));
        format = readFormat(child(yaml, "format"));
        channels = readChannels(child(yaml, "channels"));
        playerInput = readPlayerInput(child(yaml, "player-input"));
        mentions = readMentions(child(yaml, "mentions"));
        urls = readUrls(child(yaml, "urls"));
        displayTags = readDisplayTags(child(yaml, "display-tags"));
        nicknames = readNicknames(child(yaml, "nicknames"));

        ConfigurationSection moderation = child(yaml, "moderation");
        filters = readFilters(child(moderation, "filters"));
        warnings = readWarnings(child(moderation, "warnings"));

        privateMessages = readPrivateMessages(child(yaml, "private-messages"));
    }

    public boolean enabled() {
        return enabled;
    }

    public General general() {
        return general;
    }

    public Format format() {
        return format;
    }

    public ChannelSettings channels() {
        return channels;
    }

    public PlayerInput playerInput() {
        return playerInput;
    }

    public MentionSettings mentions() {
        return mentions;
    }

    public Urls urls() {
        return urls;
    }

    public Map<String, DisplayTag> displayTags() {
        return displayTags;
    }

    public NicknameSettings nicknames() {
        return nicknames;
    }

    public Filters filters() {
        return filters;
    }

    public WarningSettings warnings() {
        return warnings;
    }

    public MessageSettings privateMessages() {
        return privateMessages;
    }

    // every action list in the file
    Stream<ActionList> actions() {
        return Stream.concat(
                Stream.of(mentions.actions()),
                warnings.steps().values().stream().flatMap(step -> Stream.of(step.actions(), step.staff())));
    }

    // Section readers

    private General readGeneral(ConfigurationSection sec) {
        EventPriority priority = enumOr(sec, "event-priority", EventPriority.class, EventPriority.HIGH);

        // GUI chat prompts take their answer at LOWEST, so chat has to run after that
        if (priority == EventPriority.LOWEST) {
            plugin.getLogger().warning("general.event-priority in " + fileName() + " can't be LOWEST, using LOW");
            priority = EventPriority.LOW;
        }

        return new General(
                getDouble(sec, "cooldown", 3),
                getInt(sec, "radius", -1),
                priority);
    }

    private Format readFormat(ConfigurationSection sec) {
        return new Format(
                getBoolean(sec, "enabled", true),
                readStringMap(sec.getConfigurationSection("templates")),
                readStringMap(sec.getConfigurationSection("groups")));
    }

    private ChannelSettings readChannels(ConfigurationSection sec) {
        ConfigurationSection definitions = child(sec, "definitions");
        Map<String, Channel> read = new LinkedHashMap<>();

        for (String key : definitions.getKeys(false)) {
            ConfigurationSection channel = child(definitions, key);

            read.put(key, new Channel(
                    getString(channel, "format", ""),
                    optionalInt(channel, "radius", -1),
                    channel.getString("prefix", ""),
                    channel.getString("description", ""),
                    optionalEnum(channel, "visibility", Visibility.class, Visibility.PUBLIC),
                    optionalBoolean(channel, "announce-membership", false)));
        }

        return new ChannelSettings(
                getBoolean(sec, "enabled", false),
                getString(sec, "default", "global"),
                getBoolean(sec, "remember-channel", true),
                Collections.unmodifiableMap(read));
    }

    private PlayerInput readPlayerInput(ConfigurationSection sec) {
        return new PlayerInput(
                getBoolean(child(sec, "signs"), "enabled", false),
                getBoolean(child(sec, "anvil"), "enabled", false),
                getBoolean(child(sec, "books"), "enabled", false));
    }

    private MentionSettings readMentions(ConfigurationSection sec) {
        return new MentionSettings(
                getBoolean(sec, "enabled", true),
                getString(sec, "symbol", "@"),
                getBoolean(sec, "case-sensitive", false),
                getBoolean(sec, "allow-self-mention", false),
                getBoolean(sec, "match-nicknames", false),
                getString(sec, "format", ""),
                readKeyword(child(sec, "everyone"), "everyone"),
                readKeyword(child(sec, "here"), "here"),
                readActions(sec, "actions"));
    }

    private Keyword readKeyword(ConfigurationSection sec,
                                String fallback) {
        return new Keyword(
                getBoolean(sec, "enabled", true),
                getString(sec, "keyword", fallback),
                getString(sec, "format", ""));
    }

    private Urls readUrls(ConfigurationSection sec) {
        return new Urls(
                getBoolean(sec, "enabled", true),
                getString(sec, "format", ""));
    }

    private Map<String, DisplayTag> readDisplayTags(ConfigurationSection sec) {
        Map<String, DisplayTag> read = new LinkedHashMap<>();

        for (String key : sec.getKeys(false)) {
            ConfigurationSection tag = child(sec, key);
            int expires = tag.getInt("expires-after", 300);

            if (expires < 1) {
                plugin.getLogger().warning("display-tags." + key + ".expires-after in " + fileName()
                        + " must be at least 1, using 300");
                expires = 300;
            }

            read.put(key, new DisplayTag(
                    getBoolean(tag, "enabled", true),
                    getStringList(tag, "triggers"),
                    optionalBoolean(tag, "case-sensitive", false),
                    getString(tag, "format", ""),
                    expires));
        }

        return Collections.unmodifiableMap(read);
    }

    private NicknameSettings readNicknames(ConfigurationSection sec) {
        return new NicknameSettings(
                getString(sec, "prefix", "~"),
                readTextRules(sec, 16, "^[a-zA-Z0-9_]+$"));
    }

    private Filters readFilters(ConfigurationSection sec) {
        ConfigurationSection caps = child(sec, "caps");
        ConfigurationSection spam = child(sec, "spam");
        ConfigurationSection advertising = child(sec, "advertising");
        ConfigurationSection profanity = child(sec, "profanity");
        ConfigurationSection unicode = child(sec, "unicode");

        return new Filters(
                new Caps(
                        getBoolean(caps, "enabled", false),
                        getInt(caps, "threshold", 70),
                        getInt(caps, "min-length", 6),
                        enumOr(caps, "action", FilterAction.class, FilterAction.REPLACE)),
                new Spam(
                        getBoolean(spam, "enabled", false),
                        getInt(spam, "window", 4),
                        getInt(spam, "max-messages", 3),
                        getBoolean(spam, "similarity-check", true),
                        getInt(spam, "similarity-threshold", 80)),
                new Advertising(
                        getBoolean(advertising, "enabled", false),
                        getBoolean(advertising, "block-ips", true),
                        getBoolean(advertising, "block-domains", true),
                        readPatternList(advertising, "patterns"),
                        readPatternList(advertising, "whitelist")),
                new Profanity(
                        getBoolean(profanity, "enabled", false),
                        getString(profanity, "words-file", "data/profanity.txt"),
                        enumOr(profanity, "action", FilterAction.class, FilterAction.REPLACE),
                        getString(profanity, "replacement", "*")),
                new Unicode(
                        getBoolean(unicode, "enabled", false),
                        getBoolean(unicode, "allow-latin-extended", true),
                        enumOr(unicode, "action", FilterAction.class, FilterAction.REPLACE)));
    }

    private WarningSettings readWarnings(ConfigurationSection sec) {
        ConfigurationSection weights = child(sec, "weights");
        Map<String, Integer> readWeights = new HashMap<>();

        for (String key : weights.getKeys(false)) {
            readWeights.put(key.toLowerCase(Locale.ROOT), Math.max(0, weights.getInt(key, 1)));
        }

        return new WarningSettings(
                getBoolean(sec, "enabled", false),
                getInt(sec, "reset-after", 600),
                getInt(sec, "max-count", -1),
                getBoolean(sec, "count-replacements", true),
                Map.copyOf(readWeights),
                Math.max(0, getInt(sec, "repeat-last-step", 0)),
                readSteps(child(sec, "steps")));
    }

    private NavigableMap<Integer, Step> readSteps(ConfigurationSection sec) {
        NavigableMap<Integer, Step> steps = new TreeMap<>();

        for (String key : sec.getKeys(false)) {
            ConfigurationSection entry = child(sec, key);
            Step step = new Step(
                    readActions(entry, "actions"),
                    readActions(entry, "staff"),
                    optionalBoolean(entry, "reset-on-trigger", false));

            if (!key.matches("[1-9]\\d{0,8}") || step.actions().isEmpty() && step.staff().isEmpty()) {
                plugin.getLogger().warning("Warning step '" + key + "' in " + fileName()
                        + " needs a number above 0 and 'actions' or 'staff', skipping");
                continue;
            }

            steps.put(Integer.parseInt(key), step);
        }

        return Collections.unmodifiableNavigableMap(steps);
    }

    private MessageSettings readPrivateMessages(ConfigurationSection sec) {
        return new MessageSettings(
                getBoolean(sec, "allow-self-message", false),
                getInt(sec, "reply-expires-after", 60),
                getBoolean(sec, "apply-cooldown", true),
                getBoolean(sec, "apply-url-formatting", true),
                getBoolean(sec, "apply-display-tags", true),
                getBoolean(sec, "apply-filters", false));
    }

    private ActionList readActions(ConfigurationSection sec,
                                   String path) {
        return ActionList.read(sec.get(path), error -> plugin.getLogger().warning(
                fileName() + " " + sec.getCurrentPath() + "." + path + ": " + error));
    }

    private static ConfigurationSection child(ConfigurationSection sec,
                                              String path) {
        return orEmpty(sec.getConfigurationSection(path));
    }

    // Section types

    public record General(double cooldown,
                          int radius,
                          EventPriority eventPriority) {}

    public record Format(boolean enabled,
                         Map<String, String> templates,
                         Map<String, String> groups) {}

    public enum Visibility {
        PUBLIC,
        PRIVATE,
        RESTRICTED
    }

    public record Channel(String format,
                          int radius,
                          String prefix,
                          String description,
                          Visibility visibility,
                          boolean announceMembership) {

        public boolean membersOnly() {
            return visibility != Visibility.PUBLIC;
        }

        public boolean isolatesMembers() {
            return visibility == Visibility.PRIVATE;
        }
    }

    public record ChannelSettings(boolean enabled,
                                  String defaultChannel,
                                  boolean remember,
                                  Map<String, Channel> definitions) {

        public List<String> joinableBy(Permissible who) {
            return definitions.keySet().stream()
                    .filter(key -> Permissions.Access.hasChannel(who, key))
                    .toList();
        }
    }

    public record PlayerInput(boolean signs,
                              boolean anvil,
                              boolean books) {}

    public record Keyword(boolean enabled,
                          String word,
                          String format) {}

    public record MentionSettings(boolean enabled,
                                  String symbol,
                                  boolean caseSensitive,
                                  boolean allowSelfMention,
                                  boolean matchNicknames,
                                  String format,
                                  Keyword everyone,
                                  Keyword here,
                                  ActionList actions) {}

    public record Urls(boolean enabled,
                       String format) {}

    public record DisplayTag(boolean enabled,
                             List<String> triggers,
                             boolean caseSensitive,
                             String format,
                             int expiresAfter) {}

    public record NicknameSettings(String prefix,
                                   TextRules rules) {}

    public enum FilterAction {
        REPLACE,
        BLOCK
    }

    public record Caps(boolean enabled,
                       int threshold,
                       int minLength,
                       FilterAction action) {}

    public record Spam(boolean enabled,
                       int window,
                       int maxMessages,
                       boolean similarityCheck,
                       int similarityThreshold) {}

    public record Advertising(boolean enabled,
                              boolean blockIps,
                              boolean blockDomains,
                              List<Pattern> patterns,
                              List<Pattern> whitelist) {}

    public record Profanity(boolean enabled,
                            String wordsFile,
                            FilterAction action,
                            String replacement) {}

    public record Unicode(boolean enabled,
                          boolean allowLatinExtended,
                          FilterAction action) {}

    public record Filters(Caps caps,
                          Spam spam,
                          Advertising advertising,
                          Profanity profanity,
                          Unicode unicode) {}

    // 'actions' run for the offender, 'staff' once for every staff member online
    public record Step(ActionList actions,
                       ActionList staff,
                       boolean resetOnTrigger) {}

    public record WarningSettings(boolean enabled,
                                  int resetAfter,
                                  int maxCount,
                                  boolean countReplacements,
                                  Map<String, Integer> weights,
                                  int repeatLastStep,
                                  NavigableMap<Integer, Step> steps) {}

    public record MessageSettings(boolean allowSelfMessage,
                                  int replyExpiresAfter,
                                  boolean applyCooldown,
                                  boolean applyUrlFormatting,
                                  boolean applyDisplayTags,
                                  boolean applyFilters) {}
}