package com.ftxeven.aircore.command;

import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.core.gui.OpenOptions;
import com.ftxeven.aircore.core.gui.render.Lines;
import com.ftxeven.aircore.gui.PluginGuiManager;
import com.ftxeven.aircore.gui.action.ActionSupport;
import com.ftxeven.aircore.service.ServiceManager;
import com.ftxeven.aircore.util.TimeFormatter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

// the GUIs commands open, and the confirmations that go through them
public final class Screens {

    private final PluginGuiManager guis;
    private final ConfigManager configs;
    private final ServiceManager services;
    private final Feedback feedback;

    public Screens(PluginGuiManager guis,
                   ConfigManager configs,
                   ServiceManager services,
                   Feedback feedback) {
        this.guis = guis;
        this.configs = configs;
        this.services = services;
        this.feedback = feedback;
    }

    public boolean enabled(String guiId) {
        return ActionSupport.guiEnabled(guis.guis(), guiId);
    }

    // null when off, for openers that read that as "no layout"
    public @Nullable String idIfEnabled(String guiId) {
        return enabled(guiId) ? guiId : null;
    }

    // false when that GUI is off, so the caller can fall back
    public boolean open(Player viewer,
                        Screen screen) {
        if (!enabled(screen.id())) {
            return false;
        }

        guis.guis().open(
                viewer,
                screen.id(),
                new LinkedHashMap<>(screen.placeholders()),
                new OpenOptions(screen.flags(), screen.attributes(), OpenOptions.Kind.ENTRY, List.of())
        );
        return true;
    }

    // asks in the GUI, or goes straight through when it is off
    public void confirm(Player viewer,
                        Screen screen,
                        Runnable proceed) {
        if (!open(viewer, screen)) {
            proceed.run();
        }
    }

    // asks in the GUI, or in chat when it is off, where running the same thing again confirms
    public void confirm(Player player,
                        boolean required,
                        Request request,
                        Screen screen,
                        Supplier<Optional<Runnable>> refusal,
                        Runnable proceed) {
        if (!required) {
            proceed.run();
            return;
        }

        Optional<Object> pending = services.confirmations().confirm(player.getUniqueId(), request.type());

        if (pending.filter(request.key()::equals).isPresent()) {
            proceed.run();
            return;
        }

        Optional<Runnable> refused = refusal.get();

        if (refused.isPresent()) {
            refused.get().run();
            return;
        }

        if (open(player, screen)) {
            return;
        }

        services.confirmations().request(
                player,
                request.type(),
                request.timeoutSeconds(),
                request.key(),
                () -> feedback.send(player, request.expiredKey(), screen.placeholders())
        );

        Map<String, String> placeholders = new LinkedHashMap<>(screen.placeholders());
        placeholders.put("timeout", TimeFormatter.duration(
                Duration.ofSeconds(request.timeoutSeconds()),
                configs.main().formatting(),
                configs.lang()
        ));
        feedback.send(player, request.askKey(), placeholders);
    }

    // Types

    public record Screen(String id,
                         Map<String, Object> attributes,
                         Map<String, String> placeholders,
                         Function<String, String> flags) {

        public static Screen of(String id) {
            return new Screen(id, Map.of(), Map.of(), Lines.NO_FLAGS);
        }
    }

    // what a chat confirmation waits for: the same 'key' again before the timeout
    public record Request(String type,
                          Object key,
                          int timeoutSeconds,
                          String askKey,
                          String expiredKey) {}
}