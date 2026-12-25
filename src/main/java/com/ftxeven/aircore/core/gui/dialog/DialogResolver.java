package com.ftxeven.aircore.core.gui.dialog;

import com.ftxeven.aircore.core.condition.ConditionEvaluator;
import com.ftxeven.aircore.core.condition.ExprEvaluator;
import com.ftxeven.aircore.core.gui.config.DialogConfig;
import com.ftxeven.aircore.core.gui.config.Fonts;
import com.ftxeven.aircore.core.gui.config.GuiSettings;
import com.ftxeven.aircore.core.gui.config.ItemConfig.ClickType;
import com.ftxeven.aircore.core.gui.config.Props;
import com.ftxeven.aircore.core.gui.config.Schemas.BodyFields;
import com.ftxeven.aircore.core.gui.config.Schemas.ButtonFields;
import com.ftxeven.aircore.core.gui.config.Schemas.InputFields;
import com.ftxeven.aircore.core.gui.config.Schemas.ItemFields;
import com.ftxeven.aircore.core.gui.config.Schemas.LayerFields;
import com.ftxeven.aircore.core.gui.config.Tiered;
import com.ftxeven.aircore.core.gui.inventory.RenderEntry;
import com.ftxeven.aircore.core.gui.render.Items;
import com.ftxeven.aircore.core.message.Lines;
import com.ftxeven.aircore.util.Placeholders;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import static com.ftxeven.aircore.core.gui.dialog.ResolvedDialog.INPUT_PREFIX;

// the counterpart of Items#resolve: settles every 'priority' and 'hidden' against the placeholders
// and the values the inputs hold, and works out what each input is and holds
public final class DialogResolver {

    private static final int TEXT_WIDTH = 200;
    private static final int ITEM_SIZE = 16;
    private static final int BUTTON_WIDTH = 150;
    private static final int INPUT_WIDTH = 200;
    private static final int DEFAULT_MAX_LENGTH = 32;
    private static final int SLIDER_DECIMALS = 2;
    private static final int MAX_CANVAS_WIDTH = 1008;
    private static final int MAX_LAYERS = 1000; // on one canvas, every repeated copy counted

    private final ConditionEvaluator conditions;
    private final Items items;
    private final Consumer<String> warn;

    public DialogResolver(ConditionEvaluator conditions,
                          Items items,
                          Consumer<String> warn) {
        this.conditions = conditions;
        this.items = items;
        this.warn = warn;
    }

    // 'carried' holds the value each input had when the dialog was last shown or answered, by key: empty the first
    // time. 'errors' is a message per input that failed validation, shown at the end of the body
    public ResolvedDialog resolve(Player viewer,
                                  DialogSource source,
                                  Map<String, String> carried,
                                  Map<String, String> errors) {
        DialogConfig config = source.config();
        GuiSettings.Dialog settings = source.settings();
        Scope base = new Scope(viewer, source.guiId(), source.placeholders());
        Scope tiers = tierScope(base, config, carried);

        Map<String, String> values = new LinkedHashMap<>();
        List<ResolvedDialog.Input> inputs = new ArrayList<>();

        config.inputs().forEach((key, input) -> {
            Outcome outcome = readInput(key, input.type(), tiers.resolve(input.tiered()), base, carried, true);

            values.put(key, outcome.value());

            if (outcome.input() != null) {
                inputs.add(outcome.input());
            }
        });

        Scope scope = base.with(values);
        List<ResolvedDialog.Body> body = new ArrayList<>();
        int position = 0;

        for (Map.Entry<String, DialogConfig.Body> entry : config.body().entrySet()) {
            ResolvedDialog.Body resolved = readBody(entry.getKey(), position++, entry.getValue(), scope, source);

            if (resolved != null) {
                body.add(resolved);
            }
        }

        config.inputs().keySet().forEach(key -> {
            String error = errors.get(key);

            if (error != null) {
                body.add(new ResolvedDialog.Body.Text("error-" + key, List.of(error), TEXT_WIDTH));
            }
        });

        List<ResolvedDialog.Button> buttons = new ArrayList<>();
        int index = 0;

        for (Map.Entry<String, Tiered> entry : config.buttons().entrySet()) {
            ResolvedDialog.Button button = readButton(
                    "button." + index++, entry.getKey(), entry.getValue(), scope, source);

            if (button != null) {
                buttons.add(button);
            }
        }

        ResolvedDialog.Button exit = config.exit() != null
                ? readButton(ResolvedDialog.Button.EXIT, "exit", config.exit(), scope, source)
                : null;

        return new ResolvedDialog(
                source.guiId(),
                config.type(),
                config.columns(),
                settings.title(),
                settings.canClose(),
                settings.afterAction(),
                settings.trimLore(),
                source.openTick(),
                body,
                inputs,
                buttons,
                exit,
                values,
                scope.placeholders,
                display(source.placeholders(), config, values),
                source.flagResolver()
        );
    }

