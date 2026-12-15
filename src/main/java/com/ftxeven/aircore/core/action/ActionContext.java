package com.ftxeven.aircore.core.action;

import com.ftxeven.aircore.util.Messenger;
import org.bukkit.command.CommandSender;

import java.util.Map;
import java.util.function.Function;
import java.util.logging.Logger;

public interface ActionContext {

    CommandSender sender();

    Messenger messenger();

    Map<String, String> placeholders();

    // key -> value lookup behind conditions
    Function<String, String> placeholderResolver();

    // flag name -> "true"/"false" lookup behind the =flag / !=flag line prefixes
    Function<String, String> flagResolver();

    Logger logger();

    // where the running action list is written, for log messages
    String origin();

    // expands %placeholders% in a piece of text for this context
    String resolve(String text);

    // ticks in one written time unit: 1 where configs write ticks (GUIs), 20 where they write seconds (commands)
    default double ticksPerUnit() {
        return 1;
    }

    // called after an action ran on a later tick, so a surface that renders state can redraw
    default void afterDeferred() {
    }
}