package com.ftxeven.aircore.core.gui.config;

import org.bukkit.configuration.ConfigurationSection;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public record GuiConfig(String id,
                        @Nullable String role,
                        GuiSettings settings,
                        Map<String, ItemConfig> items,
                        @Nullable ConfigurationSection layout,
                        Map<String, ContextOverride> contexts,
                        Map<Integer, PageOverride> pages
) {

    public GuiConfig {
        items = Collections.unmodifiableMap(new LinkedHashMap<>(items));
        contexts = Map.copyOf(contexts);
        pages = Map.copyOf(pages);
    }

    public record ContextOverride(GuiSettings settings,
                                  Map<String, ItemConfig> items,
                                  @Nullable ConfigurationSection layout,
                                  Map<Integer, PageOverride> pages
    ) {

        public ContextOverride {
            items = Map.copyOf(items);
            pages = Map.copyOf(pages);
        }
    }

    public record PageOverride(GuiSettings settings,
                               Map<String, ItemConfig> items,
                               @Nullable ConfigurationSection layout
    ) {

        public PageOverride {
            items = Collections.unmodifiableMap(new LinkedHashMap<>(items));
        }
    }

    // The version of this GUI to show on the given page

    public GuiConfig forPage(int page) {
        PageOverride override = pages.get(page);

        return override == null
                ? this
                : new GuiConfig(id, role, override.settings(), override.items(), override.layout(), Map.of(), Map.of());
    }

    // Resolves what this GUI should look like given the chain of screens the player navigated
    // through to get here, oldest first, ending with the screen just left

    public GuiConfig effective(List<String> ancestorChain) {
        ContextOverride best = null;
        int bestLength = -1;

        for (Map.Entry<String, ContextOverride> entry : contexts.entrySet()) {
            String[] path = parseContextPath(entry.getKey());

            if (path.length > bestLength && matchesTail(ancestorChain, path)) {
                best = entry.getValue();
                bestLength = path.length;
            }
        }

        return best == null
                ? this
                : new GuiConfig(id, role, best.settings(), best.items(), best.layout(), Map.of(), best.pages());
    }

    private static String[] parseContextPath(String key) {
        return key.split("\\|");
    }

    private static boolean matchesTail(List<String> chain,
                                       String[] path) {
        if (path.length > chain.size()) {
            return false;
        }

        int offset = chain.size() - path.length;
        for (int i = 0; i < path.length; i++) {
            if (!chain.get(offset + i).equals(path[i])) {
                return false;
            }
        }

        return true;
    }
}