    // what an input's own conditions see
    private Scope tierScope(Scope base,
                            DialogConfig config,
                            Map<String, String> carried) {
        if (config.inputs().values().stream().noneMatch(input -> input.tiered().hasTiers())) {
            return base;
        }

        Map<String, String> seeds = new LinkedHashMap<>();

        config.inputs().forEach((key, input) ->
                seeds.put(key, readInput(key, input.type(), input.tiered().base(), base, carried, false).value()));

        return base.with(seeds);
    }

    private static Map<String, String> display(Map<String, String> sourcePlaceholders,
                                               DialogConfig config,
                                               Map<String, String> values) {
        Map<String, String> display = new LinkedHashMap<>(sourcePlaceholders);

        values.forEach((key, value) -> display.put(
                INPUT_PREFIX + key,
                config.inputs().get(key).type() == DialogConfig.ControlType.TEXT ? Placeholders.typed(value) : value
        ));

        return display;
    }

    // Body

    private ResolvedDialog.@Nullable Body readBody(String name,
                                                   int position,
                                                   DialogConfig.Body body,
                                                   Scope scope,
                                                   DialogSource source) {
        Props props = scope.resolve(body.tiered());

        if (props.is(BodyFields.HIDDEN)) {
            return null;
        }

        Function<String, String> flags = source.flagResolver();

        return switch (body.type()) {
            case TEXT -> new ResolvedDialog.Body.Text(
                    name,
                    Lines.gate(props.get(BodyFields.TEXT, List.of()), flags),
                    props.get(BodyFields.WIDTH, TEXT_WIDTH));
            case ITEM -> readItem(name, props, flags);
            case CANVAS -> readCanvas(name, position, body, props, scope, source);
        };
    }

    private ResolvedDialog.Body readItem(String name, Props props, Function<String, String> flags) {
        DialogConfig.Description description = props.get(BodyFields.DESCRIPTION);

        ResolvedDialog.Body.Description text = description != null && description.text() != null
                ? new ResolvedDialog.Body.Description(
                Lines.gate(description.text(), flags),
                description.width() != null ? description.width() : TEXT_WIDTH)
                : null;

        return new ResolvedDialog.Body.Item(
                name,
                props,
                text,
                !Boolean.FALSE.equals(props.get(BodyFields.SHOW_DECORATIONS)),
                !props.is(ItemFields.HIDE_TOOLTIP),
                props.get(BodyFields.ITEM_WIDTH, ITEM_SIZE),
                props.get(BodyFields.HEIGHT, ITEM_SIZE)
        );
    }

    // Canvas

    // what layers are placed relative to: the canvas itself, or one copy of a layer
    private record Spot(String id,
                        String name,
                        int x,
                        int y,
                        Map<String, String> vars) {
    }

    // what every layer of the canvas being settled shares
    private record Painting(DialogSource source,
                            Scope scope,
                            List<ResolvedDialog.Layer> painted) {
    }

