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
import Vystorm.vystorm_core.picker.AreaHeight;
import Vystorm.vystorm_core.picker.AreaRules;
import Vystorm.vystorm_core.picker.PickKind;
import Vystorm.vystorm_core.picker.PickReturn;
import Vystorm.vystorm_core.picker.PickedPlayer;
import Vystorm.vystorm_core.picker.Picked;
import Vystorm.vystorm_core.picker.PlayerPick;
import Vystorm.vystorm_core.picker.PlayerSource;
import Vystorm.vystorm_core.picker.WorldPick;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.BiFunction;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.ServerTickManager;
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
    static final String PANEL = "server";
    static final String ARG_APPLIED = "control.server-arg";
    /** Rows of one list on the screen (the rest is found by the search). */
    static final int MAX_ROWS = 60;
    static final int LIST_PX = 150;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ROOT).withZone(ZoneId.systemDefault());
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT).withZone(ZoneId.systemDefault());
    /** The pages that have small forms and so the bottom bar. */
    static final List<String> FORM_PAGES = List.of("bans", "tick", "info");

    private final FullMode plugin;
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

    private Result answer(PanelAction a, ActionResult r) {
        ControlState.View v = plugin.state().of(a.player().getUniqueId());
        v.notice = r.isOk() ? (r.message().isEmpty() || r.message().equals(plugin.lang().plain(a.player(), "action.done")) ? null : r.message())
                : (r.message().isEmpty() ? plugin.lang().plain(a.player(), "result." + r.code()) : r.message());
        if (r.code().equals(ActionResult.NO_PERMISSION)) v.notice = plugin.lang().plain(a.player(), "result.no-permission-node", "node", r.message());
        a.refresh();
        return r.isOk() ? Result.ok(r.message()) : Result.error(v.notice == null ? r.code() : v.notice);
    }

    /** Runs an action; when Core's runner needs a confirm, Core's confirm dialog asks with the action's own line. */
    private Result confirmed(PanelAction a, ActionPreview preview, BiFunction<Player, Boolean, ActionResult> action) {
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
                case WHITELIST -> whitelist(ctx, v);
                case BANS -> bans(ctx, v);
                case SAVES -> saves(ctx);
                case DATAPACKS -> datapacks(ctx, v);
                case TICK -> tick(ctx, v);
                case FORCELOAD -> forceload(ctx, v);
                case INFO -> info(ctx, v);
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

    private static Ui.Box card(Ui.Box box) { return Look.on() ? Look.card(box) : box; }

    /** A group title: gold text on the screen layout (as on the player page), a heading elsewhere. */
    private Ui.Element<?> group(PanelContext ctx, String key, Object... args) {
        return Look.group(ctx.text(key, args), ctx.text(key, args));
    }

    /** One list row: a name, a small line under it, buttons at the right. */
    private Ui.Box row(String name, String under, Ui.Element<?>... buttons) { return row(null, name, under, buttons); }

    /** One list row with an icon (a player's real head on screens) in front. */
    private Ui.Box row(Ui.ItemIcon icon, String name, String under, Ui.Element<?>... buttons) {
        Ui.Box r = Look.listRow(Ui.row().gap(6), false);
        if (icon != null) r.child(icon.size(16));
        r.child(Ui.col().gap(1).grow(5).children(Ui.text(name).nowrap(), Look.small(Ui.text(under.isEmpty() ? " " : under).style(Ui.TextStyle.MUTED).nowrap())));
        for (Ui.Element<?> b : buttons) r.child(b);
        return r;
    }

    private static String id(String s) { return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_.:/-]", "_"); }

    /** "and 12 more: search to find them". */
    private void more(PanelContext ctx, Ui.Box list, int all) {
        if (all > MAX_ROWS) list.child(Look.small(Ui.text(ctx.text("server.more", "count", all - MAX_ROWS)).style(Ui.TextStyle.MUTED)));
    }

    // ---- whitelist

    private Ui.Element<?>[] whitelist(PanelContext ctx, ControlState.View v) {
        Lang lang = plugin.lang();
        Player viewer = ctx.player();
        ServerActions actions = plugin.serverActions();
        boolean on = Bukkit.hasWhitelist(), enforced = Bukkit.isWhitelistEnforced();
        int unlisted = ServerActions.unlisted().size();
        Ui.Toggle sw = Look.asSwitch(Ui.toggle("wl-on", lang.ref("server.whitelist.switch")).description(lang.ref("server.whitelist.switch-desc")).value(on))
                .tooltip(on ? "/whitelist off" : "/whitelist on")
                .onChange((a, value) -> confirmed(a, actions.whitelistSwitchPreview(a.player(), value), (pl, ok) -> actions.whitelistSwitch(pl, value, ok)));
        Ui.Toggle en = Look.asSwitch(Ui.toggle("wl-enforce", lang.ref("server.whitelist.enforce")).description(lang.ref("server.whitelist.enforce-desc")).value(enforced))
                .onChange((a, value) -> confirmed(a, actions.enforcePreview(a.player(), value), (pl, ok) -> actions.enforce(pl, value, ok)));
        Ui.Box state = card(Ui.col().gap(3)).child(group(ctx, "server.whitelist.state")).child(sw).child(en)
                .child(Ui.text(ctx.text(unlisted == 0 ? "server.whitelist.all-listed" : "server.whitelist.unlisted", "count", unlisted))
                        .style(unlisted > 0 && on && enforced ? Ui.TextStyle.WARN : Ui.TextStyle.MUTED).maxLines(2))
                .child(Ui.button("wl-add").label(lang.ref("server.whitelist.add")).primary().onClick(this::pickForWhitelist))
                .child(Look.small(Ui.text(ctx.text("server.whitelist.note")).style(Ui.TextStyle.MUTED).maxLines(3)));

        List<OfflinePlayer> listed = ServerActions.whitelisted(v.serverSearch);
        Ui.Box list = Ui.col().id("wl-list").gap(2).scrollY(Look.on() ? LIST_PX : 300);
        if (listed.isEmpty()) list.child(Ui.text(ctx.text(v.serverSearch.isBlank() ? "server.whitelist.empty" : "home.none")).style(Ui.TextStyle.MUTED));
        for (OfflinePlayer o : listed.subList(0, Math.min(MAX_ROWS, listed.size()))) {
            String name = ServerActions.name(o);
            UUID id = o.getUniqueId();
            Player online = PlayerMenu.online(id);
            String under = online != null && online.isOnline() ? ctx.text("server.whitelist.online") : ctx.text("server.whitelist.offline") + (o.isOp() ? "  |  op" : "");
            list.child(row(Look.head(id, name), name, under, Ui.button("wl-rm-" + id).label(lang.ref("server.whitelist.remove")).tooltip("/whitelist remove " + name)
                    .onClick(a -> answer(a, actions.whitelistAdd(a.player(), id, name, false)))));
        }
        more(ctx, list, listed.size());
        Ui.Box people = card(Ui.col().gap(2).grow(2)).child(group(ctx, "server.whitelist.list", "count", Bukkit.getWhitelistedPlayers().size())).child(list);
        if (Look.on()) return new Ui.Element<?>[]{Ui.row().gap(8).children(state.grow(1), people)};
        return new Ui.Element<?>[]{state, people};
    }

    /** Core's player picker (online, recent, search: also players who are offline now); the choice goes on the whitelist. */
    private Result pickForWhitelist(PanelAction from) {
        PlayerPick pick = whitelistPick();
        PickReturn after = PickReturn.to(this::open);
        from.closeAndThen(p -> plugin.core().gui().pickers().players(plugin.owner(), p, pick, after));
        return Result.ok();
    }

    /** The pick of the whitelist's Add (screen and chest): players not on the list yet. */
    PlayerPick whitelistPick() {
        return PlayerPick.builder(plugin.lang().ref("server.whitelist.pick-title"))
                .sources(PlayerSource.ONLINE, PlayerSource.RECENT, PlayerSource.SEARCH).includeSelf(true)
                .filter((viewer, c) -> !Bukkit.getOfflinePlayer(c.id()).isWhitelisted())
                .onPick((admin, picks) -> {
                    if (picks.chosen().isEmpty()) return Result.ok();
                    PickedPlayer c = picks.chosen().getFirst();
                    ActionResult r = plugin.serverActions().whitelistAdd(admin, c.id(), c.name(), true);
                    ControlState.View view = plugin.state().of(admin.getUniqueId());
                    view.notice = r.isOk() ? plugin.lang().plain(admin, "server.whitelist.added", "player", c.name())
                            : r.message().isEmpty() ? plugin.lang().plain(admin, "result." + r.code()) : r.message();
                    return Result.ok();
                }).build();
    }

    // ---- bans

    private Ui.Element<?>[] bans(PanelContext ctx, ControlState.View v) {
        Lang lang = plugin.lang();
        Player viewer = ctx.player();
        ServerActions actions = plugin.serverActions();
        List<Ui.Element<?>> out = new ArrayList<>();
        if (may(viewer, ServerAction.BANLIST)) {
            List<ServerActions.Ban> bans = ServerActions.bans(false, v.serverSearch);
            Ui.Box list = Ui.col().id("ban-list").gap(2).scrollY(Look.on() ? LIST_PX : 300);
            if (bans.isEmpty()) list.child(Ui.text(ctx.text(v.serverSearch.isBlank() ? "server.bans.empty" : "home.none")).style(Ui.TextStyle.MUTED));
            for (ServerActions.Ban b : bans.subList(0, Math.min(MAX_ROWS, bans.size()))) list.child(banRow(ctx, v, b));
            more(ctx, list, bans.size());
            out.add(card(Ui.col().gap(2)).child(group(ctx, "server.bans.players", "count", ServerActions.bans(false, "").size())).child(list));
        }
        if (may(viewer, ServerAction.IP_LIST)) {
            List<ServerActions.Ban> ips = ServerActions.bans(true, v.serverSearch);
            Ui.Box list = Ui.col().id("ip-list").gap(2).scrollY(Look.on() ? 90 : 200);
            if (ips.isEmpty()) list.child(Ui.text(ctx.text("server.bans.ip-empty")).style(Ui.TextStyle.MUTED));
            for (ServerActions.Ban b : ips.subList(0, Math.min(MAX_ROWS, ips.size()))) list.child(banRow(ctx, v, b));
            more(ctx, list, ips.size());
            out.add(card(Ui.col().gap(2)).child(group(ctx, "server.bans.ips", "count", ServerActions.bans(true, "").size())).child(list)
                    .child(Look.small(Ui.text(ctx.text("server.bans.ip-masked")).style(Ui.TextStyle.MUTED).maxLines(2))));
        }
        if (("expiry".equals(v.serverForm) || "ip-expiry".equals(v.serverForm))) {
            ServerActions.Ban b = ServerActions.banByKey(v.formKey, "ip-expiry".equals(v.serverForm));
            ActionPreview preview = b == null ? null : actions.expiryPreview(viewer, b, v.expiry);
            if (preview == null) v.serverForm = null;
            else {
                Ui.Select d = Look.inlineChips(Ui.select("expiry-duration", lang.ref("server.bans.new-expiry")));
                for (String k : PlayerActions.DURATIONS) d.option(k, lang.ref(PlayerActions.durationKey(k)));
                d.value(v.expiry).onChange((x, value) -> {
                    if (!PlayerActions.DURATIONS.contains(value)) return Result.error("?");
                    plugin.state().of(x.player().getUniqueId()).expiry = value;
                    x.refresh();
                    return Result.ok();
                });
                Ui.Element<?> form = formCard(ctx, ctx.text("server.bans.form-expiry", "player", b.shown()), b.ip(), preview, d);
                // screen layout: the lists on the left, the form on the right, so the form needs no scrolling
                if (Look.on() && !out.isEmpty())
                    return new Ui.Element<?>[]{Ui.row().gap(8).children(Ui.col().gap(4).grow(3).children(out.toArray(Ui.Element[]::new)), Ui.col().grow(2).child(form))};
                out.add(form);
            }
        }
        if (out.isEmpty()) out.add(Ui.text(ctx.text("menu.nothing")).style(Ui.TextStyle.MUTED));
        return out.toArray(Ui.Element[]::new);
    }

    private Ui.Box banRow(PanelContext ctx, ControlState.View v, ServerActions.Ban b) {
        Lang lang = plugin.lang();
        Player viewer = ctx.player();
        ServerActions actions = plugin.serverActions();
        String key = b.key();
        boolean ip = b.ip();
        String under = ctx.text("server.bans.row", "until", actions.until(viewer, b.expires()), "source", b.source() == null || b.source().isBlank() ? "-" : b.source(),
                "reason", b.reason() == null || b.reason().isBlank() ? "-" : b.reason(), "day", b.created() == null ? "-" : DAY.format(b.created().toInstant()));
        List<Ui.Element<?>> buttons = new ArrayList<>();
        ServerAction pardon = ip ? ServerAction.IP_PARDON : ServerAction.BAN_PARDON, expiry = ip ? ServerAction.IP_EXPIRY : ServerAction.BAN_EXPIRY;
        String form = ip ? "ip-expiry" : "expiry";
        if (!plugin.hideDenied() || may(viewer, expiry)) {
            Ui.Button e = Ui.button((ip ? "ipx-" : "bx-") + key).label(lang.ref("server.bans.expiry")).disabled(!may(viewer, expiry)).onClick(a -> {
                ControlState.View view = plugin.state().of(a.player().getUniqueId());
                view.serverForm(form, key);
                view.notice = null;
                a.refresh();
                return Result.ok();
            });
            if (form.equals(v.serverForm) && key.equals(v.formKey)) Look.chosen(e);
            buttons.add(e);
        }
        if (!plugin.hideDenied() || may(viewer, pardon)) {
            Ui.Button u = Ui.button((ip ? "ipu-" : "bu-") + key).label(lang.ref("player.unban")).disabled(!may(viewer, pardon))
                    .onClick(a -> confirmed(a, actions.pardonPreview(a.player(), b), (pl, ok) -> actions.pardon(pl, key, ip, ok)));
            if (ip) Look.danger(u); else u.tooltip("/pardon " + b.shown());
            buttons.add(u);
        }
        return row(ip || b.id() == null ? null : Look.head(b.id(), b.shown()), b.shown(), under, buttons.toArray(Ui.Element[]::new));
    }

    /** The small form card of a page: its fields, what will run, the vanilla command (or why there is none). */
    private Ui.Element<?> formCard(PanelContext ctx, String title, boolean danger, ActionPreview preview, Ui.Element<?>... fields) {
        Ui.Section s = Look.framed(Ui.section(title).variant(danger ? Ui.Variant.ERROR : Ui.Variant.CARD));
        s.id("form");
        for (Ui.Element<?> f : fields) s.child(f);
        s.child(Ui.text(preview.text()).maxLines(2));
        s.child(Look.captioned(ctx.text("items.runs"), preview.apiCall()));
        String command = preview.command() == null ? "-" : preview.command();
        s.child(Look.small(Ui.text(ctx.text("player.copy-line", "command", command, "note", preview.commandNote().isEmpty() ? "" : "(" + preview.commandNote() + ")"))
                .style(Ui.TextStyle.MUTED).maxLines(2)));
        return s;
    }

    // ---- saves

    private Ui.Element<?>[] saves(PanelContext ctx) {
        Lang lang = plugin.lang();
        Player viewer = ctx.player();
        ServerActions actions = plugin.serverActions();
        Ui.Box now = card(Ui.col().gap(3)).child(group(ctx, "server.saves.now-title"))
                .child(Ui.text(ctx.text("server.saves.now-text")).style(Ui.TextStyle.MUTED).maxLines(2));
        if (!plugin.hideDenied() || may(viewer, ServerAction.SAVE_ALL))
            now.child(Ui.button("save-all").label(lang.ref("server.saves.save")).primary().disabled(!may(viewer, ServerAction.SAVE_ALL)).tooltip("/save-all")
                    .onClick(a -> answer(a, actions.save(a.player()))));
        Ui.Box worlds = card(Ui.col().gap(2).grow(2)).child(group(ctx, "server.saves.auto-title"));
        for (World w : Bukkit.getWorlds()) {
            boolean auto = w.isAutoSave();
            ServerAction next = auto ? ServerAction.AUTOSAVE_OFF : ServerAction.AUTOSAVE_ON;
            Ui.Toggle t = Look.asSwitch(Ui.toggle("auto-" + id(w.getName()), w.getName()).value(auto)).disabled(!may(viewer, next)).tooltip(auto ? "/save-off" : "/save-on")
                    .onChange((a, value) -> {
                        World world = Bukkit.getWorld(w.getName());
                        return world == null ? Result.error(lang.plain(a.player(), "menu.no-world", "world", w.getName())) : answer(a, actions.autosave(a.player(), world, value));
                    });
            worlds.child(t);
            if (auto && may(viewer, ServerAction.AUTOSAVE_OFF))
                worlds.child(Ui.button("pause-" + id(w.getName())).label(ctx.text("server.saves.pause", "world", w.getName())).onClick(a ->
                        confirmed(a, actions.pausePreview(a.player(), w), (pl, ok) -> actions.pause(pl, w, ok))));
        }
        worlds.child(Look.small(Ui.text(ctx.text("server.saves.auto-note")).style(Ui.TextStyle.MUTED).maxLines(2)));
        if (Look.on()) return new Ui.Element<?>[]{Ui.row().gap(8).children(now.grow(1), worlds)};
        return new Ui.Element<?>[]{now, worlds};
    }

    // ---- datapacks

    private Ui.Element<?>[] datapacks(PanelContext ctx, ControlState.View v) {
        Lang lang = plugin.lang();
        ServerActions actions = plugin.serverActions();
        Datapacks packs = actions.packs();
        List<Datapacks.Pack> all = packs.list();
        String q = v.serverSearch.toLowerCase(Locale.ROOT);
        List<Datapacks.Pack> shown = new ArrayList<>();
        for (Datapacks.Pack p : all) if (q.isEmpty() || p.id().toLowerCase(Locale.ROOT).contains(q) || p.title().toLowerCase(Locale.ROOT).contains(q)) shown.add(p);
        long enabled = all.stream().filter(Datapacks.Pack::enabled).count();
        Ui.Box list = Ui.col().id("pack-list").gap(2).scrollY(Look.on() ? LIST_PX + 30 : 300);
        if (all.isEmpty()) {
            list.child(Ui.text(ctx.text("server.datapacks.no-list")).style(Ui.TextStyle.MUTED).maxLines(2));
            list.child(Ui.button("pack-list-copy").label(lang.ref("player.copy")).onClick(a -> {
                plugin.core().admin().actions().copyAsCommand(a.player(), Vystorm.vystorm_core.actions.ActionPreview.builder("datapack.list").command("/datapack list").build());
                return Result.ok(lang.plain(a.player(), "footer.copied"));
            }));
        } else if (shown.isEmpty()) list.child(Ui.text(ctx.text("home.none")).style(Ui.TextStyle.MUTED));
        int i = 0;
        for (Datapacks.Pack p : shown) {
            if (i++ >= MAX_ROWS) break;
            String under = ctx.text(p.enabled() ? "server.datapacks.enabled" : "server.datapacks.disabled") + (p.locked() ? "  |  " + ctx.text("server.datapacks.required-tag") : "")
                    + (p.title().equals(p.id()) ? "" : "  |  " + p.title());
            ActionPreview preview = actions.datapackPreview(ctx.player(), p, !p.enabled());
            Ui.Button b;
            String rowId = "pack-" + id(p.id());
            if (rowId.length() > 60) rowId = "pack-" + Integer.toHexString(p.id().hashCode());
            if (packs.canToggle()) {
                b = Ui.button(rowId).label(lang.ref(p.enabled() ? "server.datapacks.disable" : "server.datapacks.enable")).tooltip(preview.command())
                        .disabled(p.enabled() && p.locked()).onClick(a -> confirmed(a, actions.datapackPreview(a.player(), p, !p.enabled()),
                                (pl, ok) -> actions.datapack(pl, p.id(), !p.enabled(), ok)));
                if (p.enabled()) Look.danger(b);
            } else {
                b = Ui.button(rowId).label(lang.ref("player.copy")).tooltip(preview.command()).onClick(a -> {
                    plugin.core().admin().actions().copyAsCommand(a.player(), actions.datapackPreview(a.player(), p, !p.enabled()));
                    return Result.ok(lang.plain(a.player(), "footer.copied"));
                });
            }
            list.child(Look.on() ? packRow(p.id(), under, b) : row(p.id(), under, b));
        }
        more(ctx, list, shown.size());
        String note = packs.canToggle() ? "server.datapacks.note-paper" : all.isEmpty() ? "server.datapacks.note-none" : "server.datapacks.note-spigot";
        return new Ui.Element<?>[]{card(Ui.col().gap(2)).child(group(ctx, "server.datapacks.title", "enabled", enabled, "count", all.size())).child(list)
                .child(Look.small(Ui.text(ctx.text(note)).style(Ui.TextStyle.MUTED).maxLines(2)))};
    }

    /** A datapack in one line on the screen layout: name, its state small beside it, the button. */
    private Ui.Box packRow(String name, String state, Ui.Element<?> button) {
        Ui.Box r = Look.listRow(Ui.row().gap(6), false);
        r.child(Ui.text(name).nowrap().grow(2)).child(Look.small(Ui.text(state).style(Ui.TextStyle.MUTED).nowrap()).grow(3)).child(button);
        return r;
    }

    // ---- tick

    private Ui.Element<?>[] tick(PanelContext ctx, ControlState.View v) {
        Lang lang = plugin.lang();
        Player viewer = ctx.player();
        ServerActions actions = plugin.serverActions();
        ServerTickManager tm = ServerActions.ticks();
        if (tm == null) return new Ui.Element<?>[]{Ui.text(ctx.text("server.tick.missing")).style(Ui.TextStyle.MUTED)};
        double[] tps = plugin.core().compat().platform().getTPS();
        Ui.Kv kv = Look.valuesRight(Ui.kv()).row(lang.ref("server.tick.rate"), ServerActions.rate(tm.getTickRate()) + " / s")
                .row(lang.ref("server.tick.state"), ctx.text(tm.isSprinting() ? "server.tick.sprinting" : tm.isStepping() ? "server.tick.stepping"
                        : tm.isFrozen() ? "server.tick.frozen" : "server.tick.normal"))
                .row(lang.ref("server.info.tps"), tps(tps));
        Ui.Box state = card(Ui.col().gap(3)).child(group(ctx, "server.tick.title")).child(kv);
        boolean frozen = tm.isFrozen();
        Ui.Grid g = Ui.grid(3).gap(4);
        g.child(Ui.button("tick-freeze").label(lang.ref(frozen ? "server.tick.unfreeze" : "server.tick.freeze")).tooltip(frozen ? "/tick unfreeze" : "/tick freeze")
                .onClick(a -> answer(a, actions.freeze(a.player(), !frozen))));
        g.child(formButton(v, "tick-step", lang.ref("server.tick.step"), !frozen, x -> x.tickSteps = Math.clamp(x.tickSteps, 1, ServerActions.MAX_STEPS)));
        g.child(formButton(v, "tick-rate", lang.ref("server.tick.set-rate"), false, x -> x.tickRate = Math.clamp(Math.round(tm.getTickRate() * 2) / 2.0, ServerActions.MIN_RATE, ServerActions.MAX_RATE)));
        Ui.Button sprint = formButton(v, "tick-sprint", lang.ref("server.tick.sprint"), tm.isSprinting(), x -> x.sprintTicks = Math.clamp(x.sprintTicks, 1, ServerActions.MAX_SPRINT));
        if (!"tick-sprint".equals(v.serverForm)) Look.danger(sprint);
        g.child(sprint);
        if (tm.isSprinting()) g.child(Ui.button("tick-sprint-stop").label(lang.ref("server.tick.sprint-stop")).tooltip("/tick sprint stop")
                .onClick(a -> answer(a, actions.sprint(a.player(), 0, false))));
        if (tm.isStepping()) g.child(Ui.button("tick-step-stop").label(lang.ref("server.tick.step-stop")).tooltip("/tick step stop")
                .onClick(a -> answer(a, actions.step(a.player(), 0))));
        state.child(g).child(Look.small(Ui.text(ctx.text("server.tick.note")).style(Ui.TextStyle.MUTED).maxLines(3)));
        List<Ui.Element<?>> out = new ArrayList<>(List.of(state));
        ActionPreview preview = actions.formPreview(viewer, v);
        if (preview != null && v.serverForm != null && v.serverForm.startsWith("tick-")) {
            Ui.Element<?> field = switch (v.serverForm) {
                case "tick-step" -> Ui.number("tick-steps", lang.ref("server.tick.ticks")).range(1, ServerActions.MAX_STEPS, 1).value(v.tickSteps)
                        .onChange((x, value) -> { plugin.state().of(x.player().getUniqueId()).tickSteps = (int) Math.round(value); x.refresh(); return Result.ok(); });
                case "tick-rate" -> Ui.number("tick-rate-value", lang.ref("server.tick.per-second")).range(ServerActions.MIN_RATE, ServerActions.MAX_RATE, 0.5).decimals(1).value(v.tickRate)
                        .onChange((x, value) -> { plugin.state().of(x.player().getUniqueId()).tickRate = value; x.refresh(); return Result.ok(); });
                default -> Ui.number("sprint-ticks", lang.ref("server.tick.ticks")).range(1, ServerActions.MAX_SPRINT, 1).value(v.sprintTicks)
                        .onChange((x, value) -> { plugin.state().of(x.player().getUniqueId()).sprintTicks = (int) Math.round(value); x.refresh(); return Result.ok(); });
            };
            out.add(formCard(ctx, ctx.text("server.tick.form." + v.serverForm), "tick-sprint".equals(v.serverForm), preview, field));
        }
        return out.toArray(Ui.Element[]::new);
    }

    static String tps(double[] tps) {
        if (tps == null || tps.length == 0) return "-";
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < Math.min(3, tps.length); i++) parts.add(String.format(Locale.ROOT, "%.1f", Math.min(tps[i], 20.0 * 100)));
        return String.join(" / ", parts);
    }

    /** A tile that opens (or closes) its form on this page. */
    private Ui.Button formButton(ControlState.View v, String form, Object label, boolean off, java.util.function.Consumer<ControlState.View> init) {
        Ui.Button b = Ui.button(form).label(label).disabled(off);
        if (form.equals(v.serverForm)) Look.chosen(b);
        return b.onClick(x -> {
            ControlState.View view = plugin.state().of(x.player().getUniqueId());
            view.serverForm(form, null);
            if (form.equals(view.serverForm)) init.accept(view);
            view.notice = null;
            x.refresh();
            return Result.ok();
        });
    }

    // ---- forceload

    World forceWorld(Player p, ControlState.View v) {
        World w = v.forceWorld == null ? null : Bukkit.getWorld(v.forceWorld);
        if (w == null) w = p.getWorld();
        v.forceWorld = w.getName();
        return w;
    }

    private Ui.Element<?>[] forceload(PanelContext ctx, ControlState.View v) {
        Lang lang = plugin.lang();
        Player viewer = ctx.player();
        ServerActions actions = plugin.serverActions();
        World w = forceWorld(viewer, v);
        Ui.Select worlds = Ui.select("fl-world", Look.on() ? "" : lang.ref("menu.world"));
        for (World each : Bukkit.getWorlds()) worlds.option(each.getName(), each.getName());
        if (Look.on()) Look.chips(worlds); else if (Bukkit.getWorlds().size() <= 6) worlds.segmented(); else worlds.searchable();
        worlds.value(w.getName()).onChange((a, value) -> {
            if (Bukkit.getWorld(value) == null) return Result.error(lang.plain(a.player(), "menu.no-world", "world", value));
            v.forceWorld = value;
            v.forcePage = 0;
            a.refresh();
            return Result.ok();
        });
        List<int[]> chunks = ServerActions.forced(w);
        boolean here = w.equals(viewer.getWorld());
        int cx = viewer.getLocation().getBlockX() >> 4, cz = viewer.getLocation().getBlockZ() >> 4;
        Ui.Box act = card(Ui.col().gap(3)).child(group(ctx, "server.forceload.title", "world", w.getName()));
        if (Look.on()) act.child(Ui.row().gap(6).children(Ui.text(ctx.text("menu.world")).style(Ui.TextStyle.MUTED).nowrap().width(40), worlds.grow(3)));
        else act.child(worlds);
        boolean mineForced = here && w.isChunkForceLoaded(cx, cz);
        Ui.Button addHere = Ui.button("fl-here").label(mineForced ? ctx.text("server.forceload.already", "x", cx, "z", cz)
                : here ? ctx.text("server.forceload.add-here", "x", cx, "z", cz) : ctx.text("server.forceload.add-here-other"));
        if (here && !mineForced) addHere.primary();
        act.child(addHere.disabled(!here || mineForced).tooltip(here ? actions.forceAddPreview(viewer, w, cx, cz, true).command() : ctx.text("spawn.other-world"))
                .onClick(a -> {
                    World world = Bukkit.getWorld(w.getName());
                    if (world == null || !world.equals(a.player().getWorld())) return Result.error(lang.plain(a.player(), "spawn.other-world"));
                    return answer(a, actions.forceAdd(a.player(), world, a.player().getLocation().getBlockX() >> 4, a.player().getLocation().getBlockZ() >> 4, true));
                }));
        if (plugin.core().gui().pickers().available())
            act.child(Ui.button("fl-area").label(lang.ref("server.forceload.add-area")).onClick(a -> pickArea(a, w)));
        Ui.Button clear = Look.danger(Ui.button("fl-clear").label(lang.ref("server.forceload.clear"))).disabled(chunks.isEmpty())
                .onClick(a -> {
                    World world = Bukkit.getWorld(w.getName());
                    return world == null ? Result.error("?") : confirmed(a, actions.forceClearPreview(a.player(), world), (pl, ok) -> actions.forceClear(pl, world, ok));
                });
        act.child(clear).child(Look.small(Ui.text(ctx.text("server.forceload.note", "max", ServerActions.MAX_FORCELOAD_AREA)).style(Ui.TextStyle.MUTED).maxLines(3)));

        Ui.Box list = Ui.col().id("fl-list").gap(2).scrollY(Look.on() ? LIST_PX : 300);
        var visible = v.chunkPage(chunks, MAX_ROWS);
        list.child(Ui.input("fl-filter", lang.ref("chunk-filter")).value(v.forceFilter).search((a, value) -> {
            v.forceFilter = value == null ? "" : value.trim(); v.forcePage = 0; a.refresh(); return Result.ok();
        }));
        list.child(Ui.row().children(Ui.button("fl-prev").label(lang.ref("chest.previous")).disabled(v.forcePage == 0)
                        .onClick(a -> { v.forcePage--; a.refresh(); return Result.ok(); }),
                Ui.text((v.forcePage + 1) + " / " + v.forcePages),
                Ui.button("fl-next").label(lang.ref("chest.next")).disabled(v.forcePage + 1 >= v.forcePages)
                        .onClick(a -> { v.forcePage++; a.refresh(); return Result.ok(); })));
        if (visible.isEmpty()) list.child(Ui.text(ctx.text(chunks.isEmpty() ? "server.forceload.none" : "chunk-no-match", "world", w.getName())).style(Ui.TextStyle.MUTED));
        for (int[] c : visible) {
            int x = c[0], z = c[1];
            String key = (x < 0 ? "m" + -x : Integer.toString(x)) + "_" + (z < 0 ? "m" + -z : Integer.toString(z));
            list.child(row(ctx.text("server.forceload.chunk", "x", x, "z", z), ctx.text("server.forceload.blocks", "x1", x * 16, "x2", x * 16 + 15, "z1", z * 16, "z2", z * 16 + 15),
                    Ui.button("fl-rm-" + key).label(lang.ref("server.whitelist.remove")).tooltip(actions.forceAddPreview(viewer, w, x, z, false).command())
                            .onClick(a -> {
                                World world = Bukkit.getWorld(w.getName());
                                return world == null ? Result.error("?") : answer(a, actions.forceAdd(a.player(), world, x, z, false));
                            })));
        }
        Ui.Box listed = card(Ui.col().gap(2).grow(2)).child(group(ctx, "server.forceload.list", "count", chunks.size())).child(list);
        if (Look.on()) return new Ui.Element<?>[]{Ui.row().gap(8).children(act.grow(1), listed)};
        return new Ui.Element<?>[]{act, listed};
    }

    /** Core's area pick (two corners, full height); the box's chunks are forced after a confirm. */
    private Result pickArea(PanelAction a, World w) { return plugin.core().gui().pickers().world(a, areaPick(w, this::open)); }

    /**
     * The forceload area pick (screen and chest): at most 241 x 241 blocks, so the box touches at most 16 x 16 = 256
     * chunks (vanilla's limit); {@code reopen} runs after the confirm dialog of the box.
     */
    WorldPick areaPick(World w, java.util.function.Consumer<Player> reopen) {
        AreaRules rules = AreaRules.builder().height(AreaHeight.FULL).maxSize(241, 4064, 241).build();
        return WorldPick.builder(plugin.lang().ref("server.forceload.pick-title")).target(PickKind.AREA).area(rules).reach(64)
                .worlds(x -> x.equals(w))
                .onPick((viewer, c) -> {
                    if (!(c.target() instanceof Picked.Area box)) return Result.error(plugin.lang().plain(viewer, "pick.wrong"));
                    int x1 = box.min().x(), z1 = box.min().z(), x2 = box.max().x(), z2 = box.max().z();
                    ActionResult r = plugin.serverActions().forceArea(viewer, w, x1, z1, x2, z2, false);
                    if (r.code().equals(ActionResult.NEEDS_CONFIRM)) {
                        String text = plugin.serverActions().forceAreaPreview(viewer, w, x1, z1, x2, z2).text();
                        Bukkit.getScheduler().runTaskLater(plugin.owner(), () -> {
                            if (viewer.isOnline()) askConfirm(viewer, text, (pl, ok) -> plugin.serverActions().forceArea(pl, w, x1, z1, x2, z2, ok), reopen);
                        }, 2L);
                        return Result.ok();
                    }
                    plugin.state().of(viewer.getUniqueId()).notice = r.isOk() ? r.message() : r.message().isEmpty() ? plugin.lang().plain(viewer, "result." + r.code()) : r.message();
                    return r.isOk() ? Result.ok(r.message()) : Result.error(r.message());
                }).build();
    }

    // ---- info and idle timeout

    private Ui.Element<?>[] info(PanelContext ctx, ControlState.View v) {
        Lang lang = plugin.lang();
        Player viewer = ctx.player();
        ServerActions actions = plugin.serverActions();
        List<Ui.Element<?>> out = new ArrayList<>();
        if (may(viewer, ServerAction.INFO)) {
            Ui.Kv kv = Look.valuesRight(Ui.kv()).row(lang.ref("server.info.server"), Bukkit.getName() + " " + Bukkit.getBukkitVersion().split("-")[0])
                    .row(lang.ref("server.info.version"), shortVersion(Bukkit.getVersion()))
                    .row(lang.ref("server.info.players"), Bukkit.getOnlinePlayers().size() + " / " + Bukkit.getMaxPlayers())
                    .row(lang.ref("server.info.worlds"), worldNames())
                    .row(lang.ref("server.info.tps"), tps(plugin.core().compat().platform().getTPS()));
            ServerTickManager tm = ServerActions.ticks();
            if (tm != null) kv.row(lang.ref("server.tick.rate"), ServerActions.rate(tm.getTickRate()) + " / s");
            kv.row(lang.ref("server.info.whitelist"), ctx.text(Bukkit.hasWhitelist() ? "value.is-on" : "value.is-off"))
                    .row(lang.ref("server.info.idle"), actions.idleText(viewer, Bukkit.getIdleTimeout()));
            if (may(viewer, ServerAction.SEED)) kv.row(lang.ref("server.info.seed"), Long.toString(Bukkit.getWorlds().getFirst().getSeed()));
            Ui.Box card = card(Ui.col().gap(3)).child(group(ctx, "server.info.title")).child(kv);
            if (!may(viewer, ServerAction.SEED)) card.child(Look.small(Ui.text(ctx.text("server.info.seed-hidden")).style(Ui.TextStyle.MUTED).maxLines(2)));
            out.add(card);
        }
        if (may(viewer, ServerAction.IDLE)) {
            Ui.Box idle = card(Ui.col().gap(3)).child(group(ctx, "server.info.idle-title"))
                    .child(Ui.text(ctx.text("server.info.idle-now", "value", actions.idleText(viewer, Bukkit.getIdleTimeout()))).maxLines(2))
                    .child(formButton(v, "idle", lang.ref("server.info.idle-change"), false, x -> x.idleMinutes = Math.clamp(Bukkit.getIdleTimeout(), 0, ServerActions.MAX_IDLE)))
                    .child(Look.small(Ui.text(ctx.text("server.info.idle-note")).style(Ui.TextStyle.MUTED).maxLines(3)));
            out.add(idle);
            if ("idle".equals(v.serverForm)) {
                ActionPreview preview = actions.formPreview(viewer, v);
                if (preview != null) out.add(formCard(ctx, ctx.text("server.info.form-idle"), false, preview,
                        Ui.number("idle-minutes", lang.ref("server.info.minutes")).range(0, ServerActions.MAX_IDLE, 1).value(Math.clamp(v.idleMinutes < 0 ? Bukkit.getIdleTimeout() : v.idleMinutes, 0, ServerActions.MAX_IDLE))
                                .onChange((x, value) -> { plugin.state().of(x.player().getUniqueId()).idleMinutes = (int) Math.round(value); x.refresh(); return Result.ok(); })));
            }
        }
        out.add(Look.small(Ui.text(ctx.text("server.info.never")).style(Ui.TextStyle.MUTED).maxLines(2)));
        if (Look.on() && out.size() >= 3) return new Ui.Element<?>[]{Ui.row().gap(8).children(Ui.col().gap(4).grow(1).child(out.get(0)),
                Ui.col().gap(4).grow(1).children(out.subList(1, out.size()).toArray(Ui.Element[]::new)))};
        return out.toArray(Ui.Element[]::new);
    }

    static String shortVersion(String v) {
        if (v == null) return "-";
        v = v.trim();
        return v.length() > 48 ? v.substring(0, 48) + "..." : v;
    }

    private static String worldNames() {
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
