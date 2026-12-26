package com.ftxeven.aircore.gui.action;

import com.ftxeven.aircore.command.player.PlayerLookup;
import com.ftxeven.aircore.core.action.ActionHandler;
import com.ftxeven.aircore.core.gui.GuiManager;
import com.ftxeven.aircore.core.gui.GuiSession;
import com.ftxeven.aircore.core.action.ActionArgs;
import com.ftxeven.aircore.core.gui.action.ActionContext;
import com.ftxeven.aircore.core.gui.action.Actions;
import com.ftxeven.aircore.core.gui.action.CyclerAction;
import com.ftxeven.aircore.core.gui.action.PromptAction;
import com.ftxeven.aircore.core.gui.nav.Navigation;
import com.ftxeven.aircore.gui.GuiIds;
import com.ftxeven.aircore.gui.PluginGuiManager;
import com.ftxeven.aircore.gui.SessionKeys;
import com.ftxeven.aircore.gui.render.GuiCyclers;
import com.ftxeven.aircore.gui.screen.LeaderboardScreen;
import com.ftxeven.aircore.core.message.Placeholders;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

// Every '[key]' this plugin adds, and what they share
public final class GuiActions {

    private GuiActions() {
    }

    public static void register(PluginGuiManager guis) {
        Actions actions = guis.guis().actions();
        ConfirmGates gates = new ConfirmGates(guis.services().notices());
        PlayerLookup players = new PlayerLookup(guis.services().profiles(), guis.configs()::main);

        actions.register("filter", cycler(guis, GuiCyclers.Kind.FILTER))
                .register("sort", cycler(guis, GuiCyclers.Kind.SORT))
                .register("search_homes", search("search-homes", GuiIds.HOME_SEARCH))
                .register("search_worth", search("search-worth", GuiIds.WORTH_SEARCH))
                .register("search_leaderboard", searchLeaderboard(guis));

        new HomeActions(guis).register(actions, gates);
        new KitActions(guis).register(actions, gates);
        new TeleportActions(guis, players).register(actions, gates);
        new EconomyActions(guis, players).register(actions, gates);
        new InventoryActions(guis, players).register(actions, gates);
    }

    public static boolean enabled(GuiManager guis, String guiId) {
        return guis.definition(guiId).map(gui -> gui.settings().enabled()).orElse(false);
    }

    // '[filter] by:world|icon|category to:...' and '[sort] by:home|value to:...'
    private static ActionHandler<ActionContext> cycler(PluginGuiManager guis, GuiCyclers.Kind kind) {
        return new CyclerAction(kind.name().toLowerCase(Locale.ROOT)) {
            @Override
            protected @Nullable String attributeFor(String dimension) {
                GuiCyclers.Dimension found = GuiCyclers.find(kind, dimension);
                return found != null ? found.attribute() : null;
            }

            @Override
            protected @Nullable List<String> optionsFor(GuiSession session, String dimension) {
                GuiCyclers.Dimension found = GuiCyclers.find(kind, dimension);

                return found != null && found.offeredBy(guis.layouts().of(session))
                        ? List.copyOf(found.options(guis.configs()).keySet())
                        : null;
            }
        };
    }

    // '[search_<what>] <navigation params, query:<answer>>'
    private static ActionHandler<ActionContext> search(String prompt, String guiId) {
        return new PromptAction(prompt, guiId, "query",
                (context, answer) -> Optional.of(Map.of(SessionKeys.SEARCH_QUERY, answer.trim())));
    }

    private static ActionHandler<ActionContext> searchLeaderboard(PluginGuiManager guis) {
        ActionHandler<ActionContext> prompt = new PromptAction("search-leaderboard", GuiIds.LEADERBOARD_SEARCH, "query",
                (context, answer) -> board(guis, context).map(board -> Map.<String, Object>of(
                        SessionKeys.LEADERBOARD, board,
                        SessionKeys.SEARCH_QUERY, answer.trim())));

        return (context, args) -> {
            if (board(guis, context).isPresent()) {
                prompt.execute(context, args);
            } else {
                missing(context, "a leaderboard, and this GUI neither names one nor was opened from one");
            }
        };
    }

    private static Optional<String> board(PluginGuiManager guis, ActionContext context) {
        return Optional.ofNullable(
                LeaderboardScreen.boardOf(guis.layouts().of(context.session()), context.session()));
    }

    // Shared by the action classes

    // 'key:value' args, with placeholders applied to the values
    static Map<String, String> args(ActionContext context, String raw) {
        Map<String, String> args = ActionArgs.parse(raw);
        args.replaceAll((key, value) -> Placeholders.apply(context.viewer(), value, context.placeholders()));
        return args;
    }

    // 'id:', or else what the screen is about
    static @Nullable String id(ActionContext context, Map<String, String> args) {
        return args.getOrDefault("id", context.session().attribute(SessionKeys.ID, String.class));
    }

    static @Nullable String requireId(ActionContext context, Map<String, String> args) {
        String id = id(context, args);

        if (id == null) {
            missing(context, "'id:<name>'");
        }

        return id;
    }

    // 'target:', or else the name of the screen's target
    static @Nullable String targetName(ActionContext context, Map<String, String> args) {
        String name = args.get("target");

        if (name != null) {
            return name;
        }

        return context.session().target() != null ? context.placeholders().get("target_realname") : null;
    }

    // whose data the screen shows
    static UUID owner(ActionContext context) {
        UUID target = context.session().target();
        return target != null ? target : context.viewer().getUniqueId();
    }

    static boolean isOwn(ActionContext context) {
        return owner(context).equals(context.viewer().getUniqueId());
    }

    static void missing(ActionContext context, String what) {
        context.logger().warning("An action on " + context.origin() + " needs " + what + ", it did nothing");
    }

    // what is left for navigation once 'id:' is taken out
    static String withoutId(String raw) {
        return ActionArgs.split(raw.trim()).stream()
                .filter(token -> !token.startsWith("id:"))
                .collect(Collectors.joining(" "));
    }

    // Forward to 'guiId'. It starts on page 1 and keeps the target unless 'params' say otherwise
    static void open(ActionContext context,
                     String guiId,
                     String params,
                     Map<String, Object> attributes) {
        if (context.manager().definition(guiId).isEmpty()) {
            context.logger().warning("An action on " + context.origin() + " leads to GUI '" + guiId
                    + "', which isn't loaded");
            return;
        }

        Navigation.Params parsed = Navigation.parse("page:1 target:current " + params, context, null);

        Navigation.plan(context, parsed, guiId, context.guiId(), parsed.replace())
                .open(context, attributes);
    }
}