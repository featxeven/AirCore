package com.ftxeven.aircore.core.gui.dialog;

import com.ftxeven.aircore.core.gui.render.Lines;
import com.ftxeven.aircore.core.message.Messenger;
import com.ftxeven.aircore.util.Placeholders;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.ObjectComponent;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

// Draws a CANVAS body as one text. Spacing characters of its font move the cursor to each layer along a line, and
// the '{shift}' copies of a font move it down within the line's 9 pixels
final class CanvasRenderer {

    private static final int LINE = 9;
    private static final int OBJECT_WIDTH = 8; // <head:...> and <sprite:...>
    private static final char BACKWARD = '\uF801'; // the first of 11 characters moving -1, -2, -4 ... -1024
    private static final char FORWARD = '\uF821';  // and of those moving 1, 2, 4 ... 1024
    private static final Key DEFAULT_FONT = Key.key("minecraft", "default");

    // the vanilla font's narrow and wide characters, by how far they move the cursor. Every other one moves it 6
    private static final Map<Integer, String> ADVANCES = Map.of(
            2, "!',.:;i|", 3, "l`", 4, " \"()*I[]t{}", 5, "<>fk", 7, "@~");

    private final Messenger messenger;
    private final Logger logger;
    private final Set<String> warned = ConcurrentHashMap.newKeySet();

    CanvasRenderer(Messenger messenger,
                   Logger logger) {
        this.messenger = messenger;
        this.logger = logger;
    }

    // one thing on one line: where it starts, how far it moves the cursor and what it draws
    private record Run(int x,
                       int advance,
                       Component drawn) {
    }

    // the canvas being drawn: its lines fill up as the layers are painted
    private record Painting(Player viewer,
                            ResolvedDialog dialog,
                            ResolvedDialog.Body.Canvas canvas,
                            DialogBuilder.ClickRoute route,
                            List<List<Run>> lines) {
    }

    Component render(Player viewer,
                     ResolvedDialog dialog,
                     ResolvedDialog.Body.Canvas canvas,
                     DialogBuilder.ClickRoute route) {
        List<List<Run>> lines = new ArrayList<>();

        for (int i = 0; i < Math.ceilDiv(canvas.height(), LINE); i++) {
            lines.add(new ArrayList<>());
        }

        Painting painting = new Painting(viewer, dialog, canvas, route, lines);
        canvas.layers().forEach(layer -> draw(painting, layer));

        Key spacing = font(canvas.font(), 0);

        return Component.join(JoinConfiguration.newlines(),
                lines.stream().map(runs -> row(runs, canvas.width(), spacing)).toList());
    }

    private void draw(Painting painting,
                      ResolvedDialog.Layer layer) {
        ResolvedDialog dialog = painting.dialog();
        Map<String, String> placeholders = new HashMap<>(dialog.display());
        placeholders.putAll(layer.vars());

        String font = layer.font() != null ? layer.font() : painting.canvas().font();
        HoverEvent<Component> hover = layer.tooltip().isEmpty()
                ? null
                : HoverEvent.showText(tooltip(painting.viewer(), dialog, layer.tooltip(), placeholders));
        boolean image = layer.glyph() != null && !layer.glyph().isBlank();

        if (image) {
            Component drawn = Component.text()
                    .font(font(font, layer.y()))
                    .color(NamedTextColor.WHITE)
                    .shadowColor(ShadowColor.none())
                    .append(messenger.renderLine(painting.viewer(), layer.glyph(), placeholders, dialog.openTick()))
                    .build();

            // a glyph moves the cursor one pixel past what it shows
            place(painting, layer.y(), new Run(layer.x(), layer.width() + 1, bind(painting, layer, drawn, hover)));
        }

        int y = layer.y();

        for (String written : layer.text()) {
            for (String part : Placeholders.apply(painting.viewer(), written, placeholders).split("\n", -1)) {
                if (!part.isEmpty()) {
                    Component line = messenger.renderLine(painting.viewer(), part, placeholders, dialog.openTick());
                    int width = width(line, false);
                    int x = layer.x() + switch (layer.align()) {
                        case LEFT -> 0;
                        case CENTER -> (layer.width() - width) / 2;
                        case RIGHT -> layer.width() - width;
                    };
                    Component drawn = Component.text().font(font(font, y)).append(line).build();

                    place(painting, y, new Run(x, width, bind(painting, layer, drawn, hover)));
                }

                y += LINE;
            }
        }

        boolean interactive = hover != null || !layer.actions().isEmpty();

        // with no glyph to click or hover, the box itself is: blank space on every line it touches
        if (!image && interactive && layer.width() > 0 && layer.height() > 0) {
            Component blank = space(layer.width(), font(painting.canvas().font(), 0));
            Component area = bind(painting, layer, blank, hover);
            int last = Math.floorDiv(layer.y() + layer.height() - 1, LINE);

            for (int line = Math.floorDiv(layer.y(), LINE); line <= last; line++) {
                place(painting, line * LINE, new Run(layer.x(), layer.width(), area));
            }
        }
    }