    private ResolvedDialog.@Nullable Body readCanvas(String name,
                                                     int position,
                                                     DialogConfig.Body body,
                                                     Props props,
                                                     Scope scope,
                                                     DialogSource source) {
        List<Integer> size = scope.numbers(props.get(BodyFields.SIZE));

        if (size.size() != 2 || size.get(0) < 1 || size.get(0) > MAX_CANVAS_WIDTH || size.get(1) < 1) {
            warn.accept("Canvas '" + name + "' in GUI '" + scope.guiId + "' needs 'size: [width, height]', "
                    + "the width up to " + MAX_CANVAS_WIDTH);
            return null;
        }

        Painting painting = new Painting(source, scope, new ArrayList<>());
        paint(body.layers(), new Spot("canvas." + position, name, 0, 0, Map.of()), painting);

        return new ResolvedDialog.Body.Canvas(
                name, size.get(0), size.get(1), props.get(BodyFields.FONT, Fonts.DEFAULT), painting.painted());
    }

    // adds every copy of the layers to the canvas, each before what is inside it
    private void paint(Map<String, DialogConfig.Layer> layers,
                       Spot parent,
                       Painting painting) {
        int number = 0;

        for (Map.Entry<String, DialogConfig.Layer> entry : layers.entrySet()) {
            DialogConfig.Layer layer = entry.getValue();
            String id = parent.id() + "." + number++;
            String name = parent.name() + "." + entry.getKey();

            Scope outer = painting.scope().and(parent.vars());
            List<Integer> repeat = outer.numbers(outer.resolve(layer.tiered()).get(LayerFields.REPEAT));
            int columns = repeat.isEmpty() ? 1 : Math.clamp(repeat.getFirst(), 0, MAX_LAYERS);
            int rows = repeat.size() < 2 ? 1 : Math.clamp(repeat.get(1), 0, MAX_LAYERS);

            for (int i = 0; i < Math.min(columns * rows, MAX_LAYERS); i++) {
                if (painting.painted().size() >= MAX_LAYERS) {
                    warn.accept("'" + name + "' in GUI '" + outer.guiId + "' takes its canvas past "
                            + MAX_LAYERS + " layers, the rest aren't drawn");
                    return;
                }

                Map<String, String> vars = new HashMap<>(parent.vars());

                if (!repeat.isEmpty()) {
                    count(vars, "index", i + 1);
                    count(vars, "column", i % columns + 1);
                    count(vars, "row", i / columns + 1);
                }

                Spot spot = new Spot(repeat.isEmpty() ? id : id + "_" + i, name, parent.x(), parent.y(), vars);
                paintCopy(layer, spot, i % columns, i / columns, painting);
            }
        }
    }

    // one copy of a layer. 'spot' holds where its parent is, 'column' and 'row' which copy of the repeat it is
    private void paintCopy(DialogConfig.Layer layer,
                           Spot spot,
                           int column,
                           int row,
                           Painting painting) {
        DialogSource source = painting.source();
        Map<String, String> vars = spot.vars();
        Scope scope = painting.scope().and(vars);
        Props props = scope.resolve(layer.tiered());

        String name = spot.name();
        String from = props.get(BodyFields.SOURCE);
        ResolvedDialog.Sourced sourced = null;

        // what the screen holds by that name joins the layer's placeholders, which its own tiers then see
        if (from != null) {
            String key = scope.apply(from);
            sourced = readSource(key, scope.viewer, source);

            if (sourced == null) {
                return;
            }

            name += "#" + key;
            vars = new HashMap<>(vars);
            vars.putAll(sourced.entry().placeholders());
            scope = painting.scope().and(vars);
            props = scope.resolve(layer.tiered());
        }

        if (props.is(ButtonFields.HIDDEN)) {
            return;
        }

        List<Integer> at = scope.numbers(props.get(LayerFields.AT));
        List<Integer> size = scope.numbers(props.get(BodyFields.SIZE));
        List<Integer> gap = scope.numbers(props.get(LayerFields.GAP));

        int width = size.size() == 2 ? size.get(0) : 0;
        int height = size.size() == 2 ? size.get(1) : 0;
        int gapX = gap.isEmpty() ? 0 : gap.getFirst();
        int gapY = gap.size() < 2 ? gapX : gap.get(1);
        int x = spot.x() + (at.size() == 2 ? at.get(0) : 0) + column * (width + gapX);
        int y = spot.y() + (at.size() == 2 ? at.get(1) : 0) + row * (height + gapY);

        // what the layer writes itself goes on top of what the screen drew
        Function<String, String> flags = sourced != null ? sourced.entry().flags() : source.flagResolver();
        Items.Resolved drawn = sourced != null ? sourced.resolved() : null;
        List<String> actions = drawn != null ? drawn.actions().getOrDefault(ClickType.LEFT, List.of()) : List.of();

        painting.painted().add(new ResolvedDialog.Layer(
                spot.id(),
                name,
                x,
                y,
                width,
                height,
                props.get(LayerFields.GLYPH),
                Lines.gate(props.get(BodyFields.TEXT, List.of()), flags),
                props.get(LayerFields.ALIGN, DialogConfig.Align.LEFT),
                props.get(BodyFields.FONT),
                Lines.gate(props.get(ButtonFields.TOOLTIP, List.of()), flags),
                props.get(ButtonFields.ACTIONS, actions),
                props.get(ButtonFields.COOLDOWN, drawn != null ? drawn.cooldown() : 0.0),
                props.get(ButtonFields.COOLDOWN_MESSAGE, drawn != null ? drawn.cooldownMessage() : null),
                vars,
                sourced
        ));

        paint(layer.layers(), new Spot(spot.id(), name, x, y, vars), painting);
    }

