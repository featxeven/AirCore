package com.ftxeven.aircore.module.chat;

import com.ftxeven.aircore.config.MainConfig;
import com.ftxeven.aircore.util.MiniText;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.TextReplacementConfig;
import net.kyori.adventure.text.format.Style;
import org.bukkit.permissions.Permissible;

import java.util.Iterator;
import java.util.List;

public final class PlayerTextRenderer {

    // Stands in for a component the player didn't type
    private static final char SLOT = '\u0001';
    private static final String SLOT_TEXT = String.valueOf(SLOT);

    private PlayerTextRenderer() {
    }

    /**
     * Splits a message into the text the player typed and everything else in it.
     */
    public static String detach(Component message,
                                List<Component> foreign) {
        StringBuilder text = new StringBuilder();
        collect(message, text, foreign);

        return text.toString();
    }

    public static Component render(String rawInput,
                                   MainConfig.MessageFormat mode,
                                   Permissible sender) {
        String safe = PlayerInputSanitizer.sanitize(rawInput, mode, sender);

        try {
            return MiniText.mini().deserialize(safe);
        } catch (Exception e) {
            return Component.text(MiniText.mini().stripTags(safe));
        }
    }

    /**
     * Puts the components moved aside by {@link #detach} back into the slots they left;
     * call after every other step.
     */
    public static Component attach(Component rendered,
                                   List<Component> foreign) {
        if (foreign.isEmpty()) {
            return rendered;
        }

        Iterator<Component> remaining = foreign.iterator();

        return rendered.replaceText(TextReplacementConfig.builder()
                .matchLiteral(SLOT_TEXT)
                .replacement((match, builder) -> remaining.hasNext() ? remaining.next() : Component.empty())
                .build());
    }

    private static void collect(Component node,
                                StringBuilder text,
                                List<Component> foreign) {
        if (node instanceof TextComponent literal && isPlainText(literal.style())) {
            text.append(literal.content().replace(SLOT_TEXT, ""));

            for (Component child : literal.children()) {
                collect(child, text, foreign);
            }

            return;
        }

        text.append(SLOT);
        foreign.add(node);
    }

    private static boolean isPlainText(Style style) {
        return style.font() == null
                && style.clickEvent() == null
                && style.hoverEvent() == null
                && style.insertion() == null;
    }
}