package com.ftxeven.aircore.core.gui.dialog;

import com.ftxeven.aircore.core.gui.GuiSession;
import com.ftxeven.aircore.core.gui.config.DialogConfig;
import com.ftxeven.aircore.core.gui.config.GuiConfig;
import com.ftxeven.aircore.core.gui.config.GuiSettings;
import com.ftxeven.aircore.core.gui.inventory.RenderEntry;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;

// What a dialog is settled from: the configured dialog, what it is shown with, and the context of whoever shows it
public record DialogSource(String guiId,
                           DialogConfig config,
                           GuiSettings.Dialog settings,
                           Map<String, String> placeholders,
                           long openTick,
                           Function<String, String> flagResolver,
                           Function<String, @Nullable RenderEntry> entries
) {
    public DialogSource(String guiId,
                        DialogConfig config,
                        GuiSettings.Dialog settings,
                        Map<String, String> placeholders,
                        long openTick,
                        Function<String, String> flagResolver) {
        this(guiId, config, settings, placeholders, openTick, flagResolver, name -> null);
    }

    // null when the session's GUI has no dialog
    public static @Nullable DialogSource of(GuiSession session,
                                            Function<String, @Nullable RenderEntry> entries) {
        GuiConfig definition = session.definition();
        DialogConfig config = definition.dialog();

        if (config == null) {
            return null;
        }

        Map<String, String> placeholders = new LinkedHashMap<>(session.placeholders());

        config.state().keySet().forEach(key -> placeholders.put("state_" + key,
                config.state(key, session.attribute(DialogConfig.stateAttribute(key), String.class))));

        return new DialogSource(
                definition.id(),
                config,
                definition.settings().dialog(),
                placeholders,
                session.openTick(),
                session.flagResolver(),
                entries
        );
    }
}