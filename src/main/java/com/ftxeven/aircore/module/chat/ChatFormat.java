package com.ftxeven.aircore.module.chat;

import com.ftxeven.aircore.module.ModuleContext;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// how a chat line looks: the group's format, inside the channel's, with <temp:...> expanded
final class ChatFormat {

    private static final String UNFORMATTED = "<gray>%player%<dark_gray>: <white><message>";
    private static final Pattern TEMPLATE = Pattern.compile("<temp:([a-zA-Z0-9_-]+)((?::[^:>]*)*)>");
    private static final Pattern ARG = Pattern.compile("\\{(\\d+)}");

    private final ModuleContext context;
    private final ChatConfig config;
    private final Map<String, String> cache = new ConcurrentHashMap<>();
    private final AtomicBoolean warned = new AtomicBoolean();

    ChatFormat(ModuleContext context) {
        this.context = context;
        this.config = context.configs().chat();
    }

    // placeholders still in, <message> where the typed text goes
    String template(Player speaker,
                    @Nullable ChatConfig.Channel channel) {
        ChatConfig.Format format = config.format();

        if (!format.enabled()) {
            return UNFORMATTED;
        }

        String group = context.groups().pick(format.groups(), speaker);

        if (group == null) {
            if (warned.compareAndSet(false, true)) {
                context.logger().warning("No _DEFAULT_ entry in format.groups (modules/chat.yml), "
                        + "chat shows only the message until this is fixed");
            }

            group = "%message%";
        }

        String raw = channel != null && !channel.format().isBlank()
                ? channel.format().replace("%group_format%", group)
                : group;

        return cache.computeIfAbsent(raw, line -> expand(line, new HashSet<>()).replace("%message%", "<message>"));
    }

    void reset() {
        cache.clear();
        warned.set(false);
    }

    // templates may use other templates, 'used' stops cycles
    private String expand(String text,
                          Set<String> used) {
        return TEMPLATE.matcher(text).replaceAll(match -> {
            String name = match.group(1);
            String template = config.format().templates().get(name);

            if (template == null || !used.add(name)) {
                context.logger().warning("Unknown or self-referencing template '<temp:" + name
                        + ">' in modules/chat.yml");
                return "";
            }

            String[] args = match.group(2).isEmpty()
                    ? new String[0]
                    : match.group(2).substring(1).split(":", -1);
            String filled = ARG.matcher(template).replaceAll(arg -> {
                int index = Integer.parseInt(arg.group(1)) - 1;

                return Matcher.quoteReplacement(index >= 0 && index < args.length ? args[index] : arg.group());
            });
            String expanded = expand(filled, used);
            used.remove(name);

            return Matcher.quoteReplacement(expanded);
        });
    }
}