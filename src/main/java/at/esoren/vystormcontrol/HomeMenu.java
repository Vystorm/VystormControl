package at.esoren.vystormcontrol;

import Vystorm.vystorm_core._uiMethods.menu.MenuCategory;
import Vystorm.vystorm_core.actions.ActionLogEntry;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.PanelAction;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.PanelOpenResult;
import Vystorm.vystorm_core.panel.PanelSpec;
import Vystorm.vystorm_core.panel.Panels;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/**
 * The home page ({@code /vcontrol}, Core panel {@code home}): the entries World, Players and Server (each greyed out
 * without a usable page), a search over every action by its name (viewer's language and English)
 * and by the vanilla command word, and the admin's Favourites and Recent (the last 10 actions with their target,
 * kept in Core's player data). A recent entry opens its page with the same target. Chest: {@link PlayerChest#home}.
 */
final class HomeMenu {
    static final String PANEL = "home";
    static final int LIST_PX = 120;
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT).withZone(ZoneId.systemDefault());

    private final FullMode plugin;
    private final Panels panels;

    HomeMenu(FullMode plugin) {
        this.plugin = plugin;
        this.panels = plugin.core().gui().panels().of(plugin.owner());
    }

    void register() {
        Lang lang = plugin.lang();
        panels.register(PANEL, PanelSpec.builder(lang.ref("admin.title"))
                .access(plugin::mayOpen)
                .menu(MenuCategory.ADMIN, Material.COMMAND_BLOCK, lang.ref("home.entry"))
                .fallback(p -> PlayerChest.home(plugin, p))
                .render(this::render).build());
    }

    void open(Player p) {
        PanelOpenResult r;
        try { r = panels.open(p, PANEL); } catch (RuntimeException failure) { r = PanelOpenResult.NONE; }
        if (r == null || r == PanelOpenResult.NONE) PlayerChest.home(plugin, p);
    }

    /** Whether the viewer may use this entry (its page's nodes, or the action's; Mute: Vystorm Chat and its node). */
    boolean allowed(Player p, Catalog.Entry e) {
        if (e.area() == Catalog.Area.WORLD) {
            if (e.id().equals("world-daylength")) return plugin.core().admin().actions().missing(p, DurationActions.DAY_LENGTH_NODES) == null;
            Section s = Section.valueOf(e.page().toUpperCase(Locale.ROOT));
            if (e.id().equals("world-place") && plugin.core().admin().actions().missing(p, WorldTools.PLACE_NODES) != null) return false;
            if (e.id().equals("world-lightning") && plugin.core().admin().actions().missing(p, SkyActions.LIGHTNING_NODES) != null) return false;
            return plugin.core().admin().actions().missing(p, s.nodes()) == null;
        }
        if (e.area() == Catalog.Area.SERVER) {
            ServerPage page = ServerPage.of(e.page());
            return page != null && plugin.serverMenu().may(p, page) && (!e.id().equals("server-idle") || plugin.serverActions().may(p, ServerAction.IDLE));
        }
        if (e.action() == null) return plugin.chatMute(p);
        if (e.action() == PlayerAction.TRANSFER && !plugin.moveForms().transferAvailable()) return false;
        return plugin.core().admin().actions().missing(p, e.action().nodes) == null;
    }

    String label(Player p, Catalog.Entry e) { return plugin.lang().plain(p, "act." + e.id()); }

    String english(Catalog.Entry e) {
        String s = plugin.lang().plain("en", "act." + e.id());
        return s == null ? e.id() : s;
    }

    /** The entries the viewer may use that match the search. */
    List<Catalog.Entry> results(Player p, String query) {
        List<Catalog.Entry> mine = new ArrayList<>();
        for (Catalog.Entry e : Catalog.ALL) if (allowed(p, e)) mine.add(e);
        return Catalog.search(query, mine, e -> label(p, e), this::english);
    }

    /**
     * Goes to an action: a World page (with the recent world), a player tile (with the recent player, else through the
     * player picker; its form opens there), or Vystorm Chat's mute page.
     */
    void go(Player p, Catalog.Entry e, Catalog.Used used, PanelAction from) {
        ControlState.View v = plugin.state().of(p.getUniqueId());
        v.notice = null;
        java.util.function.Consumer<Player> next;
        if (e.area() == Catalog.Area.WORLD) {
            v.page = e.page();
            if (used != null && !used.target().isEmpty() && Bukkit.getWorld(used.target()) != null) v.world = used.target();
            next = q -> plugin.menu().open(q);
        } else if (e.area() == Catalog.Area.SERVER) {
            ServerMenu.applyArg(v, e.page());
            if (used != null && !used.target().isEmpty() && Bukkit.getWorld(used.target()) != null) v.forceWorld = used.target();
            next = q -> plugin.serverMenu().open(q);
        } else if (e.action() == null) {
            next = q -> q.performCommand("mute");
        } else {
            v.nextForm = e.action().form;
            UUID target = null;
            try { target = used == null || used.target().isEmpty() ? null : UUID.fromString(used.target()); } catch (IllegalArgumentException bad) { target = null; }
            if (target == null) {
                plugin.playerMenu().pick(p, from, false);
                return;
            }
            UUID id = target;
            next = q -> plugin.playerMenu().open(q, id, used.name());
        }
        if (from != null) from.closeAndThen(next); else next.accept(p);
    }

    // ---- page

    Panel render(PanelContext ctx) {
        Lang lang = plugin.lang();
        Player p = ctx.player();
        ControlState.View v = plugin.state().of(p.getUniqueId());
        boolean look = Look.on();
        List<Ui.Element<?>> out = new ArrayList<>();

        Ui.Input search = Ui.input("home-search", look ? "" : lang.ref("home.search")).value(v.homeSearch).maxLength(32).placeholder(lang.ref("home.search-hint"))
                .search((a, value) -> { plugin.state().of(a.player().getUniqueId()).homeSearch = value == null ? "" : value.trim(); a.refresh(); return Result.ok(); });
        List<Catalog.Entry> results = results(p, v.homeSearch);
        if (look) {
            Ui.Box bar = Look.bar(Ui.row().gap(6)).child(Ui.text(ctx.text("home.search")).style(Ui.TextStyle.MUTED).nowrap().width(48)).child(search.grow(3));
            if (!v.homeSearch.isBlank()) bar.child(Ui.text(ctx.text("home.found", "count", results.size())).style(Ui.TextStyle.MUTED).nowrap().width(70));
            out.add(bar);
        } else out.add(search);
        if (v.notice != null) out.add(Ui.text(v.notice).style(Ui.TextStyle.WARN).id("notice"));

        Ui.Grid entries = Ui.grid(3).gap(6);
        entries.child(entry("open-world", Material.GRASS_BLOCK, ctx.text("home.world"), ctx.text("home.world-desc"), !plugin.mayWorld(p),
                a -> { a.closeAndThen(q -> { plugin.state().of(q.getUniqueId()).notice = null; plugin.menu().open(q); }); return Result.ok(); }));
        entries.child(entry("open-players", Material.PLAYER_HEAD, ctx.text("home.players"), ctx.text("home.players-desc", "online", Bukkit.getOnlinePlayers().size()), !plugin.mayPlayers(p),
                a -> { plugin.state().of(a.player().getUniqueId()).nextForm = null; plugin.playerMenu().pick(a.player(), a, false); return Result.ok(); }));
        entries.child(entry("open-server", Material.COMPARATOR, ctx.text("home.server"), ctx.text("home.server-desc"), !plugin.mayServer(p),
                a -> { a.closeAndThen(q -> { plugin.state().of(q.getUniqueId()).notice = null; plugin.serverMenu().open(q); }); return Result.ok(); }));
        out.add(entries);

        if (!v.homeSearch.isBlank()) {
            Ui.Box list = Ui.col().id("results").gap(2).scrollY(look ? LIST_PX : 300);
            if (results.isEmpty()) list.child(Ui.text(ctx.text("home.none")).style(Ui.TextStyle.MUTED));
            List<Catalog.Used> favs = plugin.favouriteActions(p);
            for (Catalog.Entry e : results) list.child(actionRow(ctx, "r-", e, null, Catalog.has(favs, e.id())));
            out.add(card(Ui.col().gap(2).child(Look.group(lang.ref("home.results"), ctx.text("home.results"))).child(list)));
        } else {
            Ui.Box favList = Ui.col().id("favourites").gap(2).scrollY(look ? LIST_PX : 300);
            List<Catalog.Used> favs = new ArrayList<>();
            for (Catalog.Used u : plugin.favouriteActions(p)) { Catalog.Entry e = Catalog.byId(u.id()); if (e != null && allowed(p, e)) favs.add(u); }
            if (favs.isEmpty()) favList.child(Look.small(Ui.text(ctx.text("home.no-favourites")).style(Ui.TextStyle.MUTED).maxLines(2)));
            for (Catalog.Used u : favs) favList.child(actionRow(ctx, "f-", Catalog.byId(u.id()), null, true));
            Ui.Box recentList = Ui.col().id("recent").gap(2).scrollY(look ? LIST_PX : 300);
            List<Catalog.Used> recent = new ArrayList<>();
            for (Catalog.Used u : plugin.recent(p)) { Catalog.Entry e = Catalog.byId(u.id()); if (e != null && allowed(p, e)) recent.add(u); }
            if (recent.isEmpty()) recentList.child(Look.small(Ui.text(ctx.text("home.no-recent")).style(Ui.TextStyle.MUTED).maxLines(2)));
            int i = 0;
            for (Catalog.Used u : recent) recentList.child(actionRow(ctx, "u" + i++ + "-", Catalog.byId(u.id()), u, false));
            out.add(Ui.row().gap(8).children(
                    card(Ui.col().gap(2).grow(1).child(Look.group(lang.ref("home.favourites"), ctx.text("home.favourites"))).child(favList)),
                    card(Ui.col().gap(2).grow(1).child(Look.group(lang.ref("home.recent"), ctx.text("home.recent"))).child(recentList))));
        }
        out.add(Look.small(Ui.text(ctx.text("home.note")).style(Ui.TextStyle.MUTED).maxLines(2)));

        Panel panel = Panel.page(look ? ctx.text("home.title") : lang.ref("admin.title"))
                .subtitle(ctx.text("home.subtitle", "worlds", Bukkit.getWorlds().size(), "online", Bukkit.getOnlinePlayers().size(),
                        "server", Bukkit.getName() + " " + Bukkit.getBukkitVersion().split("-")[0]))
                .icon(Ui.item(Material.COMMAND_BLOCK)).size(Panel.Size.LARGE).children(out.toArray(Ui.Element[]::new));
        String[] last = lastText(ctx);
        Look.footer(panel, last[0], last[1], last[2]);
        return panel;
    }

    private static Ui.Box card(Ui.Box box) { return Look.on() ? Look.card(box) : box; }

    /** One entry tile: icon, name and a line under it, the whole row clickable. */
    private Ui.Element<?> entry(String id, Material icon, String name, String desc, boolean off, Ui.Click click) {
        Ui.Box r = Look.listRow(Ui.row().gap(6), false);
        r.child(Look.rowTarget(Ui.button(id).label(name).ghost().disabled(off).onClick(click)));
        r.child(Ui.item(icon).size(24));
        r.child(Ui.col().gap(1).grow(1).children(Ui.text(name).nowrap(), Look.small(Ui.text(desc).style(Ui.TextStyle.MUTED).maxLines(2))));
        return r;
    }

    /** One action row: star, name with area and command words under it (or the recent target), the whole row opens it. */
    private Ui.Element<?> actionRow(PanelContext ctx, String prefix, Catalog.Entry e, Catalog.Used used, boolean fav) {
        Lang lang = plugin.lang();
        Player p = ctx.player();
        String key = prefix + e.id();
        Ui.Box r = Look.listRow(Ui.row().gap(6), false);
        r.child(Look.rowTarget(Ui.button("go-" + key).label(label(p, e)).ghost()
                .onClick(a -> { go(a.player(), e, used, a); return Result.ok(); })));
        if (used == null)
            r.child(Ui.button("star-" + key).label(Component.text(fav ? "★" : "☆").color(TextColor.fromHexString(fav ? WorldMenu.GOLD : "#6b7380"))).ghost().width(24)
                    .tooltip(lang.ref(fav ? "rules.unfavourite" : "rules.favourite"))
                    .onClick(a -> { plugin.toggleFavouriteAction(a.player(), e.id()); a.refresh(); return Result.ok(); }));
        String under = used != null && !used.name().isEmpty() ? ctx.text("home.target", "target", used.name())
                : ctx.text(e.area() == Catalog.Area.WORLD ? "home.area-world" : e.area() == Catalog.Area.SERVER ? "home.area-server" : "home.area-player") + "  /" + e.words().getFirst();
        r.child(Ui.col().gap(1).grow(5).children(Ui.text(label(p, e)).nowrap(), Look.small(Ui.text(under).style(Ui.TextStyle.MUTED).nowrap())));
        return r;
    }

    /** The newest line of the log as {note, status, colour} (or "nothing yet"). */
    private String[] lastText(PanelContext ctx) {
        try {
            List<ActionLogEntry> recent = plugin.core().admin().actions().log(plugin.owner()).recent(1);
            if (!recent.isEmpty()) return PlayerMenu.lastOf(ctx, recent.getFirst());
        } catch (RuntimeException none) { /* below */ }
        return new String[]{ctx.text("last.none"), "", "muted"};
    }
}
