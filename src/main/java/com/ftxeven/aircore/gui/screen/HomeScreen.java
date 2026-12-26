package com.ftxeven.aircore.gui.screen;

import com.ftxeven.aircore.config.FilterConfig;
import com.ftxeven.aircore.core.gui.GuiSession;
import com.ftxeven.aircore.core.gui.config.Props;
import com.ftxeven.aircore.core.gui.config.Tiered;
import com.ftxeven.aircore.core.gui.inventory.RenderEntry;
import com.ftxeven.aircore.database.query.HomeFacetCounts;
import com.ftxeven.aircore.database.query.HomeQuery;
import com.ftxeven.aircore.database.query.HomeSort;
import com.ftxeven.aircore.database.query.PageResult;
import com.ftxeven.aircore.gui.PluginGuiManager;
import com.ftxeven.aircore.gui.SessionKeys;
import com.ftxeven.aircore.gui.config.LayoutConfig;
import com.ftxeven.aircore.gui.config.LayoutConfig.Area;
import com.ftxeven.aircore.gui.config.LayoutConfig.Template;
import com.ftxeven.aircore.gui.render.GuiCyclers;
import com.ftxeven.aircore.gui.render.GuiFlags;
import com.ftxeven.aircore.gui.render.GuiPlaceholders;
import com.ftxeven.aircore.model.Home;
import com.ftxeven.aircore.module.homes.HomesModule;
import com.ftxeven.aircore.core.message.MiniText;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.UnaryOperator;

// Every screen about homes: the lists, the search results, the confirmations and the icon picker
public final class HomeScreen extends GuiScreen {

    public static final String SLOT_AVAILABLE = "available";
    public static final String SLOT_USED = "used";
    public static final String SLOT_FAVORITE = "favorite";

    // the names of this screen's lists, as a dialog writes them in 'source'
    private static final String HOME_LIST = "home";
    private static final String ICON_LIST = "icon";

    public enum Type {
        BROWSE,
        SEARCH,
        CONFIRM,
        CUSTOMIZE
    }

    private final Type type;

    public HomeScreen(PluginGuiManager guis, Type type) {
        super(guis);
        this.type = type;
    }

    @Override
    public void prepare(Player viewer, GuiSession session) {
        super.prepare(viewer, session);

        switch (type) {
            case BROWSE -> prepareList(viewer, session, null);
            case SEARCH -> prepareList(viewer, session,
                    Objects.requireNonNullElse(session.attribute(SessionKeys.SEARCH_QUERY, String.class), ""));
            case CONFIRM -> resolveHome(viewer, session);
            case CUSTOMIZE -> prepareIcons(viewer, session);
        }
    }

    @Override
    public void render(Player viewer, GuiSession session) {
        drawList(viewer, session, HOME_LIST, Area.HOME);
        drawList(viewer, session, ICON_LIST, Area.ICON);
    }

    @Override
    public List<RenderEntry> entries(Player viewer, GuiSession session, String name) {
        return switch (name) {
            case HOME_LIST -> type == Type.BROWSE || type == Type.SEARCH
                    ? listedHomes(viewer, session)
                    : featuredHome(viewer, session);
            case ICON_LIST -> type == Type.CUSTOMIZE ? iconEntries(viewer, session) : List.of();
            default -> List.of();
        };
    }

    // Lists

    private void prepareList(Player viewer, GuiSession session, @Nullable String search) {
        UUID owner = owner(viewer, session);
        session.flagResolver(flags(viewer, owner, null));

        if (search != null) {
            session.placeholders().put("query", MiniText.mini().escapeTags(search));
        }

        LayoutConfig layout = layout(session);
        int size = pageSize(session, HOME_LIST, Area.HOME);

        if (size == 0) {
            return;
        }

        HomesModule homes = modules.homes();
        PageResult<Home> result = queryClamped(session,
                page -> homes.query(homeQuery(session, owner, size, page, search)));

        session.attribute(SessionKeys.PAGE_RESULT, result);
        session.totalPages(result.totalPages());
        session.placeholders().put("current", String.valueOf(result.totalResults()));
        session.placeholders().put("total", String.valueOf(homes.count(owner)));

        // counts ignore the world and icon filters themselves
        HomeFacetCounts counts = homes.facets(homeQuery(session, owner, size, session.page(), search)
                .withoutWorld()
                .withoutIcons());

        GuiCyclers.write(session, configs, layout, GuiCyclers.HOME_WORLD,
                bucketed(counts.byWorld(), world -> GuiCyclers.worldFilterKey(configs.filter(), world)));
        GuiCyclers.write(session, configs, layout, GuiCyclers.HOME_ICON,
                bucketed(counts.byIcon(), icon -> GuiCyclers.iconFilterKey(configs.filter(), icon)));
        GuiCyclers.write(session, configs, layout, GuiCyclers.HOME_SORT, null);
    }