    // what the screen draws as 'name', null when it has nothing by that name
    private ResolvedDialog.@Nullable Sourced readSource(String name,
                                                        Player viewer,
                                                        DialogSource source) {
        RenderEntry entry = source.entries().apply(name);
        Items.Resolved resolved = entry != null
                ? items.resolve(entry.template(), viewer, entry.placeholders(), entry.flags(), source.openTick(),
                entry.baseItem())
                : null;

        return resolved != null ? new ResolvedDialog.Sourced(entry, resolved) : null;
    }

    // a copy's '%index%', '%column%' or '%row%'. What a repeat around it set moves to '%parent_<name>%', and so on out
    private static void count(Map<String, String> vars,
                              String name,
                              int number) {
        String pushed = String.valueOf(number);

        for (String key = name; pushed != null; key = "parent_" + key) {
            pushed = vars.put(key, pushed);
        }
    }

    // Inputs

    private Outcome readInput(String key,
                              DialogConfig.ControlType type,
                              Props props,
                              Scope scope,
                              Map<String, String> carried,
                              boolean report) {
        boolean hidden = props.is(InputFields.HIDDEN);

        String previous = hidden ? null : carried.get(key);

        return switch (type) {
            case TEXT -> readText(key, props, hidden, scope, previous);
            case BOOLEAN -> readBoolean(key, props, hidden, scope, previous);
            case SELECT -> readSelect(key, props, hidden, scope, previous);
            case SLIDER -> readSlider(key, props, hidden, scope, previous, report);
        };
    }

    private Outcome readText(String key,
                             Props props,
                             boolean hidden,
                             Scope scope,
                             @Nullable String previous) {
        DialogConfig.Multiline multiline = props.get(InputFields.MULTILINE);
        boolean multi = multiline != null;
        Integer maxLines = multi ? multiline.maxLines() : null;
        Integer height = multi ? multiline.height() : null;
        int maxLength = props.get(InputFields.MAX_LENGTH, DEFAULT_MAX_LENGTH);
        String initial = props.get(InputFields.INITIAL);

        String source = previous != null ? previous : initial != null ? scope.apply(initial) : "";
        String value = ResolvedDialog.Input.Text.clean(source, multi, maxLines, maxLength);

        if (hidden) {
            return new Outcome(null, value);
        }

        return new Outcome(
                new ResolvedDialog.Input.Text(
                        key,
                        label(props),
                        !Boolean.FALSE.equals(props.get(InputFields.LABEL_VISIBLE)),
                        props.get(InputFields.WIDTH, INPUT_WIDTH),
                        value,
                        maxLength,
                        multi,
                        maxLines,
                        height,
                        readValidation(props.get(InputFields.VALIDATE), scope)
                ),
                value
        );
    }

