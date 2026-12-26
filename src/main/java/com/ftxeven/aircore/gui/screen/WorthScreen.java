package com.ftxeven.aircore.gui.screen;

import com.ftxeven.aircore.config.FilterConfig;
import com.ftxeven.aircore.core.gui.GuiSession;
import com.ftxeven.aircore.core.gui.config.Props;
import com.ftxeven.aircore.core.gui.config.Schemas.ItemFields;
import com.ftxeven.aircore.core.gui.config.Tiered;
import com.ftxeven.aircore.core.gui.inventory.RenderEntry;
import com.ftxeven.aircore.database.query.PageResult;
import com.ftxeven.aircore.gui.PluginGuiManager;
import com.ftxeven.aircore.gui.SessionKeys;
import com.ftxeven.aircore.gui.config.LayoutConfig;
import com.ftxeven.aircore.gui.config.LayoutConfig.Area;
import com.ftxeven.aircore.gui.config.LayoutConfig.Template;
import com.ftxeven.aircore.gui.render.GuiCyclers;
import com.ftxeven.aircore.gui.render.GuiFlags;
import com.ftxeven.aircore.gui.render.GuiPlaceholders;
import com.ftxeven.aircore.module.economy.worth.WorthCalculator;
import com.ftxeven.aircore.service.holding.HoldingKind;
import com.ftxeven.aircore.core.message.MiniText;
import org.bukkit.entity.Player;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

// What items are worth, whole or searched
public final class WorthScreen extends GuiScreen {

    private static final Pattern DIACRITICS = Pattern.compile("\\p{M}+");
    private static final String WORTH_LIST = "worth";

    private final boolean search;

    private WorthScreen(PluginGuiManager guis, boolean search) {
        super(guis);
        this.search = search;
    }

    public static WorthScreen list(PluginGuiManager guis) {
        return new WorthScreen(guis, false);
    }

    public static WorthScreen search(PluginGuiManager guis) {
        return new WorthScreen(guis, true);
    }

    @Override
    public void prepare(Player viewer, GuiSession session) {
        super.prepare(viewer, session);

        // what the viewer put aside to sell stays put while they look prices up
        HoldingScreen.hold(guis, viewer, session, HoldingKind.SELL, Set.of());
        session.flagResolver(GuiFlags.builder(viewer).build());

        String query = search
                ? Objects.requireNonNullElse(session.attribute(SessionKeys.SEARCH_QUERY, String.class), "")
                : "";

        if (search) {
            session.placeholders().put("query", MiniText.mini().escapeTags(query));
        }

        LayoutConfig layout = layout(session);
        List<WorthCalculator.Entry> catalog = modules.economy().worth().catalog(sort(session, layout));
        List<WorthCalculator.Entry> matching = matching(catalog, query);

        PageResult<WorthCalculator.Entry> page = PageResult.of(inCategory(session, layout, matching),
                session.page(), Math.max(1, pageSize(session, WORTH_LIST, Area.WORTH)));

        session.page(page.page());
        session.totalPages(page.totalPages());
        session.attribute(SessionKeys.PAGE_RESULT, page);
        session.placeholders().put("current", String.valueOf(page.totalResults()));
        session.placeholders().put("total", String.valueOf(catalog.size()));

        Map<String, Long> counts = new LinkedHashMap<>();
        configs.filter().worthCategories().forEach((id, category) ->
                counts.put(id, matching.stream().filter(entry -> belongs(category, entry)).count()));

        GuiCyclers.write(session, configs, layout, GuiCyclers.WORTH_CATEGORY, counts);
        GuiCyclers.write(session, configs, layout, GuiCyclers.WORTH_SORT, null);
    }

    @Override
    public void render(Player viewer, GuiSession session) {
        drawList(viewer, session, WORTH_LIST, Area.WORTH);
    }

    @Override
    public List<RenderEntry> entries(Player viewer, GuiSession session, String name) {
        Tiered template = layout(session).template(Template.WORTH);
        PageResult<?> page = session.attribute(SessionKeys.PAGE_RESULT, PageResult.class);

        if (!name.equals(WORTH_LIST) || template == null || page == null) {
            return List.of();
        }

        List<RenderEntry> entries = new ArrayList<>(page.items().size());

        for (Object item : page.items()) {
            if (item instanceof WorthCalculator.Entry entry) {
                Map<String, String> specific = new LinkedHashMap<>();
                GuiPlaceholders.formatWorth(specific, modules.economy().formatter(), entry);
                specific.put("material", entry.key());

                entries.add(new RenderEntry(
                        withMaterial(template, entry.key()),
                        null,
                        GuiPlaceholders.combine(session, specific),
                        GuiFlags.forWorth(viewer, entry),
                        entry.key(),
                        null));
            }
        }

        return entries;
    }

    private WorthCalculator.Sort sort(GuiSession session, LayoutConfig layout) {
        return GuiCyclers.WORTH_SORT.offeredBy(layout)
                ? GuiCyclers.worthSort(GuiCyclers.selected(session, configs, GuiCyclers.WORTH_SORT))
                : WorthCalculator.Sort.DEFAULT;
    }

    private List<WorthCalculator.Entry> matching(List<WorthCalculator.Entry> catalog, String query) {
        if (query.isBlank()) {
            return catalog;
        }

        String needle = fold(query);

        return catalog.stream()
                .filter(entry -> fold(MiniText.plain(configs.lang().item(entry.key()))).contains(needle))
                .toList();
    }

    private List<WorthCalculator.Entry> inCategory(GuiSession session,
                                                   LayoutConfig layout,
                                                   List<WorthCalculator.Entry> entries) {
        if (!GuiCyclers.WORTH_CATEGORY.offeredBy(layout)) {
            return entries;
        }

        return configs.filter()
                .worthCategory(GuiCyclers.selected(session, configs, GuiCyclers.WORTH_CATEGORY))
                .map(category -> entries.stream().filter(entry -> belongs(category, entry)).toList())
                .orElse(entries);
    }

    private static boolean belongs(FilterConfig.WorthCategory category, WorthCalculator.Entry entry) {
        return category.matches(entry.key()) || entry.categories().contains(category.id());
    }

    private static String fold(String text) {
        String decomposed = Normalizer.normalize(text, Normalizer.Form.NFD);
        return DIACRITICS.matcher(decomposed).replaceAll("").replace('_', ' ').trim().toLowerCase(Locale.ROOT);
    }

    private static Tiered withMaterial(Tiered template, String material) {
        Props props = Props.of(Map.of(ItemFields.MATERIAL.key(), material));
        return new Tiered(template.base().overlay(props), template.chains());
    }
}