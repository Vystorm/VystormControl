package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.actions.ActionResult;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.PanelAction;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.PanelOpenResult;
import Vystorm.vystorm_core.panel.PanelSpec;
import Vystorm.vystorm_core.panel.Panels;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * The World menu as one Core panel ({@code world}): world chooser on top, tabs for game rules, time, weather,
 * difficulty, border, spawn and the log. The game-rule tab follows the approved mock-up: search, category tabs,
 * favourites, recent, "changed only", toggles and number fields, badges, a detail column (now, after apply, default,
 * category, other worlds, same in all worlds, reset, the API call and the command), the vanilla-screen note, pending
 * changes with one confirm, copy as command and the last log line. Every write goes through {@link WorldActions}.
 * Spectators and players without a screen get {@link ControlChest}.
 *
 * <p>0.1.1: on a Core with the screen layout blocks ({@link Look#on()}, Core 0.74.0) the pages are laid out like the
 * mock-up: a selector bar (world chips, search, counter, "changed only" switch), category chips, a scrolling rule list
 * with a selected-row outline next to a detail card, and a bottom bar with the last change. On an older Core the same
 * elements keep the generic layout. Every page is also checked against Core's panel schema in the tests: an empty
 * text, an empty toggle label or a number range of more than 100,000 steps made Core refuse every page of 0.1.0, so the
 * menu always fell back to the chest.
 */
final class WorldMenu {
    /** Internal part of this class, see {@link WorldTabs}; made on first use (stateless, a second copy from a race does no harm). */
    private WorldTabs tabsPart;
    private WorldTabs tabs() { WorldTabs h = tabsPart; if (h == null) tabsPart = h = new WorldTabs(this); return h; }
    /** Internal part of this class, see {@link WorldRulesPage}; made on first use (stateless, a second copy from a race does no harm). */
    private WorldRulesPage rulesPagePart;
    private WorldRulesPage rulesPage() { WorldRulesPage h = rulesPagePart; if (h == null) rulesPagePart = h = new WorldRulesPage(this); return h; }

    static final String PANEL = "world";
    /**
     * The game-rule page of one world, opened by other plugins (Vystorm Worlds 1.21.0) as Core panel
     * {@code vystormcontrol:gamerules} with the world name as argument. An unknown or unloaded world falls back to the
     * world chooser with one notice line.
     */
    static final String PANEL_RULES = "gamerules";
    static final String ARG_APPLIED = "control.arg-applied";
    static final String BLUE = "#5b8def", ORANGE = "#d9893b", GOLD = "#e3b341", GREEN = "#5fb35f", GREY = "#9aa3b2";
    /** Core's panel schema refuses a number field with more steps than this. */
    static final int MAX_STEPS = 100_000;
    /** Height of the scrolling rule list in panel pixels (screen layout). */
    static final int LIST_PX = 112;

    final FullMode plugin;
    private final Panels panels;
    /** Day length and weather remaining tabs().time (0.5.0). */
    final DurationPages durations;
    /** Day and moon, sleep, all worlds, weather cycle, lengths, lightning (0.5.0). */
    final SkyPages sky;
    /** Height of the scrolling two-column card area of the Time and Weather pages (screen layout). */
    static final int CARDS_PX = 176;

    WorldMenu(FullMode plugin) {
        this.plugin = plugin;
        this.panels = plugin.core().gui().panels().of(plugin.owner());
        this.durations = new DurationPages(plugin);
        this.sky = new SkyPages(plugin);
    }

    void register() {
        Lang lang = plugin.lang();
        panels.register(PANEL, PanelSpec.builder(lang.ref("menu.title"))
                .access(plugin::mayOpen)
                .fallback(p -> ControlChest.home(plugin, p))
                .render(this::render).build());
        panels.register(PANEL_RULES, PanelSpec.builder(lang.ref("menu.title"))
                .access(p -> plugin.mayOpen(p) && may(p, Section.RULES.nodes()))
                .contextFallback((p, fc) -> {
                    applyArg(plugin.state().of(p.getUniqueId()), fc.arg(), plugin.lang().plain(p, "menu.no-world", "world", fc.arg()), n -> Bukkit.getWorld(n) != null);
                    ControlChest.rules(plugin, p, 0);
                })
                .render(ctx -> {
                    if (ctx.session().get(ARG_APPLIED) == null) {
                        ctx.session().put(ARG_APPLIED, Boolean.TRUE);
                        applyArg(plugin.state().of(ctx.player().getUniqueId()), ctx.arg(), plugin.lang().plain(ctx.player(), "menu.no-world", "world", ctx.arg()),
                                n -> Bukkit.getWorld(n) != null);
                    }
                    return render(ctx);
                }).build());
    }

    /**
     * Applies the panel argument of {@link #PANEL_RULES}: a loaded world is chosen and the game-rule page shown; an
     * unknown or unloaded one leaves the chooser as it is and sets one notice line. Returns whether the world was taken.
     */
    static boolean applyArg(ControlState.View v, String arg, String unknownNotice, java.util.function.Predicate<String> loaded) {
        v.page = "rules";
        if (arg == null || arg.isBlank()) return false;
        if (!loaded.test(arg)) { v.notice = unknownNotice; return false; }
        v.world = arg;
        v.notice = null;
        return true;
    }

    /** Opens the menu; the chest when no screen can open (spectators, no pack, screens off). */
    void open(Player p) {
        PanelOpenResult r;
        try { r = panels.open(p, PANEL); } catch (RuntimeException failure) { r = PanelOpenResult.NONE; }
        if (r == null || r == PanelOpenResult.NONE) ControlChest.home(plugin, p);
    }

    // ---- shared

    /** An enum value from a client-sent id, or null. */
    static <E extends Enum<E>> E parse(Class<E> type, String id) {
        try { return id == null ? null : Enum.valueOf(type, id.toUpperCase(Locale.ROOT)); } catch (IllegalArgumentException bad) { return null; }
    }

    /**
     * Range of a number field that Core's panel schema accepts (at most {@link #MAX_STEPS} steps): {min, max, step}.
     * Rules without a real upper bound get min + 100,000; a value above that moves the top up and coarsens the step so
     * the value stays on the grid Core checks clicks against.
     */
    static double[] numberRange(double min, double max, double value) {
        double top = Math.min(max, min + MAX_STEPS);
        if (value <= top) return new double[]{min, Math.max(top, min + 1), 1};
        double step = Math.ceil((value - min) / MAX_STEPS);
        double grid = min + Math.ceil((value - min) / step) * step;
        return new double[]{min, Math.min(Math.max(grid, value), min + MAX_STEPS * step), step};
    }

    World world(Player p, ControlState.View v) {
        World w = v.world == null ? null : Bukkit.getWorld(v.world);
        if (w == null) w = p.getWorld();
        v.world = w.getName();
        return w;
    }

    Result answer(PanelAction a, ActionResult r) {
        ControlState.View v = plugin.state().of(a.player().getUniqueId());
        v.notice = r.isOk() ? null : (r.message().isEmpty() ? plugin.lang().plain(a.player(), "result." + r.code()) : r.message());
        if (r.code().equals(ActionResult.NO_PERMISSION)) v.notice = plugin.lang().plain(a.player(), "result.no-permission-node", "node", r.message());
        a.refresh();
        return r.isOk() ? Result.ok(r.message()) : Result.error(v.notice == null ? r.code() : v.notice);
    }

    /**
     * Runs an action; when it needs a confirm, the confirm is asked on the server (Core's confirm dialog, which every
     * client route goes through) and only its Confirm button runs the action again with {@code confirmed = true}.
     */
    Result confirmed(PanelAction a, java.util.function.BiFunction<Player, Boolean, ActionResult> action) {
        ActionResult first = action.apply(a.player(), false);
        if (!first.code().equals(ActionResult.NEEDS_CONFIRM)) return answer(a, first);
        a.closeAndThen(p -> askConfirm(p, action));
        return Result.ok();
    }

    void askConfirm(Player p, java.util.function.BiFunction<Player, Boolean, ActionResult> action) {
        plugin.core().dialogs().confirm(plugin.owner(), p, plugin.lang().ref("confirm.title"), plugin.lang().ref("confirm.text"), () -> {
            ActionResult r = action.apply(p, true);
            plugin.state().of(p.getUniqueId()).notice = r.isOk() ? null : (r.message().isEmpty() ? plugin.lang().plain(p, "result." + r.code()) : r.message());
            open(p);
        }, () -> open(p), Player::isOnline);
    }

    boolean may(Player p, List<String> nodes) { return plugin.core().admin().actions().missing(p, nodes) == null; }

    /** A page part in its own raised card on the screen layout; unchanged on an older Core. */
    static Ui.Element<?> card(Ui.Element<?> e) { return Look.on() ? Look.card(Ui.col()).child(e) : e; }

    Ui.Element<?> managedBox(PanelContext ctx, World w, WorldsLink.Aspect aspect, String value) {
        return card(Ui.section(ctx.text("managed.title")).list()
                .child(Ui.text(ctx.text("managed.text", "world", w.getName(), "value", value)).style(Ui.TextStyle.WARN))
                .child(Ui.button("worlds-" + aspect.name().toLowerCase(Locale.ROOT)).label(ctx.text("managed.open")).primary()
                        .onClick(a -> { String n = w.getName(); a.closeAndThen(p -> plugin.worlds().open(plugin, p, n)); return Result.ok(); })));
    }

    Panel render(PanelContext ctx) {
        Lang lang = plugin.lang();
        Player p = ctx.player();
        boolean look = Look.on();
        ControlState.View v = plugin.state().of(p.getUniqueId());
        World w = world(p, v);
        List<Ui.Element<?>> top = new ArrayList<>();
        List<Section> visible = new ArrayList<>();
        for (Section s : Section.WORLD) if (!plugin.hideDenied() || may(p, s.nodes())) visible.add(s);
        String page = visible.stream().anyMatch(s -> s.key().equals(v.page)) ? v.page : visible.isEmpty() ? "rules" : visible.getFirst().key();
        boolean rulesOn = page.equals("rules") && may(p, Section.RULES.nodes());

        Ui.Select worlds = Ui.select("world", look ? "" : lang.ref("menu.world"));
        for (World each : Bukkit.getWorlds()) worlds.option(each.getName(), each.getName());
        if (look) Look.chips(worlds);
        else if (Bukkit.getWorlds().size() <= 6) worlds.segmented(); else worlds.searchable();
        worlds.value(w.getName()).onChange((a, value) -> {
            if (Bukkit.getWorld(value) == null) return Result.error(lang.plain(a.player(), "menu.no-world", "world", value));
            plugin.state().of(a.player().getUniqueId()).world = value;
            a.refresh();
            return Result.ok();
        });
        if (look) {
            // selector bar as in the mock-up: "World", world chips, and on the rule page search, counter and "changed only"
            Ui.Box bar = Look.bar(Ui.row().gap(6)).child(Ui.text(ctx.text("menu.world")).style(Ui.TextStyle.MUTED).nowrap().width(40)).child(worlds.grow(3));
            if (rulesOn) {
                int[] counts = rulesPage().ruleCounts(p, v, w);
                bar.child(rulesPage().search(v).width(150))
                        .child(Ui.text(ctx.text("rules.count", "shown", counts[0], "all", counts[1])).style(Ui.TextStyle.MUTED).nowrap().width(52))
                        .child(rulesPage().changedOnly(v));
            }
            top.add(bar);
        } else {
            top.add(worlds);
        }
        if (v.notice != null) top.add(Ui.text(v.notice).style(Ui.TextStyle.WARN).id("notice"));
        Ui.Tabs tabs = Ui.tabs("page").select(page).onTab((a, value) -> { plugin.state().of(a.player().getUniqueId()).page = value; a.refresh(); return Result.ok(); });
        for (Section s : visible) {
            Object label = lang.ref("tab." + s.key());
            if (!may(p, s.nodes())) {
                tabs.tab(s.key(), label, Ui.text(ctx.text("menu.denied", "node", plugin.core().admin().actions().missing(p, s.nodes()))).style(Ui.TextStyle.MUTED));
                continue;
            }
            // closed tabs are lazy: Core screens switch a plain tab only locally and never call onTab (0.1.1 to 0.4.0 showed empty pages)
            if (!s.key().equals(page)) { tabs.lazyTab(s.key(), label); continue; }
            tabs.tab(s.key(), label, switch (s) {
                case RULES -> rulesPage().rules(ctx, v, w);
                case TIME -> tabs().time(ctx, w);
                case WEATHER -> tabs().weather(ctx, v, w);
                case DIFFICULTY -> tabs().difficulty(ctx, w);
                case BORDER -> tabs().border(ctx, v, w);
                case SPAWN -> tabs().spawn(ctx, w);
                case LOCATE -> plugin.worldToolsPage().locate(ctx, w);
                case ENTITIES -> plugin.worldToolsPage().entities(ctx, w);
                case LOG -> tabs().log(ctx, w);
            });
        }
        if (visible.isEmpty()) top.add(Ui.text(ctx.text("menu.nothing")).style(Ui.TextStyle.MUTED));
        else top.add(tabs);
        Object title = look ? ctx.text("menu.title-page", "page", ctx.text("tab." + page)) : lang.ref("menu.title");
        Panel panel = Panel.page(title).subtitle(ctx.text("menu.subtitle", "world", w.getName(),
                        "count", plugin.core().compat().gameRules().rules(w).size(), "server", Bukkit.getName() + " " + Bukkit.getBukkitVersion().split("-")[0]))
                .icon(Ui.item(Material.COMMAND_BLOCK)).size(Panel.Size.LARGE).children(top.toArray(Ui.Element[]::new));
        if (rulesOn) panel.footer(rulesPage().footer(ctx, v, w));
        Look.back(panel, HomeMenu.PANEL);
        if (look && !page.equals("log")) { String[] last = rulesPage().lastParts(ctx, w); Look.footer(panel, last[0], last[1], last[2]); }
        return panel;
    }

    // ---- game rules

    String applyPending(Player p, World w) { return rulesPage().applyPending(p, w); }

    // ---- time

    static final Map<String, Long> TIMES = Map.of("day", 1000L, "noon", 6000L, "sunset", 12000L, "night", 13000L, "midnight", 18000L);

    /**
     * Two columns of cards, each column its own scrolling region (screen layout). Core scrolls a region by whole
     * children and leaves out a child that does not fit, so the cards are the region's children, not one row of both.
     */
    static Ui.Element<?> columns(String id, List<Ui.Element<?>> left, List<Ui.Element<?>> right) {
        Ui.Box l = Ui.col().id(id + "-left").gap(4).scrollY(CARDS_PX), r = Ui.col().id(id + "-right").gap(4).scrollY(CARDS_PX);
        for (Ui.Element<?> e : left) l.child(card(e));
        for (Ui.Element<?> e : right) r.child(card(e));
        return Ui.row().id(id).gap(8).children(l.grow(1), r.grow(1));
    }

    /** The tab elements followed by the last change in this world; shared by every tab. */
    Ui.Element<?>[] withLast(PanelContext ctx, World w, List<Ui.Element<?>> out) { return rulesPage().withLast(ctx, w, out); }

    // ---- weather

    static final List<Integer> DURATIONS = List.of(300, 600, 1800, 3600);

    Result pick(PanelAction a, World w, java.util.function.BiFunction<Player, Location, ActionResult> then) { return tabs().pick(a, w, then); }

}