    private Outcome readBoolean(String key,
                                Props props,
                                boolean hidden,
                                Scope scope,
                                @Nullable String previous) {
        String onTrue = props.get(InputFields.ON_TRUE, "true");
        String onFalse = props.get(InputFields.ON_FALSE, "false");
        String initial = props.get(InputFields.INITIAL);

        // Anything but 'true' from a placeholder counts as unchecked
        boolean checked = previous != null
                ? previous.equals(onTrue)
                : initial != null && "true".equalsIgnoreCase(scope.apply(initial).trim());

        String value = checked ? onTrue : onFalse;

        if (hidden) {
            return new Outcome(null, value);
        }

        return new Outcome(new ResolvedDialog.Input.Bool(key, label(props), checked, onTrue, onFalse), value);
    }

    private Outcome readSelect(String key,
                               Props props,
                               boolean hidden,
                               Scope scope,
                               @Nullable String previous) {
        Map<String, String> options = props.get(InputFields.OPTIONS, Map.of());
        String first = options.keySet().iterator().next();
        String initialText = props.get(InputFields.INITIAL);
        String initial = initialText != null ? scope.apply(initialText).trim() : first;

        if (!options.containsKey(initial)) {
            initial = first;
        }

        String selected = previous != null && options.containsKey(previous) ? previous : initial;

        if (hidden) {
            return new Outcome(null, selected);
        }

        return new Outcome(
                new ResolvedDialog.Input.Select(
                        key,
                        label(props),
                        !Boolean.FALSE.equals(props.get(InputFields.LABEL_VISIBLE)),
                        props.get(InputFields.WIDTH, INPUT_WIDTH),
                        options,
                        selected
                ),
                selected
        );
    }

    private Outcome readSlider(String key,
                               Props props,
                               boolean hidden,
                               Scope scope,
                               @Nullable String previous,
                               boolean report) {
        Double min = scope.number(props.get(InputFields.MIN));
        Double max = scope.number(props.get(InputFields.MAX));
        Double step = readStep(key, props.get(InputFields.STEP), scope, report && !hidden);
        Double initial = scope.number(props.get(InputFields.INITIAL));
        int decimals = step != null ? decimalsOf(step) : SLIDER_DECIMALS;

        if (hidden) {
            Double value = initial != null ? initial : min;
            return new Outcome(null, value != null ? ResolvedDialog.Input.Slider.format(value, decimals) : "");
        }

        if (min == null || max == null) {
            if (report) {
                warn.accept("The 'min' or 'max' of slider '" + key + "' in GUI '" + scope.guiId
                        + "' isn't a number, it won't be shown");
            }

            return new Outcome(null, "");
        }

        if (max < min) {
            return new Outcome(null, "");
        }

        if (max.doubleValue() == min.doubleValue()) {
            return new Outcome(null, ResolvedDialog.Input.Slider.format(min, decimals));
        }

        Double carried = DialogConfig.number(previous);
        Double source = carried != null ? carried : initial;

        double start = source != null
                ? ResolvedDialog.Input.Slider.snap(source, min, max, step, decimals)
                : step != null
                  ? min
                  : ResolvedDialog.Input.Slider.snap((min + max) / 2, min, max, null, decimals);

        return new Outcome(
                new ResolvedDialog.Input.Slider(
                        key,
                        label(props),
                        props.get(InputFields.WIDTH, INPUT_WIDTH),
                        props.get(InputFields.LABEL_FORMAT),
                        min,
                        max,
                        step,
                        decimals,
                        start
                ),
                ResolvedDialog.Input.Slider.format(start, decimals)
        );
    }

    private @Nullable Double readStep(String key,
                                      @Nullable String raw,
                                      Scope scope,
                                      boolean report) {
        if (raw == null) {
            return null;
        }

        Double step = scope.number(raw);

        if (step == null || step <= 0) {
            if (report) {
                warn.accept("The 'step' of slider '" + key + "' in GUI '" + scope.guiId
                        + "' isn't a positive number, ignoring it");
            }

            return null;
        }

        return step;
    }

    private static int decimalsOf(double step) {
        return Math.clamp(BigDecimal.valueOf(step).stripTrailingZeros().scale(), 0, 6);
    }

