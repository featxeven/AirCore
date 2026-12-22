package com.ftxeven.aircore.module.commands;

import com.ftxeven.aircore.command.player.Selectors;
import com.ftxeven.aircore.config.BaseFolderConfig;
import com.ftxeven.aircore.config.MapLists;
import com.ftxeven.aircore.module.economy.worth.MatchRules;
import com.ftxeven.aircore.permission.Permissions;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

public final class CustomCommandsConfig extends BaseFolderConfig {

    private static final Pattern ARG_NAME = Pattern.compile("[A-Za-z0-9_]+");

    private volatile Map<String, CommandDef> commands;

    public CustomCommandsConfig(JavaPlugin plugin) {
        super(plugin, "modules/commands");
    }

    @Override
    protected void read(List<Source> sources) {
        commands = merge(sources, "commands", this::readRoot);
    }

    public Map<String, CommandDef> commands() {
        return commands;
    }

    // Commands

    private CommandDef readRoot(ConfigurationSection sec,
                                String key) {
        return readCommand(sec, key, Inherited.ROOT);
    }

    private CommandDef readCommand(ConfigurationSection sec,
                                   String key,
                                   Inherited parent) {
        sec = orEmpty(sec);

        List<String> errors = new ArrayList<>();
        String id = key.toLowerCase(Locale.ROOT);
        String path = parent.path().isEmpty() ? id : parent.path() + "." + id;

        boolean enabled = parent.enabled() && sec.getBoolean("enabled", true);

        String name = sec.getString("name", id).trim().toLowerCase(Locale.ROOT);
        if (name.isEmpty() || name.chars().anyMatch(Character::isWhitespace)) {
            errors.add("'name' can't be empty or contain spaces");
        }

        List<String> aliases = asStrings(sec.get("aliases")).stream()
                .map(alias -> alias.trim().toLowerCase(Locale.ROOT))
                .filter(alias -> !alias.isEmpty())
                .toList();

        // omitted -> aircore.command.<path>, "" -> no permission (null)
        String permission = sec.isSet("permission")
                ? emptyToNull(sec.getString("permission", ""))
                : Permissions.Command.of(path);

        Sender sender = parent.sender();
        if (sec.isSet("sender")) {
            Sender parsed = parseEnum(Sender.class, sec.getString("sender"));

            if (parsed == null) {
                errors.add("unknown 'sender' (use PLAYER, CONSOLE or ANY)");
            } else {
                sender = parsed;
            }
        }

        Messages messages = readMessages(sec.getConfigurationSection("messages")).over(parent.messages());
        List<ArgDef> args = readArgs(sec.getList("args"), errors);
        List<Requirement> requirements = readRequirements(sec.getList("requirements"), errors);
        List<ActionNode> actions = readActions(sec.getList("actions"), errors);

        Map<String, CommandDef> subcommands = readSubcommands(
                sec.getConfigurationSection("subcommands"),
                new Inherited(path, enabled, sender, messages),
                errors);

        if (!subcommands.isEmpty() && !args.isEmpty()) {
            errors.add("a command has args or subcommands, not both");
        }

        if (actions.isEmpty() && subcommands.isEmpty()) {
            errors.add("'actions' is required unless the command has subcommands");
        }

        return new CommandDef(
                id,
                path,
                enabled,
                name,
                aliases,
                permission,
                sender,
                args,
                requirements,
                messages,
                actions,
                subcommands,
                List.copyOf(errors));
    }

    private Map<String, CommandDef> readSubcommands(@Nullable ConfigurationSection sec,
                                                    Inherited parent,
                                                    List<String> errors) {
        if (sec == null) {
            return Map.of();
        }

        Map<String, CommandDef> subs = new LinkedHashMap<>();

        for (String key : sec.getKeys(false)) {
            CommandDef sub = readCommand(sec.getConfigurationSection(key), key, parent);

            if (subs.putIfAbsent(sub.id(), sub) != null) {
                errors.add("subcommand '" + sub.id() + "' is declared twice");
            }
        }

        return Collections.unmodifiableMap(subs);
    }

    // Messages

    private Messages readMessages(@Nullable ConfigurationSection sec) {
        if (sec == null) {
            return Messages.NONE;
        }

        return new Messages(
                readMessage(sec, "permission"),
                readMessage(sec, "sender"),
                readMessage(sec, "usage"));
    }

    // a message is a string or a list; null = not set
    private static @Nullable List<String> readMessage(ConfigurationSection sec,
                                                      String path) {
        return sec.isSet(path)
                ? asStrings(sec.get(path))
                : null;
    }