    private static Component bind(Painting painting,
                                  ResolvedDialog.Layer layer,
                                  Component drawn,
                                  @Nullable HoverEvent<Component> hover) {
        Component bound = painting.route().clickable(drawn, layer);

        return hover != null ? bound.hoverEvent(hover) : bound;
    }

    private void place(Painting painting,
                       int y,
                       Run run) {
        ResolvedDialog.Body.Canvas canvas = painting.canvas();
        int line = Math.floorDiv(y, LINE);

        if (line < 0 || line >= painting.lines().size()
                || run.x() < 0 || run.x() + run.advance() > canvas.width() + 1) {
            warn("A layer of canvas '" + canvas.name() + "' in GUI '" + painting.dialog().guiId()
                    + "' reaches outside its " + canvas.width() + "x" + canvas.height() + ", that part isn't drawn");
            return;
        }

        painting.lines().get(line).add(run);
    }

    // every line ends exactly at the canvas's width, so that the client centers them all alike
    private static Component row(List<Run> runs,
                                 int width,
                                 Key spacing) {
        TextComponent.Builder row = Component.text();
        int cursor = 0;

        for (Run run : runs) {
            row.append(space(run.x() - cursor, spacing)).append(run.drawn());
            cursor = run.x() + run.advance();
        }

        return row.append(space(width - cursor, spacing)).build();
    }

    private Component tooltip(Player viewer,
                              ResolvedDialog dialog,
                              List<String> lines,
                              Map<String, String> placeholders) {
        return Component.join(JoinConfiguration.newlines(), Lines.expand(viewer, lines, placeholders).stream()
                .map(line -> messenger.renderLine(viewer, line, placeholders, dialog.openTick()))
                .toList());
    }

    // '{shift}' names the pack's copy of a font that draws that many pixels below the top of a line
    private Key font(String written,
                     int y) {
        int shift = Math.floorMod(y, LINE);

        if (shift != 0 && !written.contains("{shift}")) {
            warn("Font '" + written + "' has no '{shift}', so it can only draw on multiples of 9 pixels");
        }

        String name = written.replace("{shift}", String.valueOf(shift));

        if (Key.parseable(name)) {
            return Key.key(name);
        }

        warn("Invalid font '" + name + "', using minecraft:default");
        return DEFAULT_FONT;
    }

    // moves the cursor either way, with every power of two up to 1024
    private static Component space(int pixels,
                                   Key font) {
        if (pixels == 0) {
            return Component.empty();
        }

        char first = pixels < 0 ? BACKWARD : FORWARD;
        StringBuilder moves = new StringBuilder();

        for (int bit = 10, left = Math.abs(pixels); bit >= 0; bit--) {
            while (left >= 1 << bit) {
                moves.append((char) (first + bit));
                left -= 1 << bit;
            }
        }

        return Component.text(moves.toString()).font(font);
    }

    // Measuring

    private int width(Component component,
                      boolean bold) {
        TextDecoration.State state = component.decoration(TextDecoration.BOLD);
        boolean heavy = state == TextDecoration.State.NOT_SET ? bold : state == TextDecoration.State.TRUE;

        int width = switch (component) {
            case TextComponent text -> text.content().codePoints()
                    .map(symbol -> advance(symbol) + (heavy ? 1 : 0))
                    .sum();
            case ObjectComponent ignored -> OBJECT_WIDTH;
            default -> {
                warn("'<lang:...>', '<key:...>' and the like can't be measured, don't use them on a canvas");
                yield 0;
            }
        };

        for (Component child : component.children()) {
            width += width(child, heavy);
        }

        return width;
    }

    private static int advance(int symbol) {
        // an accented letter is about as wide as its plain one
        int plain = Normalizer.normalize(Character.toString(symbol), Normalizer.Form.NFD).codePointAt(0);

        for (Map.Entry<Integer, String> entry : ADVANCES.entrySet()) {
            if (entry.getValue().indexOf(plain) >= 0) {
                return entry.getKey();
            }
        }

        return 6;
    }

    private void warn(String message) {
        if (warned.add(message)) {
            logger.warning(message);
        }
    }
}