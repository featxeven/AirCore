package com.ftxeven.aircore.module.variables;

import com.ftxeven.aircore.command.Feedback;
import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.core.condition.ExprEvaluator;
import org.bukkit.command.CommandSender;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

// What an online player is told when someone else changes one of their variables: the 'by' lines of
// general.commands.variables
public final class VariableFeedback {

    private static final String BASE = "general.commands.variables.";

    private final ConfigManager configs;
    private final Feedback feedback;

    public VariableFeedback(ConfigManager configs,
                            Feedback feedback) {
        this.configs = configs;
        this.feedback = feedback;
    }

    // for a write that was applied, 'value' being what the variable holds now
    public void notifyOwner(CommandSender sender,
                            UUID owner,
                            String key,
                            VariableWrite write,
                            String value) {
        Map<String, String> placeholders = new LinkedHashMap<>();

        placeholders.put("variable", key);
        placeholders.put("value", value);

        switch (write) {
            case VariableWrite.Set ignored -> notifyWrite(sender, owner, "set", placeholders);
            case VariableWrite.Reset ignored -> notifyWrite(sender, owner, "reset", placeholders);
            case VariableWrite.Add add -> {
                placeholders.put("amount", ExprEvaluator.formatNumber(add.amount()));
                notifyWrite(sender, owner, "add", placeholders);
            }
            case VariableWrite.Subtract subtract -> {
                placeholders.put("amount", ExprEvaluator.formatNumber(-subtract.amount()));
                notifyWrite(sender, owner, "add", placeholders);
            }
            case VariableWrite.Toggle ignored ->
                    notifyToggle(sender, owner, Boolean.parseBoolean(value), Map.of("variable", key));
        }
    }

    // action: set, add or reset
    public void notifyWrite(CommandSender sender,
                            UUID owner,
                            String action,
                            Map<String, String> placeholders) {
        feedback.notifyTarget(sender, owner, configs.lang().get(BASE + action + ".by"), placeholders);
    }

    public void notifyToggle(CommandSender sender,
                             UUID owner,
                             boolean enabled,
                             Map<String, String> placeholders) {
        String state = enabled ? "enabled" : "disabled";

        feedback.notifyTarget(sender, owner, configs.lang().get(BASE + "toggle." + state + "-by"), placeholders);
    }
}