package com.ftxeven.aircore.service.text;

import com.ftxeven.aircore.config.MainConfig.MessageFormat;
import com.ftxeven.aircore.permission.Permissions;
import com.ftxeven.aircore.core.message.MiniText;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.TextReplacementConfig;
import net.kyori.adventure.text.format.Style;
import org.bukkit.permissions.Permissible;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// text players type: only the formatting they have permission for takes effect
public final class PlayerText {

    private static final char SLOT = '\u0001'; // stands in for what the player didn't type
    private static final Pattern LEGACY_HEX = Pattern.compile("[&§]#([0-9a-fA-F]{6})");
    private static final Pattern LEGACY_CODE = Pattern.compile("[&§]([0-9a-fk-orA-FK-OR])");
    private static final Pattern MINI_TAG = Pattern.compile("</?(#[0-9a-fA-F]{6}|[a-zA-Z_]+)");

    private static final Map<Character, String> LEGACY = Map.ofEntries(
            Map.entry('0', "black"), Map.entry('1', "dark_blue"), Map.entry('2', "dark_green"),
            Map.entry('3', "dark_aqua"), Map.entry('4', "dark_red"), Map.entry('5', "dark_purple"),
            Map.entry('6', "gold"), Map.entry('7', "gray"), Map.entry('8', "dark_gray"),
            Map.entry('9', "blue"), Map.entry('a', "green"), Map.entry('b', "aqua"),
            Map.entry('c', "red"), Map.entry('d', "light_purple"), Map.entry('e', "yellow"),
            Map.entry('f', "white"), Map.entry('k', "obfuscated"), Map.entry('l', "bold"),
            Map.entry('m', "strikethrough"), Map.entry('n', "underlined"), Map.entry('o', "italic"),
            Map.entry('r', "reset"));

    private record Token(int end,
                         String tag,
                         boolean allowed) {}

    private record Opened(String name,
                          boolean allowed) {}

    private PlayerText() {
    }

    // Rendering

    public static Component render(String typed,
                                   MessageFormat mode,
                                   Permissible sender) {
        String safe = sanitize(typed, mode, sender);

        try {
            return MiniText.mini().deserialize(safe);
        } catch (Exception e) {
            return Component.text(MiniText.mini().stripTags(safe));
        }
    }

    // a component other plugins may have added to: only its plain parts are formatted
    public static Component render(Component original,
                                   MessageFormat mode,
                                   Permissible sender) {
        List<Component> foreign = new ArrayList<>();
        String typed = detach(original, foreign);

        return attach(render(typed, mode, sender), foreign);
    }

    // the typed text of 'message', with everything else moved into 'foreign'
    public static String detach(Component message,
                                List<Component> foreign) {
        StringBuilder text = new StringBuilder();
        collect(message, text, foreign);

        return text.toString();
    }

    // puts 'foreign' back where it was, call after every other step
    public static Component attach(Component rendered,
                                   List<Component> foreign) {
        if (foreign.isEmpty()) {
            return rendered;
        }

        Iterator<Component> remaining = foreign.iterator();

        return rendered.replaceText(TextReplacementConfig.builder()
                .matchLiteral(String.valueOf(SLOT))
                .replacement((match, builder) -> remaining.hasNext() ? remaining.next() : Component.empty())
                .build());
    }

    // Text

    // '&' codes as MiniMessage tags, for trusted text such as configs
    public static String toMini(String text) {
        if (text.indexOf('&') < 0 && text.indexOf('§') < 0) {
            return text;
        }

        return LEGACY_CODE.matcher(LEGACY_HEX.matcher(text).replaceAll("<#$1>"))
                .replaceAll(match -> "<" + legacyName(match.group(1)) + ">");
    }

    // MiniMessage with every tag the sender may not use escaped
    public static String sanitize(String raw,
                                  MessageFormat mode,
                                  Permissible sender) {
        Matcher hex = LEGACY_HEX.matcher(raw);
        Matcher code = LEGACY_CODE.matcher(raw);
        Matcher tag = MINI_TAG.matcher(raw);
        Deque<Opened> open = new ArrayDeque<>();
        StringBuilder out = new StringBuilder(raw.length());
        int literal = 0;
        int i = 0;

        while (i < raw.length()) {
            char c = raw.charAt(i);
            Token token = null;

            if (mode != MessageFormat.MINI && (c == '&' || c == '§')) {
                token = legacy(raw, i, hex, code, sender);
            } else if (mode != MessageFormat.LEGACY && c == '<') {
                token = mini(raw, i, tag, open, sender);
            }

            if (token == null) {
                i++;
                continue;
            }

            out.append(escape(raw.substring(literal, i)));
            out.append(token.allowed() ? token.tag() : escape(raw.substring(i, token.end())));
            i = token.end();
            literal = i;
        }

        return out.append(escape(raw.substring(literal))).toString();
    }

    // Internals