    private ResolvedDialog.Input.@Nullable Validation readValidation(DialogConfig.@Nullable Validate validate,
                                                                     Scope scope) {
        if (validate == null) {
            return null;
        }

        Pattern pattern = null;
        boolean broken = false;

        if (validate.pattern() != null) {
            try {
                pattern = Pattern.compile(scope.apply(validate.pattern()));
            } catch (PatternSyntaxException e) {
                broken = true;
            }
        }

        return new ResolvedDialog.Input.Validation(
                validate.required(),
                pattern,
                broken,
                validate.number(),
                bound(validate.min(), "min", scope),
                bound(validate.max(), "max", scope),
                validate.error() // filled when it is shown, once
        );
    }

    private @Nullable Double bound(@Nullable String raw, String name, Scope scope) {
        if (raw == null) {
            return null;
        }

        Double bound = scope.number(raw);

        if (bound == null) {
            warn.accept("The '" + name + "' of a validation in GUI '" + scope.guiId + "' isn't a number, ignoring it");
        }

        return bound;
    }

    // Buttons

    private ResolvedDialog.@Nullable Button readButton(String id,
                                                       String name,
                                                       Tiered button,
                                                       Scope scope,
                                                       DialogSource source) {
        Props props = scope.resolve(button);

        if (props.is(ButtonFields.HIDDEN)) {
            return null;
        }

        List<String> written = props.get(ButtonFields.TOOLTIP);
        List<String> tooltip = written != null ? Lines.gate(written, source.flagResolver()) : List.of();

        return new ResolvedDialog.Button(
                id,
                name,
                props.get(ButtonFields.LABEL, ""),
                tooltip,
                props.get(ButtonFields.WIDTH, BUTTON_WIDTH),
                props.get(ButtonFields.ACTIONS, List.of()),
                scope.applyNullable(props.get(ButtonFields.URL)),
                scope.applyNullable(props.get(ButtonFields.COPY)),
                scope.applyNullable(props.get(ButtonFields.SUGGEST)),
                props.is(ButtonFields.VALIDATE),
                props.get(ButtonFields.COOLDOWN, 0.0),
                props.get(ButtonFields.COOLDOWN_MESSAGE)
        );
    }

    // Helpers

    private static String label(Props props) {
        return props.get(InputFields.LABEL, "");
    }

    private record Outcome(ResolvedDialog.@Nullable Input input,
                           String value
    ) {
    }

    private final class Scope {

        private final Player viewer;
        private final String guiId;
        private final Map<String, String> placeholders;
        private final Function<String, String> resolver;

        private Scope(Player viewer,
                      String guiId,
                      Map<String, String> placeholders) {
            this.viewer = viewer;
            this.guiId = guiId;
            this.placeholders = placeholders;
            this.resolver = Placeholders.resolver(viewer, placeholders);
        }

        private Scope with(Map<String, String> values) {
            Map<String, String> merged = new HashMap<>(placeholders);

            values.forEach((key, value) -> merged.put(INPUT_PREFIX + key, value));

            return new Scope(viewer, guiId, merged);
        }

        private Scope and(Map<String, String> vars) {
            if (vars.isEmpty()) {
                return this;
            }

            Map<String, String> merged = new HashMap<>(placeholders);
            merged.putAll(vars);

            return new Scope(viewer, guiId, merged);
        }

        private String apply(String text) {
            return Placeholders.apply(viewer, text, placeholders);
        }

        private @Nullable String applyNullable(@Nullable String text) {
            return text != null ? apply(text) : null;
        }

        // a number or arithmetic, once its placeholders are filled. Null when it is neither
        private @Nullable Double number(@Nullable String raw) {
            if (raw == null) {
                return null;
            }

            double value = ExprEvaluator.calculate(apply(raw));
            return Double.isFinite(value) ? value : null;
        }

        // the whole numbers of a '[x, y]' field. Empty when it isn't written or one of them isn't a number
        private List<Integer> numbers(@Nullable List<String> raw) {
            if (raw == null) {
                return List.of();
            }

            List<Integer> numbers = new ArrayList<>(raw.size());

            for (String value : raw) {
                Double number = number(value);

                if (number == null) {
                    warn.accept("'" + value + "' in GUI '" + guiId + "' isn't a number");
                    return List.of();
                }

                numbers.add((int) Math.round(number));
            }

            return numbers;
        }

        private Props resolve(Tiered tiered) {
            return tiered.resolve(required -> conditions.evaluate(required, resolver));
        }
    }
}