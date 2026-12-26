package com.ftxeven.aircore.gui.action;

import com.ftxeven.aircore.core.action.ActionHandler;
import com.ftxeven.aircore.core.gui.action.ActionContext;
import com.ftxeven.aircore.core.gui.action.Actions;
import com.ftxeven.aircore.service.Denial;
import com.ftxeven.aircore.service.Notices;

import java.util.Map;

// '[confirm:key]': checks the click may go ahead, then opens the screen that asks the player to confirm it
final class ConfirmGates {

    sealed interface Check {

        // nothing to confirm: the action runs now, and reports its own problems
        Check SKIP = new Skip();

        static Check ask(String guiId) {
            return new Ask(guiId, Map.of());
        }

        static Check ask(String guiId, Map<String, Object> attributes) {
            return new Ask(guiId, attributes);
        }

        static Check deny(Denial denial) {
            return new Deny(denial);
        }

        record Ask(String guiId, Map<String, Object> attributes) implements Check {
        }

        record Deny(Denial denial) implements Check {
        }

        record Skip() implements Check {
        }
    }

    @FunctionalInterface
    interface Gate {
        Check check(ActionContext context, Map<String, String> args);
    }

    private final Notices notices;

    ConfirmGates(Notices notices) {
        this.notices = notices;
    }

    void register(Actions actions,
                  String key,
                  ActionHandler<? super ActionContext> action,
                  Gate gate) {
        actions.registerConfirmable(key, action, (context, raw) -> {
            switch (gate.check(context, GuiActions.args(context, raw))) {
                case Check.Ask(var guiId, var attributes) -> GuiActions.open(context, guiId, "", attributes);
                case Check.Deny(var denial) -> notices.send(context.viewer(), denial);
                case Check.Skip() -> action.execute(context, raw);
            }
        });
    }
}