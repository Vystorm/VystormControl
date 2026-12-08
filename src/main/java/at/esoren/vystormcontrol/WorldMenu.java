package at.esoren.vystormcontrol;


import Vystorm.vystorm_core.actions.ActionLogEntry;
import Vystorm.vystorm_core.actions.ActionPreview;
import Vystorm.vystorm_core.actions.ActionResult;
import Vystorm.vystorm_core.compat.gamerule.GameRuleInfo;
import Vystorm.vystorm_core.compat.gamerule.GameRuleKind;
import Vystorm.vystorm_core.compat.gamerule.RuleClaim;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.PanelAction;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.PanelOpenResult;
import Vystorm.vystorm_core.panel.PanelSpec;
import Vystorm.vystorm_core.panel.Panels;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import Vystorm.vystorm_core.picker.PickKind;
import Vystorm.vystorm_core.picker.Picked;
import Vystorm.vystorm_core.picker.WorldPick;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldBorder;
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

    private final FullMode plugin;
    private final Panels panels;
    /** Day length and weather remaining time (0.5.0). */
    private final DurationPages durations;
    /** Day and moon, sleep, all worlds, weather cycle, lengths, lightning (0.5.0). */
    private final SkyPages sky;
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

    private Result answer(PanelAction a, ActionResult r) {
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
    private Result confirmed(PanelAction a, java.util.function.BiFunction<Player, Boolean, ActionResult> action) {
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

    private boolean may(Player p, List<String> nodes) { return plugin.core().admin().actions().missing(p, nodes) == null; }

    /** A page part in its own raised card on the screen layout; unchanged on an older Core. */
    private static Ui.Element<?> card(Ui.Element<?> e) { return Look.on() ? Look.card(Ui.col()).child(e) : e; }

    private Ui.Element<?> managedBox(PanelContext ctx, World w, WorldsLink.Aspect aspect, String value) {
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
                int[] counts = ruleCounts(p, v, w);
                bar.child(search(v).width(150))
                        .child(Ui.text(ctx.text("rules.count", "shown", counts[0], "all", counts[1])).style(Ui.TextStyle.MUTED).nowrap().width(52))
                        .child(changedOnly(v));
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
                case RULES -> rules(ctx, v, w);
                case TIME -> time(ctx, w);
                case WEATHER -> weather(ctx, v, w);
                case DIFFICULTY -> difficulty(ctx, w);
                case BORDER -> border(ctx, v, w);
                case SPAWN -> spawn(ctx, w);
                case LOCATE -> plugin.worldToolsPage().locate(ctx, w);
                case ENTITIES -> plugin.worldToolsPage().entities(ctx, w);
                case LOG -> log(ctx, w);
            });
        }
        if (visible.isEmpty()) top.add(Ui.text(ctx.text("menu.nothing")).style(Ui.TextStyle.MUTED));
        else top.add(tabs);
        Object title = look ? ctx.text("menu.title-page", "page", ctx.text("tab." + page)) : lang.ref("menu.title");
        Panel panel = Panel.page(title).subtitle(ctx.text("menu.subtitle", "world", w.getName(),
                        "count", plugin.core().compat().gameRules().rules(w).size(), "server", Bukkit.getName() + " " + Bukkit.getBukkitVersion().split("-")[0]))
                .icon(Ui.item(Material.COMMAND_BLOCK)).size(Panel.Size.LARGE).children(top.toArray(Ui.Element[]::new));
        if (rulesOn) panel.footer(footer(ctx, v, w));
        Look.back(panel, HomeMenu.PANEL);
        if (look && !page.equals("log")) { String[] last = lastParts(ctx, w); Look.footer(panel, last[0], last[1], last[2]); }
        return panel;
    }

    // ---- game rules

    private List<RuleList.Row> rows(Player p, World w, List<GameRuleInfo> all) {
        var gr = plugin.core().compat().gameRules();
        List<RuleList.Row> rows = new ArrayList<>();
        for (GameRuleInfo i : all) rows.add(new RuleList.Row(i.id(), gr.label(p, i.id()), plugin.english(i.id()), i.vanillaId(), i.legacyName(), i.category().key(), i.changed()));
        return rows;
    }

    /** {shown, all} for the counter "8 of 59". */
    private int[] ruleCounts(Player p, ControlState.View v, World w) {
        List<GameRuleInfo> all = plugin.core().compat().gameRules().rules(w);
        return new int[]{RuleList.filter(rows(p, w, all), v.category, v.search, v.changedOnly, v.favourites, v.recent).size(), all.size()};
    }

    private Ui.Input search(ControlState.View v) {
        Lang lang = plugin.lang();
        return Ui.input("search", Look.on() ? "" : lang.ref("rules.search")).value(v.search).placeholder(lang.ref("rules.search-hint")).maxLength(32)
                .search((a, value) -> { plugin.state().of(a.player().getUniqueId()).search = value == null ? "" : value; a.refresh(); return Result.ok(); });
    }

    private Ui.Toggle changedOnly(ControlState.View v) {
        return Look.asSwitch(Ui.toggle("changed-only", plugin.lang().ref("rules.changed-only")).value(v.changedOnly)
                .onChange((a, value) -> { plugin.state().of(a.player().getUniqueId()).changedOnly = value; a.refresh(); return Result.ok(); }));
    }

    private Ui.Element<?>[] rules(PanelContext ctx, ControlState.View v, World w) {
        Lang lang = plugin.lang();
        Player p = ctx.player();
        boolean look = Look.on();
        var gr = plugin.core().compat().gameRules();
        List<GameRuleInfo> all = gr.rules(w);
        Map<String, GameRuleInfo> byId = new LinkedHashMap<>();
        for (GameRuleInfo i : all) byId.put(i.id(), i);
        List<RuleList.Row> shown = RuleList.filter(rows(p, w, all), v.category, v.search, v.changedOnly, v.favourites, v.recent);
        Map<String, Object> pending = v.pending(w.getName());
        Map<WorldsLink.Aspect, String> managed = plugin.worlds().managed(w.getName());

        Ui.Select cats = Ui.select("category", look ? "" : lang.ref("rules.category"));
        if (look) Look.chips(cats); else cats.segmented();
        for (String tab : RuleList.TABS)
            cats.option(tab, tab.equals("favourites") ? ctx.text("cat.favourites-n", "count", v.favourites.size()) : lang.ref("cat." + tab));
        cats.value(v.category).onChange((a, value) -> { plugin.state().of(a.player().getUniqueId()).category = value; a.refresh(); return Result.ok(); });

        String sel = v.selected != null && byId.containsKey(v.selected) ? v.selected : shown.isEmpty() ? null : shown.getFirst().id();
        Ui.Box list = Ui.col().id("rules").gap(2).scrollY(look ? LIST_PX : 300);
        if (shown.isEmpty()) list.child(Ui.text(ctx.text("rules.none")).style(Ui.TextStyle.MUTED));
        for (RuleList.Row r : shown)
            list.child(look ? listRow(ctx, v, w, byId.get(r.id()), pending, managed, r.id().equals(sel)) : row(ctx, v, w, byId.get(r.id()), pending, managed));
        Ui.Box detail = Ui.col().gap(Look.has(Look.FORM_ROWS) ? 1 : look ? 2 : 4);
        detail.grow(2);
        if (sel != null) detail(ctx, detail, v, w, byId.get(sel), pending);

        List<Ui.Element<?>> pendingLines = new ArrayList<>();
        if (!pending.isEmpty()) {
            List<String> parts = new ArrayList<>();
            for (Map.Entry<String, Object> e : pending.entrySet()) {
                GameRuleInfo i = byId.get(e.getKey());
                parts.add(e.getKey() + " " + plugin.actions().show(p, i == null ? null : i.value()) + " -> " + plugin.actions().show(p, e.getValue()));
            }
            pendingLines.add(Ui.text(ctx.text("rules.pending", "changes", String.join(", ", parts))).style(Ui.TextStyle.WARN)
                    .tooltip(ctx.text("rules.pending-hint")));
            if (!Look.on()) pendingLines.add(Ui.text(ctx.text("rules.pending-hint")).style(Ui.TextStyle.MUTED));
        }

        List<Ui.Element<?>> out = new ArrayList<>();
        if (look) {
            out.add(cats);
            Ui.Box left = Ui.col().gap(4).grow(3).child(Look.card(Ui.col()).child(list));
            pendingLines.forEach(left::child);
            left.child(Look.small(Ui.text(ctx.text("rules.vanilla-note")).style(Ui.TextStyle.MUTED).maxLines(2)));
            Ui.Box right = Ui.col().gap(4).grow(2).child(Look.card(detail));
            out.add(Ui.row().gap(8).children(left, right));
            return out.toArray(Ui.Element[]::new);
        }
        detail.child(Ui.text(ctx.text("rules.vanilla-note")).style(Ui.TextStyle.MUTED));
        list.grow(3);
        Ui.Box bar = Ui.row().gap(8).children(search(v), Ui.text(ctx.text("rules.count", "shown", shown.size(), "all", all.size())).style(Ui.TextStyle.MUTED), changedOnly(v));
        out.add(bar);
        out.add(cats);
        out.add(Ui.row().gap(8).children(list, detail));
        out.addAll(pendingLines);
        out.add(lastLine(ctx, w));
        return out.toArray(Ui.Element[]::new);
    }

    /** The badge of a rule row: set by Worlds / another plugin (blue), pending (gold), changed (orange), new in 26.x; null = none. */
    private Ui.Badge badge(PanelContext ctx, World w, GameRuleInfo i, Map<String, Object> pending, Map<WorldsLink.Aspect, String> managed) {
        var gr = plugin.core().compat().gameRules();
        WorldsLink.Aspect lock = WorldActions.lockOf(i.id());
        List<RuleClaim> claims = gr.claims().claims(w.getName(), i.id());
        // on the screen layout every badge is a filled chip (a plain badge has the card's own colour there)
        // as in the mock-up: "pending" is a filled gold chip, the others are tinted chips (filled ones on a Core without them)
        if (lock != null && managed.containsKey(lock)) return Look.tinted(Ui.badge(ctx.text("badge.worlds")).color(BLUE));
        if (!claims.isEmpty()) return Look.tinted(Ui.badge(ctx.text("badge.claimed", "plugin", claims.getFirst().plugin())).color(BLUE));
        if (pending.containsKey(i.id())) return Look.solid(Ui.badge(ctx.text("badge.pending")).color(GOLD));
        if (i.changed()) return Look.tinted(Ui.badge(ctx.text("badge.changed")).color(ORANGE));
        if (i.legacyName() == null) return Look.on() ? Look.tinted(Ui.badge(ctx.text("badge.new")).color(GREY)) : Ui.badge(ctx.text("badge.new"));
        return null;
    }

    /** The value control of a rule: a toggle or a number field, both staged as pending. */
    private Ui.Element<?> valueControl(World w, GameRuleInfo i, Map<String, Object> pending, boolean locked) {
        String id = i.id();
        Object shown = pending.getOrDefault(id, i.value());
        if (i.kind() == GameRuleKind.BOOLEAN)
            return Look.asSwitch(Ui.toggle("v-" + id, " ").value(Boolean.TRUE.equals(shown)).disabled(locked).onChange((a, value) -> stage(a, w, i, value)));
        int n = shown instanceof Number num ? num.intValue() : 0;
        double[] range = numberRange(i.min(), i.max(), n);
        return Look.compact(Ui.number("v-" + id, "").range(range[0], range[1], range[2]).value(n).disabled(locked)
                .onChange((a, value) -> stage(a, w, i, (int) Math.round(value))));
    }

    /** One rule as a list row of the screen layout: star, name with the vanilla id under it, badge, switch or number. */
    private Ui.Element<?> listRow(PanelContext ctx, ControlState.View v, World w, GameRuleInfo i, Map<String, Object> pending,
                                  Map<WorldsLink.Aspect, String> managed, boolean selected) {
        Lang lang = plugin.lang();
        Player p = ctx.player();
        var gr = plugin.core().compat().gameRules();
        String id = i.id();
        boolean fav = v.favourites.contains(id);
        WorldsLink.Aspect lock = WorldActions.lockOf(id);
        boolean locked = lock != null && managed.containsKey(lock);
        Ui.Box r = Look.listRow(Ui.row().id("row-" + id).gap(6), selected);
        r.child(Look.rowTarget(Ui.button("sel-" + id).label(gr.label(p, id)).ghost().tooltip(gr.description(p, id))
                .onClick(a -> { plugin.state().of(a.player().getUniqueId()).selected = id; a.refresh(); return Result.ok(); })));
        r.child(Ui.button("fav-" + id).label(Component.text(fav ? "★" : "☆").color(TextColor.fromHexString(fav ? GOLD : "#6b7380"))).ghost().width(24)
                .tooltip(lang.ref(fav ? "rules.unfavourite" : "rules.favourite"))
                .onClick(a -> { plugin.toggleFavourite(a.player(), id); a.refresh(); return Result.ok(); }));
        r.child(Ui.col().gap(1).grow(5).children(Ui.text(gr.label(p, id)).nowrap(), Look.small(Ui.text(i.vanillaId()).style(Ui.TextStyle.MUTED).nowrap())));
        Ui.Badge b = badge(ctx, w, i, pending, managed);
        Ui.Box chip = Ui.row().width(96);
        chip.child(b != null ? b : Ui.spacer(1));
        r.child(chip);
        r.child(Ui.row().width(64).justify(Ui.Justify.END).child(valueControl(w, i, pending, locked)));
        return r;
    }

    private Ui.Element<?> row(PanelContext ctx, ControlState.View v, World w, GameRuleInfo i, Map<String, Object> pending, Map<WorldsLink.Aspect, String> managed) {
        Lang lang = plugin.lang();
        Player p = ctx.player();
        var gr = plugin.core().compat().gameRules();
        String id = i.id();
        boolean fav = v.favourites.contains(id);
        Ui.Box r = Ui.row().gap(6);
        r.child(Ui.button("fav-" + id).label(fav ? "★" : "☆").ghost().tooltip(lang.ref(fav ? "rules.unfavourite" : "rules.favourite"))
                .onClick(a -> { plugin.toggleFavourite(a.player(), id); a.refresh(); return Result.ok(); }));
        r.child(Ui.button("sel-" + id).label(gr.label(p, id)).ghost().tooltip(id + (i.legacyName() != null && !i.legacyName().equals(i.vanillaId()) ? " (1.20.6: " + i.legacyName() + ")" : ""), gr.description(p, id))
                .onClick(a -> { plugin.state().of(a.player().getUniqueId()).selected = id; a.refresh(); return Result.ok(); }));
        r.child(Ui.text(i.vanillaId()).style(Ui.TextStyle.MUTED));
        WorldsLink.Aspect lock = WorldActions.lockOf(id);
        boolean locked = lock != null && managed.containsKey(lock);
        Ui.Badge b = badge(ctx, w, i, pending, managed);
        if (b != null) r.child(b);
        r.child(valueControl(w, i, pending, locked));
        return r;
    }

    private Result stage(PanelAction a, World w, GameRuleInfo i, Object value) {
        ControlState.View v = plugin.state().of(a.player().getUniqueId());
        GameRuleInfo now = plugin.core().compat().gameRules().rule(w, i.id()).orElse(i);
        v.stage(w.getName(), i.id(), now.value(), value);
        v.notice = null;
        a.refresh();
        return Result.ok();
    }

    private void detail(PanelContext ctx, Ui.Box box, ControlState.View v, World w, GameRuleInfo i, Map<String, Object> pending) {
        Lang lang = plugin.lang();
        Player p = ctx.player();
        var gr = plugin.core().compat().gameRules();
        Object after = pending.getOrDefault(i.id(), i.value());
        box.child(Ui.heading(gr.label(p, i.id())).level(2));
        box.child(Look.small(Ui.text(i.vanillaId() + (i.legacyName() != null && !i.legacyName().equals(i.vanillaId()) ? "  (1.20.6: " + i.legacyName() + ")" : "")
                + (i.inverted() ? "  " + ctx.text("rules.inverted") : "")).style(Ui.TextStyle.MUTED)));
        box.child(Ui.text(gr.description(p, i.id())).maxLines(Look.on() ? 2 : 0));
        StringBuilder others = new StringBuilder();
        for (World o : Bukkit.getWorlds()) {
            if (o.equals(w)) continue;
            if (!others.isEmpty()) others.append(" | ");
            others.append(o.getName()).append(' ').append(gr.value(o, i.id()).map(x -> plugin.actions().show(p, x)).orElse("-"));
        }
        Ui.Kv kv = Look.valuesRight(Ui.kv()).row(lang.ref("detail.now"), plugin.actions().show(p, i.value())).row(lang.ref("detail.after"), plugin.actions().show(p, after))
                .row(lang.ref("detail.default"), i.defaultValue() == null ? "-" : plugin.actions().show(p, i.defaultValue()))
                .row(lang.ref("detail.category"), gr.categoryLabel(p, i.category()))
                .row(lang.ref("detail.others"), others.isEmpty() ? "-" : others.toString());
        if (i.kind() == GameRuleKind.INTEGER) kv.row(lang.ref("detail.range"), i.min() + " .. " + (i.max() == Integer.MAX_VALUE ? "∞" : i.max()));
        for (RuleClaim c : gr.claims().claims(w.getName(), i.id())) kv.row(lang.ref("detail.claimed"), c.plugin() + (c.reason().isEmpty() ? "" : ": " + c.reason()));
        box.child(kv);
        String id = i.id();
        box.child(Ui.row().gap(4).children(
                Ui.button("all-worlds").label(lang.ref("detail.all-worlds")).confirm(lang.ref("detail.all-worlds"), ctx.text("detail.all-worlds-confirm", "rule", id, "value", plugin.actions().show(p, after)))
                        .onClick(a -> allWorlds(a, w, id, after)).grow(1),
                Ui.button("reset").label(lang.ref("detail.reset")).disabled(i.defaultValue() == null)
                        .onClick(a -> i.defaultValue() == null ? Result.error("-") : stage(a, w, i, i.defaultValue())).grow(1)));
        ActionPreview preview = plugin.actions().rulePreview(p, w, i, after, Section.RULES.nodes());
        String command = preview.command() == null ? "-" : preview.command();
        if (Look.has(Look.FORM_ROWS)) {   // the API call with its caption beside it, the long command with its caption above (as in the mock-up)
            box.child(Look.captioned(ctx.text("detail.api"), preview.apiCall()));
            box.child(Look.small(Ui.text(ctx.text("detail.command")).style(Ui.TextStyle.MUTED)));
            box.child(Look.code(Ui.text(command)).nowrap());
            return;
        }
        if (Look.on()) {   // one inset box with both lines (the page has no room for two captions and two boxes)
            box.child(Look.code(Ui.lines(ctx.text("detail.api") + " " + preview.apiCall(), ctx.text("detail.command") + " " + command).nowrap()));
            return;
        }
        box.child(Ui.text(ctx.text("detail.api")).style(Ui.TextStyle.MUTED));
        box.child(Ui.text(preview.apiCall()));
        box.child(Ui.text(ctx.text("detail.command")).style(Ui.TextStyle.MUTED));
        box.child(Ui.text(command));
    }

    private Result allWorlds(PanelAction a, World from, String id, Object value) {
        Player p = a.player();
        int ok = 0, failed = 0;
        for (World o : Bukkit.getWorlds()) {
            Object now = plugin.core().compat().gameRules().value(o, id).orElse(null);
            if (now == null || now.equals(value)) continue;
            if (plugin.actions().rule(p, o, id, value).isOk()) ok++; else failed++;
        }
        ControlState.View v = plugin.state().of(p.getUniqueId());
        v.pending(from.getName()).remove(id);
        v.used(id);
        v.notice = plugin.lang().plain(p, "detail.all-worlds-done", "ok", ok, "failed", failed);
        a.refresh();
        return failed == 0 ? Result.ok(v.notice) : Result.error(v.notice);
    }

    private Ui.Button[] footer(PanelContext ctx, ControlState.View v, World w) {
        Lang lang = plugin.lang();
        Map<String, Object> pending = v.pending(w.getName());
        int n = pending.size();
        List<String> lines = new ArrayList<>();
        for (Map.Entry<String, Object> e : pending.entrySet()) lines.add(e.getKey() + " = " + e.getValue());
        Ui.Button copy = Ui.button("copy").label(lang.ref("footer.copy")).onClick(a -> copy(a, w));
        Ui.Button discard = Ui.button("discard").label(lang.ref("footer.discard")).disabled(n == 0).onClick(a -> {
            plugin.state().of(a.player().getUniqueId()).pending(w.getName()).clear();
            a.refresh();
            return Result.ok();
        });
        Ui.Button apply = Ui.button("apply").label(ctx.text(n == 1 ? "footer.apply-one" : "footer.apply", "count", n)).primary().disabled(n == 0)
                .confirm(lang.ref("footer.confirm-title"), ctx.text("footer.confirm-text", "world", w.getName(), "changes", String.join(", ", lines)))
                .onClick(a -> applyPending(a, w));
        return new Ui.Button[]{copy, discard, apply};
    }

    private Result copy(PanelAction a, World w) {
        Player p = a.player();
        ControlState.View v = plugin.state().of(p.getUniqueId());
        Map<String, Object> pending = v.pending(w.getName());
        var gr = plugin.core().compat().gameRules();
        if (pending.isEmpty() && v.selected != null) {
            gr.rule(w, v.selected).ifPresent(i -> plugin.core().admin().actions().copyAsCommand(p, plugin.actions().rulePreview(p, w, i, i.value(), Section.RULES.nodes())));
            return Result.ok();
        }
        for (Map.Entry<String, Object> e : pending.entrySet())
            gr.rule(w, e.getKey()).ifPresent(i -> plugin.core().admin().actions().copyAsCommand(p, plugin.actions().rulePreview(p, w, i, e.getValue(), Section.RULES.nodes())));
        return Result.ok(plugin.lang().plain(p, "footer.copied"));
    }

    private Result applyPending(PanelAction a, World w) {
        String message = applyPending(a.player(), w);
        a.refresh();
        return plugin.state().of(a.player().getUniqueId()).notice == null ? Result.ok(message) : Result.error(message);
    }

    String applyPending(Player p, World w) {
        ControlState.View v = plugin.state().of(p.getUniqueId());
        Map<String, Object> pending = new LinkedHashMap<>(v.pending(w.getName()));
        List<String> problems = new ArrayList<>();
        int ok = plugin.actions().apply(p, w, pending, problems);
        v.pending(w.getName()).clear();
        for (String id : pending.keySet()) v.used(id);
        v.notice = problems.isEmpty() ? null : plugin.lang().plain(p, "footer.applied-partly", "ok", ok, "problems", String.join("; ", problems));
        return problems.isEmpty() ? plugin.lang().plain(p, "footer.applied", "count", ok) : v.notice;
    }

    /** The last change made through this menu in this world (or "nothing yet"), as one line. */
    private String lastText(PanelContext ctx, World w) {
        List<ActionLogEntry> recent = plugin.core().admin().actions().log(plugin.owner()).recent(50);
        for (ActionLogEntry e : recent) {
            if (!e.world().isEmpty() && !e.world().equals(w.getName())) continue;
            Catalog.Entry what = Catalog.ofAction(e.action());
            if (what != null && what.area() == Catalog.Area.PLAYER) continue;   // the player page shows its own last line
            String when = java.time.format.DateTimeFormatter.ofPattern("HH:mm").withZone(java.time.ZoneId.systemDefault()).format(e.time());
            return ctx.text("last.line", "action", e.target().isEmpty() ? e.action() : e.target(), "before", e.before(), "after", e.after(),
                    "world", e.world(), "actor", e.actorName(), "time", when, "result", e.result());
        }
        return ctx.text("last.none");
    }

    /** The same as {note, status, colour} for the bottom bar: "Last: spawn_patrols true -> false (world)" and "by Admin1, 17:40". */
    private String[] lastParts(PanelContext ctx, World w) {
        List<ActionLogEntry> recent = plugin.core().admin().actions().log(plugin.owner()).recent(50);
        for (ActionLogEntry e : recent) {
            if (!e.world().isEmpty() && !e.world().equals(w.getName())) continue;
            Catalog.Entry what = Catalog.ofAction(e.action());
            if (what != null && what.area() == Catalog.Area.PLAYER) continue;
            String when = java.time.format.DateTimeFormatter.ofPattern("HH:mm").withZone(java.time.ZoneId.systemDefault()).format(e.time());
            String note = ctx.text("items.last-rule-note", "action", e.target().isEmpty() ? e.action() : e.target(), "before", e.before(), "after", e.after(), "world", e.world());
            String status = ctx.text("items.last-rule-status", "actor", e.actorName(), "time", when, "result", e.result());
            return new String[]{note, status, e.result().toLowerCase(java.util.Locale.ROOT).startsWith("ok") ? "ok" : "danger"};
        }
        return new String[]{ctx.text("last.none"), "", "muted"};
    }

    private Ui.Element<?> lastLine(PanelContext ctx, World w) {
        return Ui.text(lastText(ctx, w)).style(Ui.TextStyle.MUTED).id("last");
    }

    /** The page's own elements plus, on an older Core, the last-change line (the screen layout shows it in the bottom bar). */
    private Ui.Element<?>[] withLast(PanelContext ctx, World w, List<Ui.Element<?>> out) {
        if (!Look.on()) out.add(lastLine(ctx, w));
        return out.toArray(Ui.Element[]::new);
    }

    // ---- time

    static final Map<String, Long> TIMES = Map.of("day", 1000L, "noon", 6000L, "sunset", 12000L, "night", 13000L, "midnight", 18000L);

    private Ui.Element<?>[] time(PanelContext ctx, World w) {
        Lang lang = plugin.lang();
        String managed = plugin.worlds().managed(w.getName()).get(WorldsLink.Aspect.TIME);
        if (managed != null) return withLast(ctx, w, new ArrayList<>(List.of(managedBox(ctx, w, WorldsLink.Aspect.TIME, managed))));
        Ui.Box tiles = Ui.row().gap(4);
        for (String t : List.of("day", "noon", "sunset", "night", "midnight"))
            tiles.child(Ui.button("time-" + t).label(lang.ref("time." + t)).onClick(a -> answer(a, plugin.actions().time(a.player(), w, TIMES.get(t)))));
        long now = w.getTime();
        // with an own day length the rule stays off and the driver's own stop is shown (0.5.0)
        Object clock = plugin.dayLength() != null ? plugin.dayLength().clockRuns(w) : plugin.core().compat().gameRules().value(w, "advance_time").orElse(Boolean.TRUE);
        Ui.Section s = Ui.section(lang.ref("time.title")).list()
                .child(Ui.text(ctx.text("time.now", "ticks", now, "clock", WorldActions.fmt(now / 1000.0 + 6 >= 24 ? now / 1000.0 - 18 : now / 1000.0 + 6))))
                .child(tiles)
                .child(Ui.slider("time-exact", lang.ref("time.exact")).range(0, 23900, 100).value(now / 100 * 100).format("{v}")
                        .onChange((a, value) -> answer(a, plugin.actions().time(a.player(), w, Math.round(value)))))
                .child(Look.asSwitch(Ui.toggle("clock", lang.ref("time.clock"))).description(lang.ref("time.clock-desc")).value(Boolean.TRUE.equals(clock))
                        .disabled(!may(ctx.player(), Section.CLOCK))
                        .onChange((a, value) -> answer(a, plugin.actions().clock(a.player(), w, value))));
        Ui.Section length = durations.dayLength(ctx, w);
        Ui.Section dayMoon = sky.dayMoon(ctx, w), sleep = sky.sleep(ctx, w), all = sky.allWorlds(ctx, w);
        // two columns: time + day and moon | day length + sleep + all worlds; the cards scroll, the page does not (0.5.0)
        if (Look.on()) return withLast(ctx, w, new ArrayList<>(List.of(columns("time-cards", List.of(s, dayMoon), List.of(length, sleep, all)))));
        return withLast(ctx, w, new ArrayList<>(List.of(s, dayMoon, length, sleep, all)));
    }

    /**
     * Two columns of cards, each column its own scrolling region (screen layout). Core scrolls a region by whole
     * children and leaves out a child that does not fit, so the cards are the region's children, not one row of both.
     */
    private static Ui.Element<?> columns(String id, List<Ui.Element<?>> left, List<Ui.Element<?>> right) {
        Ui.Box l = Ui.col().id(id + "-left").gap(4).scrollY(CARDS_PX), r = Ui.col().id(id + "-right").gap(4).scrollY(CARDS_PX);
        for (Ui.Element<?> e : left) l.child(card(e));
        for (Ui.Element<?> e : right) r.child(card(e));
        return Ui.row().id(id).gap(8).children(l.grow(1), r.grow(1));
    }

    // ---- weather

    static final List<Integer> DURATIONS = List.of(300, 600, 1800, 3600);

    private Ui.Element<?>[] weather(PanelContext ctx, ControlState.View v, World w) {
        Lang lang = plugin.lang();
        String managed = plugin.worlds().managed(w.getName()).get(WorldsLink.Aspect.WEATHER);
        if (managed != null) return withLast(ctx, w, new ArrayList<>(List.of(managedBox(ctx, w, WorldsLink.Aspect.WEATHER, managed))));
        String now = DurationActions.weather(w);
        Ui.Select duration = Ui.select("duration", lang.ref("weather.duration")).segmented();
        for (int d : DURATIONS) duration.option(Integer.toString(d), ctx.text("weather.minutes", "minutes", d / 60));
        duration.value(Integer.toString(v.weatherSeconds)).onChange((a, value) -> {
            int secs;
            try { secs = Integer.parseInt(value); } catch (NumberFormatException bad) { return Result.error("?"); }
            if (!DURATIONS.contains(secs)) return Result.error("?");
            plugin.state().of(a.player().getUniqueId()).weatherSeconds = secs;
            a.refresh();
            return Result.ok();
        });
        Ui.Box tiles = Ui.row().gap(4);
        for (String t : WorldActions.WEATHERS)
            tiles.child(Ui.button("weather-" + t).label(lang.ref("weather." + t)).onClick(a -> answer(a,
                    plugin.actions().weather(a.player(), w, t, plugin.state().of(a.player().getUniqueId()).weatherSeconds))));
        int left = DurationActions.remaining(w);
        Ui.Section set = Ui.section(lang.ref("weather.title")).list()
                .child(Ui.text(ctx.text("weather.now", "weather", ctx.text("weather." + now), "seconds", left / 20)))
                .child(duration).child(tiles);
        Ui.Section remaining = durations.weatherTime(ctx, w);
        Ui.Section cycle = sky.cycle(ctx, v, w), lengths = sky.lengths(ctx, w), lightning = sky.lightning(ctx, v, w);
        // two columns: set the weather + cycle and thunder | remaining time + lengths + lightning; the cards scroll (0.5.0)
        if (Look.on()) return withLast(ctx, w, new ArrayList<>(List.of(columns("weather-cards", List.of(set, cycle), List.of(remaining, lengths, lightning)))));
        return withLast(ctx, w, new ArrayList<>(List.of(set, cycle, remaining, lengths, lightning)));
    }

    // ---- difficulty

    private Ui.Element<?>[] difficulty(PanelContext ctx, World w) {
        Lang lang = plugin.lang();
        List<Ui.Element<?>> out = new ArrayList<>();
        String managed = plugin.worlds().managed(w.getName()).get(WorldsLink.Aspect.DIFFICULTY);
        if (managed != null) out.add(managedBox(ctx, w, WorldsLink.Aspect.DIFFICULTY, managed));
        else {
            Ui.Select d = Ui.select("difficulty", lang.ref("vanilla-difficulty.label")).segmented();
            for (Difficulty x : Difficulty.values()) d.option(x.name().toLowerCase(Locale.ROOT), lang.ref("vanilla-difficulty." + x.name().toLowerCase(Locale.ROOT)));
            d.value(w.getDifficulty().name().toLowerCase(Locale.ROOT)).onChange((a, value) -> {
                Difficulty chosen = parse(Difficulty.class, value);
                return chosen == null ? Result.error("?") : answer(a, plugin.actions().difficulty(a.player(), w, chosen));
            });
            out.add(card(Ui.section(lang.ref("vanilla-difficulty.title")).list().child(d)
                    .child(Ui.text(ctx.text(w.isHardcore() ? "vanilla-difficulty.hardcore-on" : "vanilla-difficulty.hardcore-off")).style(Ui.TextStyle.MUTED))
                    .child(Ui.text(ctx.text("vanilla-difficulty.command-note")).style(Ui.TextStyle.MUTED))));
        }
        Ui.Element<?> perPlayer = perPlayer(ctx, w);
        if (perPlayer != null) out.add(card(perPlayer));
        return withLast(ctx, w, out);
    }

    /**
     * "Difficulty per player": the part's own page and, for holders of vystormdifficulty.admin, its settings and the
     * online players with their choice (read only; the later player menu hooks in at {@link PerPlayer#rows}). While the
     * standalone plugin still runs, the old hint that opens its /difficulty.
     */
    private Ui.Element<?> perPlayer(PanelContext ctx, World w) {
        Lang lang = plugin.lang();
        Player viewer = ctx.player();
        var part = plugin.difficulty();
        if (part == null) {
            if (!plugin.standaloneDifficulty()) return null;
            return Ui.section(lang.ref("vanilla-difficulty.per-player")).list().child(Ui.text(ctx.text("vanilla-difficulty.plugin-hint")))
                    .child(Ui.button("difficulty-plugin").label(lang.ref("vanilla-difficulty.open-plugin")).onClick(a -> { a.closeAndThen(pl -> pl.performCommand("difficulty")); return Result.ok(); }));
        }
        var section = Ui.section(lang.ref("vanilla-difficulty.per-player")).list();
        if (!part.switchedOn()) return section.child(Ui.text(ctx.text("vanilla-difficulty.part-off")).style(Ui.TextStyle.MUTED));
        section.child(Ui.text(ctx.text("vanilla-difficulty.part-hint")).style(Ui.TextStyle.MUTED))
                .child(Ui.button("difficulty-page").label(lang.ref("vanilla-difficulty.open-plugin")).primary()
                        .onClick(a -> { a.closeAndThen(part::openPage); return Result.ok(); }));
        if (!PerPlayer.admin(viewer)) return section;
        section.child(Ui.button("difficulty-admin").label(lang.ref("vanilla-difficulty.open-admin"))
                .onClick(a -> { a.closeAndThen(pl -> part.openAdminPage(pl, w.getName())); return Result.ok(); }));
        var rows = PerPlayer.rows(plugin, viewer);
        if (rows.isEmpty()) section.child(Ui.text(ctx.text("vanilla-difficulty.nobody")).style(Ui.TextStyle.MUTED));
        else {
            Ui.Kv kv = Look.valuesRight(Ui.kv());
            for (String[] r : rows) kv.row(r[0], r[1]);
            section.child(Ui.text(ctx.text("vanilla-difficulty.players"))).child(kv);
        }
        return section;
    }

    // ---- border

    private Ui.Element<?>[] border(PanelContext ctx, ControlState.View v, World w) {
        Lang lang = plugin.lang();
        String managed = plugin.worlds().managed(w.getName()).get(WorldsLink.Aspect.BORDER);
        if (managed != null) return withLast(ctx, w, new ArrayList<>(List.of(managedBox(ctx, w, WorldsLink.Aspect.BORDER, managed))));
        WorldBorder b = w.getWorldBorder();
        double size = v.borderSize > 0 ? v.borderSize : Math.round(b.getSize());
        Ui.Kv now = Look.valuesRight(Ui.kv()).row(lang.ref("border.size"), WorldActions.fmt(Math.round(b.getSize())))
                .row(lang.ref("border.center"), WorldActions.fmt(b.getCenter().getX()) + " " + WorldActions.fmt(b.getCenter().getZ()))
                .row(lang.ref("border.warning"), b.getWarningDistance() + " / " + b.getWarningTime() + " s")
                .row(lang.ref("border.damage"), WorldActions.fmt(b.getDamageAmount()) + " / " + WorldActions.fmt(b.getDamageBuffer()));
        ActionPreview preview = plugin.actions().borderSizePreview(ctx.player(), w, size, v.borderSeconds);
        long secs = v.borderSeconds;
        Ui.Button apply = Ui.button("border-apply").label(lang.ref("border.apply"))
                .onClick(a -> confirmed(a, (pl, ok) -> plugin.actions().borderSize(pl, w, size, secs, ok)));
        if (preview.confirm()) Look.danger(apply); else apply.primary();
        // the size reaches 59,999,968: a number field would have more steps than Core's schema allows, so it is typed
        Ui.Section resize = Ui.section(lang.ref("border.resize")).list()
                .child(Ui.input("border-size", lang.ref("border.new-size")).chars(Ui.Chars.INTEGER).maxLength(8).value(WorldActions.fmt(size))
                        .onChange((a, value) -> {
                            double typed;
                            try { typed = Double.parseDouble(value == null ? "" : value.trim()); } catch (NumberFormatException bad) { return Result.error(lang.plain(a.player(), "border.bad-size")); }
                            if (!(typed >= 1 && typed <= WorldActions.MAX_BORDER)) return Result.error(lang.plain(a.player(), "border.bad-size"));
                            plugin.state().of(a.player().getUniqueId()).borderSize = typed;
                            a.refresh();
                            return Result.ok();
                        }))
                .child(Ui.number("border-seconds", lang.ref("border.over")).range(0, 86_400, 1).value(v.borderSeconds)
                        .onChange((a, value) -> { plugin.state().of(a.player().getUniqueId()).borderSeconds = Math.round(value); a.refresh(); return Result.ok(); }))
                .child(Ui.text(preview.text()).style(preview.confirm() ? Ui.TextStyle.WARN : Ui.TextStyle.MUTED))
                .child(apply);
        Ui.Section centre = Ui.section(lang.ref("border.center")).list()
                .child(Ui.buttons(
                        Ui.button("center-here").label(lang.ref("border.center-here")).onClick(a -> {
                            Location l = a.player().getLocation();
                            if (!w.equals(l.getWorld())) return Result.error(lang.plain(a.player(), "spawn.other-world"));
                            double x = l.getBlockX() + 0.5, z = l.getBlockZ() + 0.5;
                            return confirmed(a, (pl, ok) -> plugin.actions().borderCenter(pl, w, x, z, ok));
                        }),
                        Ui.button("center-pick").label(lang.ref("border.center-pick")).onClick(a -> pick(a, w, (pl, at) -> plugin.actions().borderCenter(pl, w, at.getX(), at.getZ(), false),
                                (pl, at) -> askConfirm(pl, (p2, ok) -> plugin.actions().borderCenter(p2, w, at.getX(), at.getZ(), ok))))));
        double[] warn = numberRange(0, Integer.MAX_VALUE, b.getWarningDistance());
        Ui.Section rest = Ui.section(lang.ref("border.more")).list()
                .child(Ui.number("warn-distance", lang.ref("border.warn-distance")).range(warn[0], warn[1], warn[2]).value(b.getWarningDistance())
                        .onChange((a, value) -> answer(a, plugin.actions().borderWarning(a.player(), w, (int) Math.round(value), b.getWarningTime()))))
                .child(Ui.number("warn-time", lang.ref("border.warn-time")).range(0, 86_400, 1).value(b.getWarningTime())
                        .onChange((a, value) -> answer(a, plugin.actions().borderWarning(a.player(), w, b.getWarningDistance(), (int) Math.round(value)))))
                .child(Ui.number("damage", lang.ref("border.damage-amount")).range(0, 100, 0.1).decimals(1).value(b.getDamageAmount())
                        .onChange((a, value) -> answer(a, plugin.actions().borderDamage(a.player(), w, value, b.getDamageBuffer()))))
                .child(Ui.number("buffer", lang.ref("border.damage-buffer")).range(0, 1000, 1).value(b.getDamageBuffer())
                        .onChange((a, value) -> answer(a, plugin.actions().borderDamage(a.player(), w, b.getDamageAmount(), value))));
        if (Look.on()) {   // two columns: now + resize | centre + more
            return withLast(ctx, w, new ArrayList<>(List.of(Ui.row().gap(8).children(
                    Ui.col().gap(4).grow(1).children(card(now), card(resize)),
                    Ui.col().gap(4).grow(1).children(card(centre), card(rest))))));
        }
        return withLast(ctx, w, new ArrayList<>(List.of(now, resize, centre, rest)));
    }

    Result pick(PanelAction a, World w, java.util.function.BiFunction<Player, Location, ActionResult> then) { return pick(a, w, then, null); }

    private Result pick(PanelAction a, World w, java.util.function.BiFunction<Player, Location, ActionResult> then,
                        java.util.function.BiConsumer<Player, Location> needsConfirm) {
        WorldPick pick = WorldPick.builder(plugin.lang().ref("pick.title")).target(PickKind.POSITION).reach(64)
                .worlds(x -> x.equals(w))
                .onPick((viewer, c) -> {
                    if (!(c.target() instanceof Picked.Position pos)) return Result.error(plugin.lang().plain(viewer, "pick.wrong"));
                    Location at = new Location(w, pos.at().x(), pos.at().y(), pos.at().z(), pos.yaw(), 0);
                    ActionResult r = then.apply(viewer, at);
                    if (r.code().equals(ActionResult.NEEDS_CONFIRM) && needsConfirm != null) {
                        Bukkit.getScheduler().runTaskLater(plugin.owner(), () -> { if (viewer.isOnline()) needsConfirm.accept(viewer, at); }, 2L);
                        return Result.ok();
                    }
                    plugin.state().of(viewer.getUniqueId()).notice = r.isOk() ? null : r.message();
                    return r.isOk() ? Result.ok(r.message()) : Result.error(r.message());
                }).build();
        return plugin.core().gui().pickers().world(a, pick);
    }

    // ---- spawn

    private Ui.Element<?>[] spawn(PanelContext ctx, World w) {
        Lang lang = plugin.lang();
        List<Ui.Element<?>> out = new ArrayList<>();
        if (plugin.portalsSpawn()) out.add(card(Ui.section(lang.ref("spawn.portals-title")).list().child(Ui.text(ctx.text("spawn.portals")).style(Ui.TextStyle.WARN))
                .child(Ui.button("portals-setspawn").label(lang.ref("spawn.portals-here")).onClick(a -> { a.closeAndThen(pl -> pl.performCommand("vportal setspawn")); return Result.ok(); }))));
        String managed = plugin.worlds().managed(w.getName()).get(WorldsLink.Aspect.SPAWN);
        if (managed != null) out.add(managedBox(ctx, w, WorldsLink.Aspect.SPAWN, managed));
        else {
            Location s = w.getSpawnLocation();
            out.add(card(Ui.section(lang.ref("spawn.title")).list()
                    .child(Ui.text(ctx.text("spawn.now", "x", s.getBlockX(), "y", s.getBlockY(), "z", s.getBlockZ(), "world", w.getName())))
                    .child(Ui.buttons(
                            Ui.button("spawn-here").label(lang.ref("spawn.here")).primary().onClick(a -> answer(a, plugin.actions().spawn(a.player(), w, a.player().getLocation()))),
                            Ui.button("spawn-pick").label(lang.ref("spawn.pick")).onClick(a -> pick(a, w, (pl, at) -> plugin.actions().spawn(pl, w, at)))))));
        }
        if (may(ctx.player(), Section.DEFAULT_GAME_MODE)) {
            Ui.Select mode = Ui.select("default-mode", lang.ref("spawn.default-mode")).segmented();
            for (GameMode m : List.of(GameMode.SURVIVAL, GameMode.CREATIVE, GameMode.ADVENTURE, GameMode.SPECTATOR))
                mode.option(m.name().toLowerCase(Locale.ROOT), lang.ref("mode." + m.name().toLowerCase(Locale.ROOT)));
            mode.value(Bukkit.getDefaultGameMode().name().toLowerCase(Locale.ROOT))
                    .onChange((a, value) -> {
                        GameMode m = parse(GameMode.class, value);
                        return m == null ? Result.error("?") : answer(a, plugin.actions().defaultGameMode(a.player(), m));
                    });
            Ui.Section ds = Ui.section(lang.ref("spawn.default-mode")).list().child(mode);
            String enforced = plugin.worlds().managed(w.getName()).get(WorldsLink.Aspect.GAME_MODE);
            if (enforced != null) ds.child(Ui.text(ctx.text("spawn.worlds-mode", "mode", enforced, "world", w.getName())).style(Ui.TextStyle.WARN));
            out.add(card(ds));
        }
        return withLast(ctx, w, out);
    }

    // ---- log

    private Ui.Element<?>[] log(PanelContext ctx, World w) {
        List<ActionLogEntry> recent = plugin.core().admin().actions().log(plugin.owner()).recent(12);
        Ui.Table t = Ui.table("log").column("when", plugin.lang().ref("log.when")).column("who", plugin.lang().ref("log.who"))
                .column("what", plugin.lang().ref("log.what")).column("result", plugin.lang().ref("log.result")).empty(plugin.lang().ref("log.empty"));
        int n = 0;
        for (ActionLogEntry e : recent)
            t.row(Ui.row("l" + n++).cell(LogLines.when(e)).cell(e.actorName()).cell(LogLines.what(e)).cell(e.result()));
        // the list scrolls inside its card, the page does not
        return new Ui.Element<?>[]{card(Look.on() ? Ui.col().scrollY(170).child(t) : t), Ui.text(ctx.text("log.more")).style(Ui.TextStyle.MUTED)};
    }
}