    private static @Nullable Token legacy(String raw,
                                          int at,
                                          Matcher hex,
                                          Matcher code,
                                          Permissible sender) {
        if (hex.region(at, raw.length()).lookingAt()) {
            return new Token(hex.end(), "<#" + hex.group(1) + ">",
                    sender.hasPermission(Permissions.Access.color("hex")));
        }

        if (code.region(at, raw.length()).lookingAt()) {
            String name = legacyName(code.group(1));
            return new Token(code.end(), "<" + name + ">", permits(name, "", sender));
        }

        return null;
    }

    private static @Nullable Token mini(String raw,
                                        int at,
                                        Matcher tag,
                                        Deque<Opened> open,
                                        Permissible sender) {
        if (!tag.region(at, raw.length()).lookingAt()) {
            return null;
        }

        int close = tagEnd(raw, tag.end());

        if (close < 0) {
            return null;
        }

        String name = tag.group(1).toLowerCase(Locale.ROOT);
        boolean allowed;

        if (raw.charAt(at + 1) == '/') {
            allowed = closes(name, open, sender);
        } else {
            allowed = permits(name, raw.substring(tag.end(), close), sender);
            open.push(new Opened(name, allowed));
        }

        return new Token(close + 1, raw.substring(at, close + 1), allowed);
    }

    // a closing tag is treated like the one it closes
    private static boolean closes(String name,
                                  Deque<Opened> open,
                                  Permissible sender) {
        for (Iterator<Opened> it = open.iterator(); it.hasNext();) {
            Opened opened = it.next();

            if (opened.name().equals(name)) {
                it.remove();
                return opened.allowed();
            }
        }

        return permits(name, "", sender);
    }

    private static boolean permits(String name,
                                   String args,
                                   Permissible sender) {
        if (name.startsWith("#")) {
            return sender.hasPermission(Permissions.Access.color("hex"));
        }

        String permission = switch (name) {
            case "black", "dark_blue", "dark_green", "dark_aqua", "dark_red", "dark_purple", "gold", "gray",
                 "dark_gray", "blue", "green", "aqua", "red", "light_purple", "yellow", "white" ->
                    Permissions.Access.color(name);
            case "color", "colour", "c" -> {
                String value = firstArg(args);
                yield Permissions.Access.color(value.startsWith("#") ? "hex" : value);
            }
            case "bold", "b" -> Permissions.Access.decoration("bold");
            case "italic", "i", "em" -> Permissions.Access.decoration("italic");
            case "underlined", "u" -> Permissions.Access.decoration("underlined");
            case "strikethrough", "st" -> Permissions.Access.decoration("strikethrough");
            case "obfuscated", "obf" -> Permissions.Access.decoration("obfuscated");
            case "shadow" -> Permissions.Access.decoration("shadow");
            case "reset", "rainbow", "gradient", "transition", "pride", "font", "hover", "score", "sprite",
                 "head", "selector", "nbt" -> Permissions.Access.format(name);
            case "sel" -> Permissions.Access.format("selector");
            case "data" -> Permissions.Access.format("nbt");
            case "insert" -> Permissions.Access.format("insertion");
            case "key" -> Permissions.Access.format("keybind");
            case "lang", "tr", "translate", "lang_or", "tr_or", "translate_or" ->
                    Permissions.Access.format("translatable");
            case "newline", "br", "nl" -> Permissions.Access.format("newline");
            case "click" -> switch (firstArg(args)) {
                case "open_url", "copy_to_clipboard" -> Permissions.Access.click(true);
                case "run_command", "suggest_command" -> Permissions.Access.click(false);
                default -> null;
            };
            default -> null;
        };

        return permission != null && sender.hasPermission(permission);
    }

    // ':value:more' -> 'value'
    private static String firstArg(String args) {
        if (!args.startsWith(":")) {
            return "";
        }

        String body = args.substring(1);
        int colon = body.indexOf(':');

        return (colon < 0 ? body : body.substring(0, colon)).toLowerCase(Locale.ROOT);
    }

    // the '>' of a tag, skipping quoted ones
    private static int tagEnd(String text,
                              int from) {
        boolean quoted = false;

        for (int i = from; i < text.length(); i++) {
            char c = text.charAt(i);

            if (c == '\'') {
                quoted = !quoted;
            } else if (c == '>' && !quoted) {
                return i;
            }
        }

        return -1;
    }

    private static String legacyName(String code) {
        return LEGACY.get(Character.toLowerCase(code.charAt(0)));
    }

    private static String escape(String text) {
        return MiniText.mini().escapeTags(text);
    }

    private static void collect(Component node,
                                StringBuilder text,
                                List<Component> foreign) {
        Style style = node.style();

        if (node instanceof TextComponent literal
                && style.font() == null
                && style.clickEvent() == null
                && style.hoverEvent() == null
                && style.insertion() == null) {
            text.append(literal.content().replace(String.valueOf(SLOT), ""));
            literal.children().forEach(child -> collect(child, text, foreign));
            return;
        }

        text.append(SLOT);
        foreign.add(node);
    }
}