package com.ftxeven.aircore.command.player.utilities;

import com.ftxeven.aircore.command.Feedback;
import com.ftxeven.aircore.gui.GuiIds;
import com.ftxeven.aircore.core.util.Scheduler;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;

// every "/<command> [player]" that does something to a live player.
public enum PlayerAction {

    HEAL("heal", "utilities.heal", PlayerEffects::heal),
    FEED("feed", "utilities.feed", PlayerEffects::feed),
    KILL("kill", "utilities.kill", PlayerEffects::kill),
    CONDENSE("condense", "utilities.condense", PlayerEffects::condense),
    REPAIR("repair", "utilities.repair.held", "utilities.repair.errors.", PlayerEffects::repairHeld, null),
    REPAIR_ALL("repairall", "utilities.repair.inventory", "utilities.repair.errors.",
            PlayerEffects::repairAll, null),
    CLEAR_INVENTORY("clearinventory", "utilities.clear-inventory", "utilities.clear-inventory.errors.",
            PlayerEffects::clear, new Confirmation(GuiIds.CONFIRM_CLEARINVENTORY,
            GuiIds.CONFIRM_CLEARINVENTORY_ALL, PlayerEffects::hasItems));

    private final String commandKey;
    private final String lang;
    private final String errors;
    private final Function<Player, Optional<String>> effect;
    private final @Nullable Confirmation confirmation;

    PlayerAction(String commandKey,
                 String lang,
                 Function<Player, Optional<String>> effect) {
        this(commandKey, lang, lang + ".errors.", effect, null);
    }

    PlayerAction(String commandKey,
                 String lang,
                 String errors,
                 Function<Player, Optional<String>> effect,
                 @Nullable Confirmation confirmation) {
        this.commandKey = commandKey;
        this.lang = lang;
        this.errors = errors;
        this.effect = effect;
        this.confirmation = confirmation;
    }

    public String commandKey() {
        return commandKey;
    }

    public @Nullable Confirmation confirmation() {
        return confirmation;
    }

    // one player, on their own thread. 'onDone' runs only when something happened
    public void run(Feedback feedback,
                    CommandSender sender,
                    Player target,
                    boolean self,
                    Runnable onDone) {
        Scheduler.runEntity(target, () -> effect.apply(target).ifPresentOrElse(
                skipped -> feedback.refuse(sender, target.getUniqueId(), self, errors + skipped, Map.of()),
                () -> {
                    onDone.run();
                    feedback.announce(sender, target.getUniqueId(), self, true,
                            lang + ".self", lang + ".other", lang + ".by", Map.of());
                }));
    }

    public void runAll(Feedback feedback,
                       CommandSender sender,
                       Collection<Player> targets,
                       Runnable onDone) {
        targets.forEach(target -> Scheduler.runEntity(target, () -> {
            if (effect.apply(target).isEmpty()) {
                feedback.notifyTarget(sender, target.getUniqueId(), lang + ".by", Map.of());
            }
        }));
        onDone.run();
        feedback.send(sender, lang + ".all");
    }

    // the GUIs a player is asked in first. 'needed' skips it when there is nothing to lose
    public record Confirmation(String one,
                               String all,
                               Predicate<Player> needed) {}
}