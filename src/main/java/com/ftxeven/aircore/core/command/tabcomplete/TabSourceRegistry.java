package com.ftxeven.aircore.core.command.tabcomplete;

import com.ftxeven.aircore.core.command.DurationUnits;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public final class TabSourceRegistry {

    public static final String ONLINE_PLAYERS = "ONLINE_PLAYERS";

    private final Map<String, TabSource> sources = new ConcurrentHashMap<>();
    private final Set<String> regionBound = ConcurrentHashMap.newKeySet();

    public TabSourceRegistry register(String token,
                                      TabSource source) {
        sources.put(token.toUpperCase(Locale.ROOT), source);
        return this;
    }

    // for sources that read world or entity state
    public TabSourceRegistry registerRegionBound(String token,
                                                 TabSource source) {
        regionBound.add(token.toUpperCase(Locale.ROOT));
        return register(token, source);
    }

    public Optional<TabSource> find(String token) {
        return Optional.ofNullable(sources.get(token.toUpperCase(Locale.ROOT)));
    }

    public boolean isRegionBound(String token) {
        return regionBound.contains(token.toUpperCase(Locale.ROOT));
    }

    public static TabSourceRegistry withBuiltins(DurationUnits durationUnits) {
        return new TabSourceRegistry()
                .register(ONLINE_PLAYERS, (context, param) -> {
                    int cap = cap(param, Integer.MAX_VALUE);
                    List<String> names = new ArrayList<>();

                    for (Player player : Bukkit.getOnlinePlayers()) {
                        names.add(player.getName());
                    }

                    return filterAndCap(names, partial(context), cap);
                })
                .register("ACTIONS", (context, param) -> {
                    String base = context.basePermission();
                    if (base == null || base.isBlank()) {
                        return List.copyOf(context.actions().values());
                    }

                    List<String> allowed = new ArrayList<>(context.actions().size());
                    for (Map.Entry<String, String> entry : context.actions().entrySet()) {
                        String actionPermission = base + "." + entry.getKey();
                        boolean hasDedicatedNode = Bukkit.getPluginManager().getPermission(actionPermission) != null;

                        if (!hasDedicatedNode || context.sender().hasPermission(actionPermission)) {
                            allowed.add(entry.getValue());
                        }
                    }

                    return allowed;
                })
                .register("DURATION_UNITS", (context, param) -> durationUnits.keys(param));
    }

    public static int cap(String param,
                          int fallback) {
        if (param == null || param.isBlank()) {
            return fallback;
        }

        try {
            return Integer.parseInt(param.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    // the value currently being typed
    public static String partial(TabSource.Context context) {
        String[] args = context.args();
        return args.length > 0 ? args[args.length - 1] : "";
    }

    // filters candidates against what's typed BEFORE capping
    public static List<String> filterAndCap(List<String> candidates,
                                            String partial,
                                            int cap) {
        String lower = partial.toLowerCase(Locale.ROOT);
        List<String> matches = new ArrayList<>();

        for (String candidate : candidates) {
            if (matches.size() >= cap) {
                break;
            }

            if (candidate.toLowerCase(Locale.ROOT).startsWith(lower)) {
                matches.add(candidate);
            }
        }

        return matches;
    }
}