package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.actions.ActionLogEntry;
import Vystorm.vystorm_core.actions.ActionPreview;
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
import Vystorm.vystorm_core.picker.PlayerPick;
import Vystorm.vystorm_core.picker.WorldPick;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BiFunction;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * The Server menu as one Core panel ({@code server}, argument: a page key) in the look of the World and Player pages:
 * a top bar with the search of the list pages, the page tabs (Whitelist, Bans, Saves, Datapacks, Tick, Forceload,
 * Info), cards per page, and on the pages with small forms (ban expiry, tick step, rate and sprint, idle timeout) the
 * bottom bar with Copy as command, Cancel and Run. Every run goes through {@link ServerActions}; danger actions ask once
 * more on the server (Core's confirm dialog). Pages and buttons whose nodes the viewer lacks are hidden. Spectators and
 * players without a screen get {@link ServerChest}.
 */
final class ServerMenu {
    /** Internal part of this class, see {@link ServerWorldPages}; made on first use (stateless, a second copy from a race does no harm). */
    private ServerWorldPages worldPagesPart;
    private ServerWorldPages worldPages() { ServerWorldPages h = worldPagesPart; if (h == null) worldPagesPart = h = new ServerWorldPages(this); return h; }
    /** Internal part of this class, see {@link ServerAccessPages}; made on first use (stateless, a second copy from a race does no harm). */
    private ServerAccessPages accessPart;
    private ServerAccessPages access() { ServerAccessPages h = accessPart; if (h == null) accessPart = h = new ServerAccessPages(this); return h; }
    static final String PANEL = "server";
    static final String ARG_APPLIED = "control.server-arg";
    /** Rows of one list on the screen (the rest is found by the search). */
    static final int MAX_ROWS = 60;
    static final int LIST_PX = 150;
    static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ROOT).withZone(ZoneId.systemDefault());
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT).withZone(ZoneId.systemDefault());
    /** The pages that have small forms and so the bottom bar. */
    static final List<String> FORM_PAGES = List.of("bans", "tick", "info");

    final FullMode plugin;
    private final Panels panels;

    ServerMenu(FullMode plugin) {
        this.plugin = plugin;
        this.panels = plugin.core().gui().panels().of(plugin.owner());
    }

    void register() {
        panels.register(PANEL, PanelSpec.builder(plugin.lang().ref("server.title"))
                .access(plugin::mayServer)
                .contextFallback((p, fc) -> { applyArg(plugin.state().of(p.getUniqueId()), fc.arg()); ServerChest.open(plugin, p); })
                .render(ctx -> {
                    if (ctx.session().get(ARG_APPLIED) == null) {
                        ctx.session().put(ARG_APPLIED, Boolean.TRUE);
                        applyArg(plugin.state().of(ctx.player().getUniqueId()), ctx.arg());
                    }
                    return render(ctx);
                }).build());
    }

    /** A page key as the argument chooses that page. */
    static void applyArg(ControlState.View v, String arg) {
        ServerPage p = ServerPage.of(arg == null ? null : arg.trim().toLowerCase(Locale.ROOT));
        if (p != null && !p.key().equals(v.serverPage)) { v.serverPage = p.key(); v.serverForm = null; v.serverSearch = ""; }
    }

    /** Opens the menu; the chest when no screen can open. */
    void open(Player p) {
        PanelOpenResult r;
        try { r = panels.open(p, PANEL, plugin.state().of(p.getUniqueId()).serverPage); } catch (RuntimeException failure) { r = PanelOpenResult.NONE; }
        if (r == null || r == PanelOpenResult.NONE) ServerChest.open(plugin, p);
    }

    // ---- access

    /** Whether the page exists on this server (Tick needs the tick manager). */
    static boolean exists(ServerPage page) {
        if (page == ServerPage.FUNCTIONS) return ServerTools.any();
        return page != ServerPage.TICK || ServerActions.tickAvailable();
    }

    boolean may(Player p, List<String> nodes) { return plugin.core().admin().actions().missing(p, nodes) == null; }

    boolean may(Player p, ServerAction a) { return may(p, a.nodes); }

    boolean may(Player p, ServerPage page) {
        if (!exists(page)) return false;
        for (List<String> n : page.anyOf) if (may(p, n)) return true;
        return false;
    }

    /** The pages the viewer may use, in tab order. */
    List<ServerPage> visible(Player p) {
        List<ServerPage> out = new ArrayList<>();
        for (ServerPage s : ServerPage.values()) if (may(p, s)) out.add(s);
        return out;
    }

    // ---- results and confirms

    Result answer(PanelAction a, ActionResult r) {
        ControlState.View v = plugin.state().of(a.player().getUniqueId());
        v.notice = r.isOk() ? (r.message().isEmpty() || r.message().equals(plugin.lang().plain(a.player(), "action.done")) ? null : r.message())
                : (r.message().isEmpty() ? plugin.lang().plain(a.player(), "result." + r.code()) : r.message());
        if (r.code().equals(ActionResult.NO_PERMISSION)) v.notice = plugin.lang().plain(a.player(), "result.no-permission-node", "node", r.message());
        a.refresh();
        return r.isOk() ? Result.ok(r.message()) : Result.error(v.notice == null ? r.code() : v.notice);
    }

    /** Runs an action; when Core's runner needs a confirm, Core's confirm dialog asks with the action's own line. */
    Result confirmed(PanelAction a, ActionPreview preview, BiFunction<Player, Boolean, ActionResult> action) {
        ActionResult first = action.apply(a.player(), false);
        if (!first.code().equals(ActionResult.NEEDS_CONFIRM)) {
            if (first.isOk()) plugin.state().of(a.player().getUniqueId()).serverForm = null;
            return answer(a, first);
        }
        String text = preview == null ? plugin.lang().plain(a.player(), "player.confirm-text") : preview.text();
        a.closeAndThen(p -> askConfirm(p, text, action));
        return Result.ok();
    }

    void askConfirm(Player p, String text, BiFunction<Player, Boolean, ActionResult> action) { askConfirm(p, text, action, this::open); }

    /** Core's confirm dialog; Confirm runs the action with {@code confirmed}, then {@code reopen} (screen or chest). */
    void askConfirm(Player p, String text, BiFunction<Player, Boolean, ActionResult> action, java.util.function.Consumer<Player> reopen) {
        plugin.core().dialogs().confirm(plugin.owner(), p, plugin.lang().ref("player.confirm-title"), text, () -> {
            ActionResult r = action.apply(p, true);
            ControlState.View v = plugin.state().of(p.getUniqueId());
            v.notice = r.isOk() ? (r.message().isEmpty() || r.message().equals(plugin.lang().plain(p, "action.done")) ? null : r.message())
                    : (r.message().isEmpty() ? plugin.lang().plain(p, "result." + r.code()) : r.message());
            if (r.isOk()) v.serverForm = null;
            reopen.accept(p);
        }, () -> reopen.accept(p), Player::isOnline);
    }

    // ---- page

    Panel render(PanelContext ctx) {
        Lang lang = plugin.lang();
        Player p = ctx.player();
        boolean look = Look.on();
        ControlState.View v = plugin.state().of(p.getUniqueId());
        List<ServerPage> visible = visible(p);
        ServerPage page = ServerPage.of(v.serverPage);
        if (page == null || !visible.contains(page)) page = visible.isEmpty() ? ServerPage.WHITELIST : visible.getFirst();
        v.serverPage = page.key();
        ServerAction formAction = ServerActions.formAction(v.serverForm);
        if (formAction != null && (!may(p, formAction) || !FORM_PAGES.contains(page.key()))) v.serverForm = null;

        List<Ui.Element<?>> top = new ArrayList<>();
        boolean searchable = page == ServerPage.WHITELIST || page == ServerPage.BANS || page == ServerPage.DATAPACKS || page == ServerPage.FUNCTIONS;
        if (look) {
            Ui.Box bar = Look.bar(Ui.row().gap(6)).child(Ui.text(ctx.text("server.bar", "server", Bukkit.getName())).style(Ui.TextStyle.MUTED).nowrap().grow(2));
            if (searchable) bar.child(Ui.text(ctx.text("home.search")).style(Ui.TextStyle.MUTED).nowrap().width(48)).child(search(ctx, v).width(170));
            top.add(bar);
        } else if (searchable) top.add(search(ctx, v));
        if (v.notice != null) top.add(Ui.text(v.notice).style(Ui.TextStyle.WARN).id("notice"));

        Ui.Tabs tabs = Ui.tabs("page").select(page.key()).onTab((a, value) -> {
            ControlState.View view = plugin.state().of(a.player().getUniqueId());
            if (!value.equals(view.serverPage)) { view.serverPage = value; view.serverForm = null; view.serverSearch = ""; view.notice = null; }
            a.refresh();
            return Result.ok();
        });
        for (ServerPage s : visible) {
            Object label = lang.ref("stab." + s.key());
            // closed tabs are lazy: Core screens switch a plain tab only locally and never call onTab
            if (s != page) { tabs.lazyTab(s.key(), label); continue; }
            tabs.tab(s.key(), label, switch (s) {
                case WHITELIST -> access().whitelist(ctx, v);
                case BANS -> access().bans(ctx, v);
                case SAVES -> worldPages().saves(ctx);
                case DATAPACKS -> worldPages().datapacks(ctx, v);
                case TICK -> worldPages().tick(ctx, v);
                case FORCELOAD -> worldPages().forceload(ctx, v);
                case INFO -> worldPages().info(ctx, v);
                case FUNCTIONS -> plugin.serverToolsPage().functions(ctx, v);
                case BROADCAST -> plugin.serverToolsPage().broadcast(ctx, v);
            });
        }
        if (visible.isEmpty()) top.add(Ui.text(ctx.text("menu.nothing")).style(Ui.TextStyle.MUTED));
        else top.add(tabs);

        Object title = look ? ctx.text("server.title-page", "page", ctx.text("stab." + page.key())) : lang.ref("server.title");
        Panel panel = Panel.page(title).subtitle(ctx.text("server.subtitle", "online", Bukkit.getOnlinePlayers().size(), "max", Bukkit.getMaxPlayers(),
                        "worlds", Bukkit.getWorlds().size(), "server", Bukkit.getName() + " " + Bukkit.getBukkitVersion().split("-")[0]))
                .icon(Ui.item(Material.REPEATING_COMMAND_BLOCK)).size(Panel.Size.LARGE).children(top.toArray(Ui.Element[]::new));
        if (FORM_PAGES.contains(page.key()) && !visible.isEmpty()) panel.footer(footer(ctx, v));
        else if (ServerToolsPage.has(page) && visible.contains(page)) panel.footer(plugin.serverToolsPage().footer(ctx, page));
        Look.back(panel, HomeMenu.PANEL);
        String[] last = lastText(ctx);
        Look.footer(panel, last[0], last[1], last[2]);
        return panel;
    }

    private Ui.Input search(PanelContext ctx, ControlState.View v) {
        return Ui.input("server-search", Look.on() ? "" : plugin.lang().ref("home.search")).value(v.serverSearch).maxLength(32).placeholder(plugin.lang().ref("server.search-hint"))
                .search((a, value) -> { plugin.state().of(a.player().getUniqueId()).serverSearch = value == null ? "" : value.trim(); a.refresh(); return Result.ok(); });
    }

    static Ui.Box card(Ui.Box box) { return Look.on() ? Look.card(box) : box; }

    /** A group title: gold text on the screen layout (as on the player page), a heading elsewhere. */
    Ui.Element<?> group(PanelContext ctx, String key, Object... args) {
        return Look.group(ctx.text(key, args), ctx.text(key, args));
    }

    /** One list row: a name, a small line under it, buttons at the right. */
    Ui.Box row(String name, String under, Ui.Element<?>... buttons) { return row(null, name, under, buttons); }

    /** One list row with an icon (a player's real head on screens) in front. */
    Ui.Box row(Ui.ItemIcon icon, String name, String under, Ui.Element<?>... buttons) {
        Ui.Box r = Look.listRow(Ui.row().gap(6), false);
        if (icon != null) r.child(icon.size(16));
        r.child(Ui.col().gap(1).grow(5).children(Ui.text(name).nowrap(), Look.small(Ui.text(under.isEmpty() ? " " : under).style(Ui.TextStyle.MUTED).nowrap())));
        for (Ui.Element<?> b : buttons) r.child(b);
        return r;
    }

    static String id(String s) { return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_.:/-]", "_"); }

    /** "and 12 more: search to find them". */
    void more(PanelContext ctx, Ui.Box list, int all) {
        if (all > MAX_ROWS) list.child(Look.small(Ui.text(ctx.text("server.more", "count", all - MAX_ROWS)).style(Ui.TextStyle.MUTED)));
    }

    // ---- whitelist

    PlayerPick whitelistPick() { return access().whitelistPick(); }

    // ---- bans

    Ui.Element<?> formCard(PanelContext ctx, String title, boolean danger, ActionPreview preview, Ui.Element<?>... fields) { return worldPages().formCard(ctx, title, danger, preview, fields); }

    // ---- saves

    // ---- datapacks

    // ---- tick

    static String tps(double[] tps) {
        if (tps == null || tps.length == 0) return "-";
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < Math.min(3, tps.length); i++) parts.add(String.format(Locale.ROOT, "%.1f", Math.min(tps[i], 20.0 * 100)));
        return String.join(" / ", parts);
    }

    // ---- forceload

    World forceWorld(Player p, ControlState.View v) { return worldPages().forceWorld(p, v); }

    /** Core's area pick (two corners, full height); the box's chunks are forced after a confirm. */
    Result pickArea(PanelAction a, World w) { return plugin.core().gui().pickers().world(a, areaPick(w, this::open)); }

    WorldPick areaPick(World w, java.util.function.Consumer<Player> reopen) { return worldPages().areaPick(w, reopen); }

    // ---- info and idle timeout

    static String shortVersion(String v) {
        if (v == null) return "-";
        v = v.trim();
        return v.length() > 48 ? v.substring(0, 48) + "..." : v;
    }

    static String worldNames() {
        List<String> names = new ArrayList<>();
        for (World w : Bukkit.getWorlds()) names.add(w.getName());
        String s = names.size() + ": " + String.join(", ", names);
        return s.length() > 60 ? s.substring(0, 60) + "..." : s;
    }

    // ---- bottom bar

    private Ui.Button[] footer(PanelContext ctx, ControlState.View v) {
        Lang lang = plugin.lang();
        ActionPreview preview = plugin.serverActions().formPreview(ctx.player(), v);
        boolean open = v.serverForm != null && preview != null;
        Ui.Button copy = Ui.button("copy").label(lang.ref("player.copy")).disabled(!open).onClick(a -> {
            ActionPreview p = plugin.serverActions().formPreview(a.player(), plugin.state().of(a.player().getUniqueId()));
            if (p == null) return Result.error(lang.plain(a.player(), "player.refused.no-form"));
            plugin.core().admin().actions().copyAsCommand(a.player(), p);
            return Result.ok(lang.plain(a.player(), "footer.copied"));
        });
        Ui.Button cancel = Ui.button("cancel").label(lang.ref("player.cancel")).disabled(!open).onClick(a -> {
            plugin.state().of(a.player().getUniqueId()).serverForm = null;
            a.refresh();
            return Result.ok();
        });
        Object runLabel = open ? ctx.text("server.run." + v.serverForm) : lang.ref("player.run-none");
        Ui.Button run = Ui.button("run").label(runLabel).primary().disabled(!open).onClick(a -> {
            ControlState.View view = plugin.state().of(a.player().getUniqueId());
            ActionPreview p = plugin.serverActions().formPreview(a.player(), view);
            return confirmed(a, p, (pl, ok) -> plugin.serverActions().runForm(pl, plugin.state().of(pl.getUniqueId()), ok));
        });
        return new Ui.Button[]{copy, cancel, run};
    }

    /** The newest line of the log about a server action (or "nothing yet"). */
    String[] lastText(PanelContext ctx) {
        try {
            for (ActionLogEntry e : plugin.core().admin().actions().log(plugin.owner()).recent(50)) {
                if (ServerAction.byId(e.action()) == null) continue;
                return PlayerMenu.lastOf(ctx, e);
            }
        } catch (RuntimeException none) { /* below */ }
        return new String[]{ctx.text("server.last-none"), "", "muted"};
    }

    static String day(Instant i) { return DAY.format(i); }
}