    // the homes of the page, then, when browsing, tiles for homes that could still be made in the room left
    private List<RenderEntry> listedHomes(Player viewer, GuiSession session) {
        PageResult<?> result = session.attribute(SessionKeys.PAGE_RESULT, PageResult.class);

        if (result == null) {
            return List.of();
        }

        Tiered template = layout(session).template(Template.HOME);
        UUID owner = owner(viewer, session);
        List<RenderEntry> entries = new ArrayList<>(result.items().size());

        if (template != null) {
            for (Object item : result.items()) {
                if (item instanceof Home home) {
                    entries.add(homeEntry(viewer, session, owner, template, home));
                }
            }
        }

        if (type == Type.BROWSE) {
            int room = pageSize(session, HOME_LIST, Area.HOME) - entries.size();
            entries.addAll(freeSlots(session, owner, room));
        }

        return entries;
    }

    private List<RenderEntry> freeSlots(GuiSession session, UUID owner, int room) {
        LayoutConfig.AvailableSlots available = layout(session).availableSlots();

        if (!available.enabled() || room <= 0) {
            return List.of();
        }

        Player online = Bukkit.getPlayer(owner);
        int limit = online != null
                ? modules.homes().limit(online)
                : configs.homes().general().maxHomes();
        int remaining = limit < 0
                ? Integer.MAX_VALUE
                : Math.max(0, limit - modules.homes().count(owner));

        RenderEntry tile = new RenderEntry(available.template(), null, session.placeholders(),
                session.flagResolver(), null, SLOT_AVAILABLE);

        return Collections.nCopies(Math.min(remaining, room), tile);
    }

    private HomeQuery homeQuery(GuiSession session,
                                UUID owner,
                                int pageSize,
                                int page,
                                @Nullable String search) {
        LayoutConfig layout = layout(session);
        HomeQuery.Builder query = HomeQuery.builder(owner, pageSize)
                .page(page)
                .sort(GuiCyclers.HOME_SORT.offeredBy(layout)
                        ? GuiCyclers.homeSort(GuiCyclers.selected(session, configs, GuiCyclers.HOME_SORT))
                        : HomeSort.ALPHABETICAL);

        String world = filtering(session, layout, GuiCyclers.HOME_WORLD);

        if (!world.equals(FilterConfig.ALL_ID)) {
            query.world(world);
        }

        Set<String> icons = filteredIconIds(session, layout);

        if (icons != null) {
            query.icons(icons);
        }

        if (search != null && !search.isBlank()) {
            query.search(search);
        }

        return query.build();
    }

    // the session's page, or the last one when that no longer exists
    private static PageResult<Home> queryClamped(GuiSession session, IntFunction<PageResult<Home>> query) {
        PageResult<Home> result = query.apply(session.page());
        int pages = Math.max(1, result.totalPages());

        if (session.page() > pages) {
            session.page(pages);
            result = query.apply(pages);
        }

        return result;
    }

    // raw counts moved under the filter entry each key belongs to
    private static Map<String, Long> bucketed(Map<String, Long> raw, UnaryOperator<String> filterKey) {
        Map<String, Long> counts = new LinkedHashMap<>();

        raw.forEach((key, count) -> {
            if (!key.equals(FilterConfig.ALL_ID)) {
                counts.merge(filterKey.apply(key), count, Long::sum);
            }
        });

        counts.put(FilterConfig.ALL_ID, raw.getOrDefault(FilterConfig.ALL_ID, 0L));
        return counts;
    }

    // The one home a screen is about

    private void resolveHome(Player viewer, GuiSession session) {
        UUID owner = owner(viewer, session);
        String name = session.attribute(SessionKeys.ID, String.class);
        Home home = name != null ? modules.homes().find(owner, name).orElse(null) : null;

        session.attribute(SessionKeys.HOME, home);
        session.flagResolver(flags(viewer, owner, home));
        session.placeholders().putAll(home != null
                ? GuiPlaceholders.homeWithIcon(configs, home)
                : GuiPlaceholders.homeIcon(configs.filter(), null));
    }