    // Args

    private List<ArgDef> readArgs(@Nullable List<?> raw,
                                  List<String> errors) {
        if (raw == null) {
            return List.of();
        }

        List<ArgDef> args = new ArrayList<>(raw.size());
        Set<String> seen = new HashSet<>();
        boolean optionalSeen = false;

        for (int i = 0; i < raw.size(); i++) {
            ArgDef arg = readArg(MapLists.toSection(raw.get(i)), i + 1, errors);

            if (arg == null) {
                continue;
            }

            if (!seen.add(arg.name().toLowerCase(Locale.ROOT))) {
                errors.add("arg '" + arg.name() + "' is declared twice");
            }

            if (arg.type() == ArgType.TEXT && i < raw.size() - 1) {
                errors.add("TEXT arg '" + arg.name() + "' must be the last arg");
            }

            if (arg.optional()) {
                optionalSeen = true;
            } else if (optionalSeen) {
                errors.add("required arg '" + arg.name() + "' can't follow an optional one");
            }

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

        ArgType type = parseEnum(ArgType.class, sec.getString("type"));
        if (type == null) {
            errors.add(where + " has a missing or unknown 'type'");
            return null;
        }

        List<String> values = asStrings(sec.get("values"));
        if (type == ArgType.CHOICE && values.isEmpty()) {
            errors.add(where + " is a CHOICE and needs 'values'");
        }

        Set<SelectorKind> selectors = readSelectors(sec.get("selectors"), where, errors);
        if (!selectors.isEmpty() && !type.isPlayer()) {
            errors.add(where + ": 'selectors' only works on ONLINE_PLAYER and DATABASE_PLAYER");
        } else if (selectors.contains(SelectorKind.SERVER) && type != ArgType.DATABASE_PLAYER) {
            errors.add(where + ": the SERVER selector only works on DATABASE_PLAYER");
        }

        List<String> message = readMessage(sec, "message");
        if (type == ArgType.DURATION && message == null) {
            errors.add(where + " is a DURATION and needs a 'message'");
        }

        Double min = sec.isSet("min") ? sec.getDouble("min") : null;
        Double max = sec.isSet("max") ? sec.getDouble("max") : null;
        if ((min != null || max != null) && !type.hasRange()) {
            errors.add(where + ": 'min' and 'max' don't apply to " + type);
        }

        String defaultValue = sec.isSet("default")
                ? String.valueOf(sec.get("default"))
                : null;

        return new ArgDef(
                name,
                type,
                values,
                defaultValue,
                sec.getBoolean("optional", false) || defaultValue != null,
                sec.isSet("permission") ? emptyToNull(sec.getString("permission", "")) : null,
                selectors,
                asStrings(sec.get("tab-complete")),
                message,
                min,
                max);
    }

    private Set<SelectorKind> readSelectors(@Nullable Object raw,
                                            String where,
                                            List<String> errors) {
        Set<SelectorKind> selectors = new HashSet<>();

        for (String token : asStrings(raw)) {
            SelectorKind kind = parseEnum(SelectorKind.class, token);

            if (kind == null) {
                errors.add(where + ": unknown selector '" + token + "' (use ALL or SERVER)");
            } else {
                selectors.add(kind);
            }
        }

        return Set.copyOf(selectors);
    }

    // Requirements

    private List<Requirement> readRequirements(@Nullable List<?> raw,
                                               List<String> errors) {
        if (raw == null) {
            return List.of();
        }

        List<Requirement> requirements = new ArrayList<>(raw.size());

        for (int i = 0; i < raw.size(); i++) {
            Requirement requirement = readRequirement(MapLists.toSection(raw.get(i)), i + 1, errors);

            if (requirement != null) {
                requirements.add(requirement);
            }
        }

        return List.copyOf(requirements);
    }

    private @Nullable Requirement readRequirement(ConfigurationSection sec,
                                                  int position,
                                                  List<String> errors) {
        String where = "requirement #" + position;
        boolean conditions = sec.isSet("conditions");
        boolean money = sec.isSet("money");
        boolean items = sec.isSet("items");

        if ((conditions ? 1 : 0) + (money ? 1 : 0) + (items ? 1 : 0) != 1) {
            errors.add(where + " needs exactly one of 'conditions', 'money' or 'items'");
            return null;
        }

        List<String> message = readMessage(sec, "message");

        if (money) {
            return new Requirement.Money(String.valueOf(sec.get("money")).trim(), message);
        }

        if (message == null) {
            errors.add(where + " needs a 'message'");
            message = List.of();
        }

        if (conditions) {
            List<String> lines = asStrings(sec.get("conditions"));

            if (lines.isEmpty()) {
                errors.add(where + " has no conditions");
            }

            return new Requirement.Conditions(lines, message);
        }

        List<ItemRule> rules = readItemRules(sec.getList("items"), where, errors);

        if (rules.isEmpty()) {
            errors.add(where + " has no items");
        }

        return new Requirement.Items(rules, message);
    }

    private List<ItemRule> readItemRules(@Nullable List<?> raw,
                                         String where,
                                         List<String> errors) {
        if (raw == null) {
            return List.of();
        }

        List<ItemRule> rules = new ArrayList<>(raw.size());

        for (Object item : raw) {
            ItemRule rule = item instanceof String text
                    ? readItemShorthand(text, where, errors)
                    : readItemMap(MapLists.toSection(item), where, errors);

            if (rule != null) {
                rules.add(rule);
            }
        }

        return List.copyOf(rules);
    }

    // "DIAMOND:2" (amount defaults to 1)
    private @Nullable ItemRule readItemShorthand(String text,
                                                 String where,
                                                 List<String> errors) {
        int colon = text.lastIndexOf(':');
        String material = (colon < 0 ? text : text.substring(0, colon)).trim();
        int amount = 1;

        if (colon >= 0) {
            try {
                amount = Integer.parseInt(text.substring(colon + 1).trim());
            } catch (NumberFormatException e) {
                errors.add(where + ": item '" + text + "' must look like MATERIAL:amount");
                return null;
            }
        }

        if (material.isEmpty() || amount < 1) {
            errors.add(where + ": item '" + text + "' needs a material and an amount of 1 or more");
            return null;
        }

        return ItemRule.material(material, amount);
    }

    private @Nullable ItemRule readItemMap(ConfigurationSection sec,
                                           String where,
                                           List<String> errors) {
        MatchRules match = new MatchRules(
                asStrings(sec.get("materials")),
                asStrings(sec.get("names")),
                asStrings(sec.get("lores")),
                asStrings(sec.get("enchantments")),
                asStrings(sec.get("nbt-keys")),
                asStrings(sec.get("custom-model-data")),
                asStrings(sec.get("item-models")),
                asStrings(sec.get("plugin-items")));

        if (match.isEmpty()) {
            errors.add(where + ": an item entry needs at least one of materials, names, lores, enchantments, "
                    + "nbt-keys, custom-model-data, item-models or plugin-items");
            return null;
        }

        int amount = sec.getInt("amount", 1);

        if (amount < 1) {
            errors.add(where + ": item 'amount' must be 1 or more");
            return null;
        }

        return new ItemRule(match, amount);
    }

    // Actions

    private List<ActionNode> readActions(@Nullable List<?> raw,
                                         List<String> errors) {
        if (raw == null) {
            return List.of();
        }

        List<ActionNode> nodes = new ArrayList<>(raw.size());

        for (Object item : raw) {
            ActionNode node = readAction(item, errors);

            if (node != null) {
                nodes.add(node);
            }
        }

        return List.copyOf(nodes);
    }

    private @Nullable ActionNode readAction(@Nullable Object item,
                                            List<String> errors) {
        if (item instanceof String line) {
            return new ActionNode.Line(line);
        }

        if (!(item instanceof Map<?, ?>) && !(item instanceof ConfigurationSection)) {
            errors.add("an action must be a '[action] ...' line or a block, found '" + item + "'");
            return null;
        }

        ConfigurationSection sec = MapLists.toSection(item);

        if (sec.isSet("each")) {
            String arg = String.valueOf(sec.get("each")).trim();
            List<ActionNode> inner = readActions(sec.getList("actions"), errors);

            if (inner.isEmpty()) {
                errors.add("'each: " + arg + "' has no actions");
            }

            return new ActionNode.Each(arg, inner);
        }

        if (sec.isSet("random")) {
            return readRandom(sec.getList("random"), errors);
        }

        if (sec.isSet("conditions")) {
            List<String> conditions = asStrings(sec.get("conditions"));
            List<ActionNode> then = readActions(sec.getList("actions"), errors);
            List<ActionNode> otherwise = readActions(sec.getList("else"), errors);

            if (then.isEmpty() && otherwise.isEmpty()) {
                errors.add("a 'conditions' block needs 'actions' and/or 'else'");
            }

            return new ActionNode.Conditional(conditions, then, otherwise);
        }

        errors.add("unknown action block, expected 'conditions', 'each' or 'random' (found " + sec.getKeys(false) + ")");
        return null;
    }

    private ActionNode readRandom(@Nullable List<?> raw,
                                  List<String> errors) {
        List<ActionNode.Branch> branches = new ArrayList<>();

        if (raw != null) {
            for (Object item : raw) {
                ConfigurationSection sec = MapLists.toSection(item);

                branches.add(new ActionNode.Branch(
                        sec.getInt("weight", 1),
                        asStrings(sec.get("conditions")),
                        readActions(sec.getList("actions"), errors)));
            }
        }

        if (branches.isEmpty()) {
            errors.add("'random' needs a list of weighted branches");
        }

        return new ActionNode.Random(List.copyOf(branches));
    }

    // Helpers

    private static List<String> asStrings(@Nullable Object raw) {
        if (raw == null) {
            return List.of();
        }

        if (raw instanceof List<?> list) {
            List<String> values = new ArrayList<>(list.size());

            for (Object item : list) {
                if (item != null) {
                    values.add(String.valueOf(item));
                }
            }

            return List.copyOf(values);
        }

        return List.of(String.valueOf(raw));
    }

    private static @Nullable String emptyToNull(String value) {
        String trimmed = value.trim();

        return trimmed.isEmpty() ? null : trimmed;
    }

    private static <E extends Enum<E>> @Nullable E parseEnum(Class<E> type,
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

    // What a subcommand takes from the node above it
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
        ANY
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

    // key is the token name in the main commands.yml > selectors
    public enum SelectorKind {
        ALL(Selectors.ALL),
        SERVER(Selectors.SERVER);

        private final String key;

        SelectorKind(String key) {
            this.key = key;
        }

        public String key() {
            return key;
        }
    }

    // min/max meaning depends on the type: length (STRING, TEXT), value (INTEGER, DOUBLE), seconds (DURATION)
    public record ArgDef(String name,
                         ArgType type,
                         List<String> values,
                         @Nullable String defaultValue,
                         boolean optional,
                         @Nullable String permission,
                         Set<SelectorKind> selectors,
                         List<String> tabComplete,
                         @Nullable List<String> message,
                         @Nullable Double min,
                         @Nullable Double max) {}

    public record ItemRule(MatchRules match,
                           int amount) {

        static ItemRule material(String material,
                                 int amount) {
            return new ItemRule(
                    new MatchRules(
                            List.of(material),
                            List.of(),
                            List.of(),
                            List.of(),
                            List.of(),
                            List.of(),
                            List.of(),
                            List.of()),
                    amount);
        }
    }

    // money's message is optional (it falls back to a lang default), the others always have one
    public sealed interface Requirement permits Requirement.Conditions, Requirement.Money, Requirement.Items {

        @Nullable List<String> message();

        record Conditions(List<String> conditions,
                          List<String> message) implements Requirement {}

        record Money(String amount,
                     @Nullable List<String> message) implements Requirement {}

        record Items(List<ItemRule> items,
                     List<String> message) implements Requirement {}
    }

    // null = not overridden here, fall back to the parent, then lang.yml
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

    public sealed interface ActionNode
            permits ActionNode.Line,
            ActionNode.Conditional,
            ActionNode.Each,
            ActionNode.Random {

        record Line(String raw) implements ActionNode {}

        record Conditional(List<String> conditions,
                           List<ActionNode> actions,
                           List<ActionNode> orElse) implements ActionNode {}

        record Each(String arg,
                    List<ActionNode> actions) implements ActionNode {}

        record Random(List<Branch> branches) implements ActionNode {}

        record Branch(int weight,
                      List<String> conditions,
                      List<ActionNode> actions) {}
    }

    // permission == null means everyone. For a subcommand, the parent's permission is checked as well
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
                             List<ActionNode> actions,
                             Map<String, CommandDef> subcommands,
                             List<String> errors) {

        public boolean usable() {
            return enabled && errors.isEmpty();
        }

        CommandDef withSubcommands(Map<String, CommandDef> subcommands) {
            return new CommandDef(
                    id,
                    path,
                    enabled,
                    name,
                    aliases,
                    permission,
                    sender,
                    args,
                    requirements,
                    messages,
                    actions,
                    Collections.unmodifiableMap(subcommands),
                    errors);
        }
    }
}