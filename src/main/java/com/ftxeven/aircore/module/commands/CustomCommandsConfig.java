package com.ftxeven.aircore.module.commands;

import com.ftxeven.aircore.config.ConfigFolder;
import com.ftxeven.aircore.core.action.ActionList;
import com.ftxeven.aircore.core.command.argument.Targets.Selector;
import com.ftxeven.aircore.core.config.SectionValues;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.service.item.ItemMatcher;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static com.ftxeven.aircore.core.config.SectionValues.orEmpty;
import static com.ftxeven.aircore.core.config.SectionValues.stringOrList;

public final class CustomCommandsConfig {

    public static final String FOLDER = "modules/commands";

    private static final Pattern ARG_NAME = Pattern.compile("[A-Za-z0-9_]+");

    private final JavaPlugin plugin;
    private volatile Map<String, CommandDef> commands = Map.of();

    public CustomCommandsConfig(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    public void load() {
        commands = ConfigFolder.load(plugin, FOLDER)
                .merge("commands", (sec, key) -> readCommand(sec, key, Inherited.ROOT));
    }

    public Map<String, CommandDef> commands() {
        return commands;
    }

    // Commands

    private CommandDef readCommand(@Nullable ConfigurationSection section,
                                   String key,
                                   Inherited parent) {
        ConfigurationSection sec = orEmpty(section);
        List<String> errors = new ArrayList<>();
        String id = key.toLowerCase(Locale.ROOT);
        String path = parent.path().isEmpty() ? id : parent.path() + "." + id;
        boolean enabled = parent.enabled() && sec.getBoolean("enabled", true);
        String name = sec.getString("name", id).trim().toLowerCase(Locale.ROOT);

        if (name.isEmpty() || name.chars().anyMatch(Character::isWhitespace)) {
            errors.add("'name' can't be empty or contain spaces");
        }

        List<String> aliases = stringOrList(sec, "aliases").stream()
                .map(alias -> alias.trim().toLowerCase(Locale.ROOT))
                .filter(alias -> !alias.isEmpty())
                .toList();

        // omitted -> aircore.command.<path>, "" -> no permission
        String permission = sec.isSet("permission")
                ? emptyToNull(sec.getString("permission", ""))
                : Permissions.Command.of(path);

        Sender sender = parent.sender();

        if (sec.isSet("sender")) {
            Sender written = parse(Sender.class, sec.getString("sender"));

            if (written == null) {
                errors.add("unknown 'sender' (use PLAYER, CONSOLE or ANY)");
            } else {
                sender = written;
            }
        }

        Messages messages = readMessages(sec.getConfigurationSection("messages")).over(parent.messages());
        List<ArgDef> args = readArgs(sec.getMapList("args"), errors);
        List<Requirement> requirements = readRequirements(sec.getMapList("requirements"), errors);
        ActionList actions = ActionList.read(sec.get("actions"), errors::add);
        Map<String, CommandDef> subcommands = readSubcommands(
                sec.getConfigurationSection("subcommands"),
                new Inherited(path, enabled, sender, messages),
                errors);

        if (!subcommands.isEmpty() && !args.isEmpty()) {
            errors.add("a command has args or subcommands, not both");
        }

        if (subcommands.isEmpty() && actions.isEmpty()) {
            errors.add("'actions' is required unless the command has subcommands");
        }

        return new CommandDef(id, path, enabled, name, aliases, permission, sender, args, requirements,
                messages, actions, subcommands, List.copyOf(errors));
    }

    private Map<String, CommandDef> readSubcommands(@Nullable ConfigurationSection sec,
                                                    Inherited parent,
                                                    List<String> errors) {
        Map<String, CommandDef> subs = new LinkedHashMap<>();

        if (sec != null) {
            for (String key : sec.getKeys(false)) {
                CommandDef sub = readCommand(sec.getConfigurationSection(key), key, parent);

                if (subs.putIfAbsent(sub.id(), sub) != null) {
                    errors.add("subcommand '" + sub.id() + "' is declared twice");
                }
            }
        }

        return Collections.unmodifiableMap(subs);
    }

    private Messages readMessages(@Nullable ConfigurationSection sec) {
        return sec == null
                ? Messages.NONE
                : new Messages(message(sec, "permission"), message(sec, "sender"), message(sec, "usage"));
    }

    // Args

    private List<ArgDef> readArgs(List<Map<?, ?>> raw,
                                  List<String> errors) {
        List<ArgDef> args = new ArrayList<>(raw.size());
        Set<String> names = new HashSet<>();
        boolean optional = false;

        for (int i = 0; i < raw.size(); i++) {
            ArgDef arg = readArg(SectionValues.toSection(raw.get(i)), i + 1, errors);

            if (arg == null) {
                continue;
            }

            if (!names.add(arg.name().toLowerCase(Locale.ROOT))) {
                errors.add("arg '" + arg.name() + "' is declared twice");
            }

            if (arg.type() == ArgType.TEXT && i < raw.size() - 1) {
                errors.add("TEXT arg '" + arg.name() + "' must be the last arg");
            }

            if (optional && !arg.optional()) {
                errors.add("required arg '" + arg.name() + "' can't follow an optional one");
            }

            optional |= arg.optional();
            args.add(arg);
        }

        return List.copyOf(args);
    }

    private @Nullable ArgDef readArg(ConfigurationSection sec,
                                     int position,
                                     List<String> errors) {
        String name = sec.getString("name", "").trim();
        String where = "arg #" + position + (name.isEmpty() ? "" : " '" + name + "'");

        if (!ARG_NAME.matcher(name).matches()) {
            errors.add(where + " needs a 'name' made of letters, digits and _");
            return null;
        }

        ArgType type = parse(ArgType.class, sec.getString("type"));

        if (type == null) {
            errors.add(where + " has a missing or unknown 'type'");
            return null;
        }

        List<String> values = stringOrList(sec, "values");
        Set<Selector> selectors = readSelectors(stringOrList(sec, "selectors"), where, errors);
        List<String> message = message(sec, "message");
        Double min = number(sec, "min");
        Double max = number(sec, "max");
        String fallback = sec.isSet("default") ? String.valueOf(sec.get("default")) : null;

        if (type == ArgType.CHOICE && values.isEmpty()) {
            errors.add(where + " is a CHOICE and needs 'values'");
        }

        if (type == ArgType.DURATION && message == null) {
            errors.add(where + " is a DURATION and needs a 'message'");
        }

        if ((min != null || max != null) && !type.hasRange()) {
            errors.add(where + ": 'min' and 'max' don't apply to " + type);
        }

        if (!selectors.isEmpty() && !type.isPlayer()) {
            errors.add(where + ": 'selectors' only works on ONLINE_PLAYER and DATABASE_PLAYER");
        } else if (selectors.contains(Selector.SERVER) && type != ArgType.DATABASE_PLAYER) {
            errors.add(where + ": the SERVER selector only works on DATABASE_PLAYER");
        }

        return new ArgDef(
                name,
                type,
                values,
                fallback,
                sec.getBoolean("optional", false) || fallback != null,
                sec.isSet("permission") ? emptyToNull(sec.getString("permission", "")) : null,
                selectors,
                stringOrList(sec, "tab-complete"),
                message,
                min,
                max);
    }

    private Set<Selector> readSelectors(List<String> raw,
                                        String where,
                                        List<String> errors) {
        Set<Selector> selectors = new HashSet<>();

        for (String token : raw) {
            Selector selector = parse(Selector.class, token);

            if (selector == null) {
                errors.add(where + ": unknown selector '" + token + "' (use ALL or SERVER)");
            } else {
                selectors.add(selector);
            }
        }

        return Set.copyOf(selectors);
    }

    // Requirements

    private List<Requirement> readRequirements(List<Map<?, ?>> raw,
                                               List<String> errors) {
        List<Requirement> requirements = new ArrayList<>(raw.size());

        for (int i = 0; i < raw.size(); i++) {
            Requirement requirement =
                    readRequirement(SectionValues.toSection(raw.get(i)), "requirement #" + (i + 1), errors);

            if (requirement != null) {
                requirements.add(requirement);
            }
        }

        return List.copyOf(requirements);
    }

    private @Nullable Requirement readRequirement(ConfigurationSection sec,
                                                  String where,
                                                  List<String> errors) {
        if (Stream.of("conditions", "money", "items").filter(sec::isSet).count() != 1) {
            errors.add(where + " needs exactly one of 'conditions', 'money' or 'items'");
            return null;
        }

        List<String> message = message(sec, "message");

        if (sec.isSet("money")) {
            return new Requirement.Money(String.valueOf(sec.get("money")).trim(), message);
        }

        if (message == null) {
            errors.add(where + " needs a 'message'");
            message = List.of();
        }

        if (sec.isSet("conditions")) {
            List<String> conditions = stringOrList(sec, "conditions");

            if (conditions.isEmpty()) {
                errors.add(where + " has no conditions");
            }

            return new Requirement.Conditions(conditions, message);
        }

        List<ItemRule> items = new ArrayList<>();

        for (Object raw : sec.getList("items", List.of())) {
            ItemRule rule = readItem(raw, where, errors);

            if (rule != null) {
                items.add(rule);
            }
        }

        if (items.isEmpty()) {
            errors.add(where + " has no items");
        }

        return new Requirement.Items(List.copyOf(items), message);
    }

    // "DIAMOND:2" (the amount defaulting to 1), or a map of things to match with an 'amount'
    private @Nullable ItemRule readItem(Object raw,
                                        String where,
                                        List<String> errors) {
        ItemMatcher.Rules match;
        int amount = 1;

        if (raw instanceof String text) {
            int colon = text.lastIndexOf(':');
            String material = (colon < 0 ? text : text.substring(0, colon)).trim();

            if (colon >= 0) {
                try {
                    amount = Integer.parseInt(text.substring(colon + 1).trim());
                } catch (NumberFormatException e) {
                    amount = 0;
                }
            }

            match = material.isEmpty() ? new ItemMatcher.Rules(Map.of()) : ItemMatcher.Rules.material(material);
        } else {
            ConfigurationSection sec = SectionValues.toSection(raw);
            match = ItemMatcher.Rules.read(sec::get);
            amount = sec.getInt("amount", 1);
        }

        if (match.isEmpty() || amount < 1) {
            errors.add(where + ": item '" + raw + "' needs something to match and an amount of 1 or more");
            return null;
        }

        return new ItemRule(match, amount);
    }

    // Helpers

    // a string or a list, null when not written
    private static @Nullable List<String> message(ConfigurationSection sec,
                                                  String path) {
        return sec.isSet(path) ? stringOrList(sec, path) : null;
    }

    private static @Nullable Double number(ConfigurationSection sec,
                                           String path) {
        return sec.isSet(path) ? sec.getDouble(path) : null;
    }

    private static @Nullable String emptyToNull(String value) {
        String trimmed = value.trim();

        return trimmed.isEmpty() ? null : trimmed;
    }

    private static <E extends Enum<E>> @Nullable E parse(Class<E> type,
                                                         @Nullable String raw) {
        if (raw == null) {
            return null;
        }

        try {
            return Enum.valueOf(type, raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // what a subcommand takes from the node above it
    private record Inherited(String path,
                             boolean enabled,
                             Sender sender,
                             Messages messages) {

        static final Inherited ROOT = new Inherited("", true, Sender.ANY, Messages.NONE);
    }

    // Section types

    public enum Sender {
        PLAYER,
        CONSOLE,
        ANY;

        boolean admits(CommandSender who) {
            return this == ANY || (this == PLAYER) == (who instanceof Player);
        }
    }

    public enum ArgType {
        STRING,
        TEXT,
        INTEGER,
        DOUBLE,
        BOOLEAN,
        DURATION,
        CHOICE,
        ONLINE_PLAYER,
        DATABASE_PLAYER,
        WORLD;

        public boolean isPlayer() {
            return this == ONLINE_PLAYER || this == DATABASE_PLAYER;
        }

        public boolean isNumeric() {
            return this == INTEGER || this == DOUBLE;
        }

        public boolean isText() {
            return this == STRING || this == TEXT;
        }

        // min/max mean something for these (length, value or seconds)
        public boolean hasRange() {
            return isText() || isNumeric() || this == DURATION;
        }
    }

    public record ArgDef(String name,
                         ArgType type,
                         List<String> values,
                         @Nullable String defaultValue,
                         boolean optional,
                         @Nullable String permission,
                         Set<Selector> selectors,
                         List<String> tabComplete,
                         @Nullable List<String> message,
                         @Nullable Double min,
                         @Nullable Double max) {

        // the console has no placeholders, so it has to type an arg whose default is one
        boolean requiredFor(CommandSender sender) {
            return !optional
                    || defaultValue != null && !(sender instanceof Player) && defaultValue.contains("%");
        }
    }

    public record ItemRule(ItemMatcher.Rules match,
                           int amount) {}

    // money's message is optional (it falls back to lang.yml), the others always have one
    public sealed interface Requirement {

        @Nullable List<String> message();

        record Conditions(List<String> conditions,
                          List<String> message) implements Requirement {}

        record Money(String amount,
                     @Nullable List<String> message) implements Requirement {}

        record Items(List<ItemRule> items,
                     List<String> message) implements Requirement {}
    }

    // null = not overridden here, falls back to the parent, then lang.yml
    public record Messages(@Nullable List<String> permission,
                           @Nullable List<String> sender,
                           @Nullable List<String> usage) {

        static final Messages NONE = new Messages(null, null, null);

        Messages over(Messages fallback) {
            return new Messages(
                    permission != null ? permission : fallback.permission(),
                    sender != null ? sender : fallback.sender(),
                    usage != null ? usage : fallback.usage());
        }
    }

    // 'permission' null means everyone. For a subcommand, the parent's is checked as well
    public record CommandDef(String id,
                             String path,
                             boolean enabled,
                             String name,
                             List<String> aliases,
                             @Nullable String permission,
                             Sender sender,
                             List<ArgDef> args,
                             List<Requirement> requirements,
                             Messages messages,
                             ActionList actions,
                             Map<String, CommandDef> subcommands,
                             List<String> errors) {

        Set<String> labels() {
            Set<String> labels = new LinkedHashSet<>();
            labels.add(name);
            labels.addAll(aliases);

            return labels;
        }

        // how many args the sender has to type at least
        int minimumArgs(CommandSender who) {
            for (int i = args.size() - 1; i >= 0; i--) {
                if (args.get(i).requiredFor(who)) {
                    return i + 1;
                }
            }

            return 0;
        }

        String selectorPermission(Selector selector) {
            return selector == Selector.ALL
                    ? Permissions.Command.all(path)
                    : Permissions.Command.server(path);
        }

        CommandDef withSubcommands(Map<String, CommandDef> usable) {
            return new CommandDef(id, path, enabled, name, aliases, permission, sender, args, requirements,
                    messages, actions, Collections.unmodifiableMap(usable), errors);
        }
    }
}