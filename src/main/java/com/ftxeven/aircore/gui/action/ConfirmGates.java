package com.ftxeven.aircore.gui.action;

import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.core.gui.action.Action;
import com.ftxeven.aircore.core.gui.action.ActionContext;
import com.ftxeven.aircore.core.gui.action.Actions;
import com.ftxeven.aircore.service.Eligibility;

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

        static Check deny(Eligibility.Denied denial) {
            return new Deny(denial);
        }

        record Ask(String guiId, Map<String, Object> attributes) implements Check {
        }

        record Deny(Eligibility.Denied denial) implements Check {
        }

        record Skip() implements Check {
        }
    }

    @FunctionalInterface
    interface Gate {
        Check check(ActionContext context, Map<String, String> args);
    }

    private final ConfigManager configs;

    ConfirmGates(ConfigManager configs) {
        this.configs = configs;
    }

    void register(Actions actions,
                  String key,
                  Action action,
                  Gate gate) {
        actions.registerConfirmable(key, action, (context, raw) -> {
            switch (gate.check(context, GuiActions.args(context, raw))) {
                case Check.Ask(var guiId, var attributes) -> GuiActions.open(context, guiId, "", attributes);
                case Check.Deny(var denial) -> denial.send(context.viewer(), configs, context.messenger());
                case Check.Skip() -> action.execute(context, raw);
            }
        });
    }
}