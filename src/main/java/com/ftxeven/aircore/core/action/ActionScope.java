package com.ftxeven.aircore.core.action;

import com.ftxeven.aircore.util.Messenger;
import com.ftxeven.aircore.util.Placeholders;
import org.bukkit.command.CommandSender;

import java.util.Map;
import java.util.function.Function;
import java.util.logging.Logger;

// what a run of actions knows about where it happens
public interface ActionScope {

    CommandSender sender();

    Messenger messenger();

    Logger logger();

    // what conditions and commands read
    Map<String, String> placeholders();

    // the same, with typed values made safe to render
    Map<String, String> display();

    // answers the =flag prefixes of a line
    Function<String, String> flagResolver();

    // where this runs, for log messages
    String origin();

    default Function<String, String> placeholderResolver() {
        return Placeholders.resolver(sender(), placeholders());
    }

    default String resolve(String text) {
        return Placeholders.apply(sender(), text, placeholders());
    }

    // ticks per unit of the times written for a title or bossbar
    default int ticksPerUnit() {
        return 1;
    }

    // something that had to be waited for is done
    default void onSettled() {
    }
}