    private List<RenderEntry> featuredHome(Player viewer, GuiSession session) {
        Tiered template = layout(session).template(Template.HOME);
        Home home = session.attribute(SessionKeys.HOME, Home.class);

        return template != null && home != null
                ? List.of(homeEntry(viewer, session, owner(viewer, session), template, home))
                : List.of();
    }

    // Icon picker

    private void prepareIcons(Player viewer, GuiSession session) {
        resolveHome(viewer, session);

        LayoutConfig layout = layout(session);
        List<FilterConfig.HomeIcon> icons = icons(session, layout);
        int size = pageSize(session, ICON_LIST, Area.ICON);
        int pages = size > 0 ? Math.max(1, Math.ceilDiv(icons.size(), size)) : 1;
        int total = configs.filter().homeIcons().size();

        session.totalPages(pages);
        session.page(Math.min(session.page(), pages));
        session.placeholders().put("current", String.valueOf(icons.size()));
        session.placeholders().put("total", String.valueOf(total));

        Map<String, Long> counts = new LinkedHashMap<>();
        configs.filter().homeIconFilters().forEach((id, filter) -> counts.put(id,
                (long) (filter instanceof FilterConfig.HomeIconFilter.All ? total : filter.matchIds().size())));

        GuiCyclers.write(session, configs, layout, GuiCyclers.HOME_ICON, counts);
    }

    private List<RenderEntry> iconEntries(Player viewer, GuiSession session) {
        LayoutConfig layout = layout(session);
        Tiered template = layout.template(Template.ICON);
        int size = pageSize(session, ICON_LIST, Area.ICON);

        if (template == null || size == 0) {
            return List.of();
        }

        UUID owner = owner(viewer, session);
        Home home = session.attribute(SessionKeys.HOME, Home.class);

        return icons(session, layout).stream()
                .skip((long) (session.page() - 1) * size)
                .limit(size)
                .map(icon -> {
                    Map<String, String> specific = new LinkedHashMap<>(GuiPlaceholders.icon(configs.filter(), icon));
                    specific.putAll(GuiPlaceholders.iconGridState(icon, home, viewer));

                    return new RenderEntry(
                            dress(template, icon.icon()),
                            null,
                            GuiPlaceholders.combine(session, specific),
                            GuiFlags.forIcon(viewer, configs.filter(), owner, home, icon,
                                    name -> modules.homes().find(owner, name)),
                            icon.id(),
                            null);
                })
                .toList();
    }

    private List<FilterConfig.HomeIcon> icons(GuiSession session, LayoutConfig layout) {
        Set<String> ids = filteredIconIds(session, layout);
        Collection<FilterConfig.HomeIcon> all = configs.filter().homeIcons().values();

        return ids == null
                ? List.copyOf(all)
                : all.stream().filter(icon -> ids.contains(icon.id())).toList();
    }

    // Shared

    // the option the session is on, "all" for a filter this screen leaves out
    private String filtering(GuiSession session, LayoutConfig layout, GuiCyclers.Dimension dimension) {
        return dimension.offeredBy(layout)
                ? GuiCyclers.selected(session, configs, dimension)
                : FilterConfig.ALL_ID;
    }

    // null when icons aren't being filtered
    private @Nullable Set<String> filteredIconIds(GuiSession session, LayoutConfig layout) {
        String selected = filtering(session, layout, GuiCyclers.HOME_ICON);
        FilterConfig.HomeIconFilter filter = selected.equals(FilterConfig.ALL_ID)
                ? null
                : configs.filter().homeIconFilters().get(selected);

        return filter != null ? filter.matchIds() : null;
    }

    private Function<String, String> flags(Player viewer, UUID owner, @Nullable Home home) {
        return GuiFlags.forHome(viewer, configs.filter(), owner, home, name -> modules.homes().find(owner, name));
    }

    private RenderEntry homeEntry(Player viewer, GuiSession session, UUID owner, Tiered template, Home home) {
        Props icon = home.icon() != null
                ? configs.filter().homeIcon(home.icon()).map(FilterConfig.HomeIcon::home).orElse(Props.EMPTY)
                : Props.EMPTY;

        return new RenderEntry(
                dress(template, icon),
                null,
                GuiPlaceholders.combine(session, GuiPlaceholders.homeWithIcon(configs, home)),
                flags(viewer, owner, home),
                home.name(),
                home.favorite() ? SLOT_FAVORITE : SLOT_USED);
    }

    // what filter.yml says about an icon goes on top of the layout's item
    private static Tiered dress(Tiered template, Props icon) {
        return new Tiered(template.base().overlay(icon), template.chains());
    }
}