package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.actions.ActionPreview;
import Vystorm.vystorm_core.actions.ActionResult;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.panel.PanelAction;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import Vystorm.vystorm_core.picker.PickKind;
import Vystorm.vystorm_core.picker.Picked;
import Vystorm.vystorm_core.picker.WorldPick;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiFunction;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * The World pages Locate (with Place) and Entities, 0.5.0, in the look of the other World pages: on the left a card with
 * the search and the scrolling list, on the right a card with the choice, the run buttons, the result, what runs and
 * the vanilla command. Everything runs through {@link WorldTools}; Place and the removal ask once more on the server.
 */
final class WorldToolsPage {
    static final int MAX_ROWS = 60, LIST_PX = 112;

    private final FullMode plugin;

    WorldToolsPage(FullMode plugin) { this.plugin = plugin; }

    private EntryState state(Player p) { return plugin.state().of(p.getUniqueId()).entries; }

    private static Ui.Box card(Ui.Box box) { return Look.on() ? Look.card(box) : box; }

    private Ui.Element<?> group(PanelContext ctx, String key, Object... args) { return Look.group(ctx.text(key, args), ctx.text(key, args)); }

    /** Element id from an id like minecraft:village_plains. */
    static String key(String prefix, String id) {
        String k = prefix + id.toLowerCase(Locale.ROOT).replace("minecraft:", "").replaceAll("[^a-z0-9_.-]", "_");
        return k.length() > 60 ? prefix + Integer.toHexString(id.hashCode()) : k;
    }

    private Result answer(PanelAction a, ActionResult r) {
        ControlState.View v = plugin.state().of(a.player().getUniqueId());
        v.notice = r.isOk() ? null : (r.message().isEmpty() ? plugin.lang().plain(a.player(), "result." + r.code()) : r.message());
        if (r.code().equals(ActionResult.NO_PERMISSION)) v.notice = plugin.lang().plain(a.player(), "result.no-permission-node", "node", r.message());
        a.refresh();
        return r.isOk() ? Result.ok(r.message()) : Result.error(v.notice == null ? r.code() : v.notice);
    }

    /** Runs; a danger action asks once more in Core's confirm dialog with its own line, then the World menu opens again. */
    private Result confirmed(PanelAction a, ActionPreview preview, BiFunction<Player, Boolean, ActionResult> action) {
        ActionResult first = action.apply(a.player(), false);
        if (!first.code().equals(ActionResult.NEEDS_CONFIRM)) return answer(a, first);
        String text = preview == null ? plugin.lang().plain(a.player(), "player.confirm-text") : preview.text();
        a.closeAndThen(p -> plugin.core().dialogs().confirm(plugin.owner(), p, plugin.lang().ref("player.confirm-title"), text, () -> {
            ActionResult r = action.apply(p, true);
            ControlState.View v = plugin.state().of(p.getUniqueId());
            if (!r.isOk()) v.notice = r.message().isEmpty() ? plugin.lang().plain(p, "result." + r.code()) : r.message();
            else if (!r.message().isEmpty() && v.notice == null) v.notice = r.message();
            plugin.menu().open(p);
        }, () -> plugin.menu().open(p), Player::isOnline));
        return Result.ok();
    }

    private Ui.Element<?> runsLine(PanelContext ctx, ActionPreview p) {
        String command = p.command() == null ? "-" : p.command();
        return Look.small(Ui.text(ctx.text("player.copy-line", "command", command, "note", p.commandNote().isEmpty() ? "" : "(" + p.commandNote() + ")"))
                .style(Ui.TextStyle.MUTED).maxLines(2));
    }

    // ---- Locate and Place

    Ui.Element<?>[] locate(PanelContext ctx, World w) {
        Lang lang = plugin.lang();
        Player viewer = ctx.player();
        EntryState e = state(viewer);
        WorldTools tools = plugin.worldTools();
        String kind = "biome".equals(e.locateKind) ? "biome" : "structure";

        Ui.Select kinds = Look.chips(Ui.select("loc-kind", Look.on() ? "" : lang.ref("entries.locate.kind")));
        kinds.option("structure", lang.ref("entries.locate.structures")).option("biome", lang.ref("entries.locate.biomes"));
        kinds.value(kind).onChange((a, value) -> {
            EntryState st = state(a.player());
            if (!value.equals(st.locateKind)) { st.locateKind = "biome".equals(value) ? "biome" : "structure"; st.locateChoice = null; st.locateSearch = ""; }
            a.refresh();
            return Result.ok();
        });
        Ui.Input search = Ui.input("loc-search", Look.on() ? "" : lang.ref("home.search")).value(e.locateSearch).maxLength(32).placeholder(lang.ref("entries.locate.search-hint"))
                .search((a, value) -> { state(a.player()).locateSearch = value == null ? "" : value.trim(); a.refresh(); return Result.ok(); });
        List<String> ids = tools.ids(kind, e.locateSearch);
        if (e.locateChoice != null && !tools.ids(kind, "").contains(e.locateChoice)) e.locateChoice = null;
        Ui.Box list = Ui.col().id("loc-list").gap(2).scrollY(Look.on() ? LIST_PX : 300);
        if (ids.isEmpty()) list.child(Ui.text(ctx.text(e.locateSearch.isBlank() ? "entries.locate.empty" : "home.none")).style(Ui.TextStyle.MUTED));
        for (String id : ids.subList(0, Math.min(MAX_ROWS, ids.size()))) {
            String[] n = tools.name(kind, id);
            Ui.Box r = Look.listRow(Ui.row().gap(6), id.equals(e.locateChoice));
            r.child(Look.rowTarget(Ui.button(key("loc-", id)).label(n[0]).ghost().onClick(a -> {
                EntryState st = state(a.player());
                st.locateChoice = id;
                st.locateResult = null;
                st.found = false;
                a.refresh();
                return Result.ok();
            })));
            r.child(Ui.col().gap(1).grow(5).children(Look.vanilla(n[0], n[1]), Look.small(Ui.text(id).style(Ui.TextStyle.MUTED).nowrap())));
            list.child(r);
        }
        if (ids.size() > MAX_ROWS) list.child(Look.small(Ui.text(ctx.text("server.more", "count", ids.size() - MAX_ROWS)).style(Ui.TextStyle.MUTED)));
        Ui.Box left = card(Ui.col().gap(3).grow(3)).child(group(ctx, "entries.locate.title", "world", w.getName())).child(kinds).child(search).child(list);

        Ui.Box right = card(Ui.col().gap(3).grow(2)).child(group(ctx, "entries.locate.chosen"));
        if (e.locateChoice == null) right.child(Ui.text(ctx.text("entries.locate.choose")).style(Ui.TextStyle.MUTED).maxLines(2));
        else {
            String[] n = tools.name(kind, e.locateChoice);
            right.child(Look.vanilla(n[0], n[1]));
            ActionPreview p = tools.locatePreview(viewer, w, kind, e.locateChoice);
            String chosen = e.locateChoice;
            right.child(Ui.button("loc-find").label(lang.ref("entries.locate.find")).primary().tooltip(p.command() == null ? "-" : p.command())
                    .onClick(a -> answer(a, tools.locate(a.player(), w, kind, chosen, state(a.player())))));
            if (e.locateResult != null) right.child(Ui.text(e.locateResult).style(e.found ? Ui.TextStyle.OK : Ui.TextStyle.WARN).maxLines(2).id("loc-result"));
            if (e.found && w.getName().equals(e.foundWorld) && tools.may(viewer, PlayerAction.GOTO.nodes))
                for (boolean surface : new boolean[]{false, true}) {
                    Location to = WorldTools.landing(w, e, surface);
                    String label = plugin.lang().plain(viewer, surface ? "entries.locate.surface" : "entries.locate.teleport");
                    right.child(Ui.button(surface ? "loc-surface" : "loc-tp").label(label + " " + PlayerActions.at(to)).disabled(to == null).onClick(a -> {
                        a.closeAndThen(pl -> {
                            ActionResult r = tools.teleport(pl, to);
                            if (!r.isOk()) { pl.sendMessage(LogLines.clean(r.message())); plugin.menu().open(pl); }
                        });
                        return Result.ok();
                    }));
                }
            right.child(runsLine(ctx, p));
            if (!w.equals(viewer.getWorld())) right.child(Look.small(Ui.text(ctx.text("entries.locate.from-spawn", "world", w.getName())).style(Ui.TextStyle.MUTED).maxLines(2)));
        }
        if ("structure".equals(kind) && tools.may(viewer, WorldTools.PLACE_NODES)) right.child(place(ctx, w, e));
        right.child(Look.small(Ui.text(ctx.text("entries.locate.note")).style(Ui.TextStyle.MUTED).maxLines(3)));
        if (Look.on()) return new Ui.Element<?>[]{Ui.row().gap(8).children(left, right)};
        return new Ui.Element<?>[]{left, right};
    }

    private Ui.Element<?> place(PanelContext ctx, World w, EntryState e) {
        Lang lang = plugin.lang();
        Player viewer = ctx.player();
        Ui.Box box = Ui.col().gap(2).id("place");
        box.child(group(ctx, "entries.place.title"));
        if (e.locateChoice == null) return box.child(Look.small(Ui.text(ctx.text("entries.place.choose")).style(Ui.TextStyle.MUTED).maxLines(2)));
        Location at = WorldTools.placeAt(viewer, e);
        box.child(Ui.text(ctx.text(e.placePicked ? "entries.place.at-picked" : "entries.place.at-me", "position", PlayerActions.at(at), "world", at.getWorld().getName())).maxLines(2));
        box.child(Ui.row().gap(4).children(
                Ui.button("place-me").label(lang.ref("entries.spot-me")).onClick(a -> { state(a.player()).placePicked = false; a.refresh(); return Result.ok(); }),
                Ui.button("place-pick").label(lang.ref("entries.spot-pick")).onClick(a -> pickPlace(a, w))));
        ActionPreview p = plugin.worldTools().placePreview(viewer, e.locateChoice, at);
        String id = e.locateChoice;
        box.child(Look.danger(Ui.button("place-run").label(lang.ref("entries.place.run"))).tooltip(p.command() == null ? "-" : p.command())
                .onClick(a -> {
                    Player pl = a.player();
                    Location where = WorldTools.placeAt(pl, state(pl));
                    return confirmed(a, plugin.worldTools().placePreview(pl, id, where), (x, ok) -> plugin.worldTools().place(x, id, where, ok));
                }));
        box.child(runsLine(ctx, p));
        return box;
    }

    private Result pickPlace(PanelAction from, World w) {
        WorldPick pick = WorldPick.builder(plugin.lang().ref("pick.title")).target(PickKind.POSITION).reach(64).worlds(x -> x.equals(w))
                .onPick((viewer, c) -> {
                    if (!(c.target() instanceof Picked.Position pos)) return Result.error(plugin.lang().plain(viewer, "pick.wrong"));
                    EntryState st = state(viewer);
                    st.placePicked = true;
                    st.placeWorld = w.getName();
                    st.placeX = (int) Math.floor(pos.at().x());
                    st.placeY = (int) Math.floor(pos.at().y());
                    st.placeZ = (int) Math.floor(pos.at().z());
                    return Result.ok();
                }).build();
        return plugin.core().gui().pickers().world(from, pick);
    }

    // ---- Entities

    Ui.Element<?>[] entities(PanelContext ctx, World w) {
        Lang lang = plugin.lang();
        Player viewer = ctx.player();
        EntryState e = state(viewer);
        boolean here = viewer.getWorld().equals(w);
        int radius = here ? e.entityRadius : 0;
        Location center = WorldTools.center(viewer, w, radius);
        List<org.bukkit.entity.Entity> scope = WorldTools.inScope(w, center, center == null ? 0 : radius);
        Map<String, int[]> counts = WorldTools.counts(scope);

        Ui.Select scopes = Look.chips(Ui.select("ent-scope", Look.on() ? "" : lang.ref("entries.entities.scope")));
        for (int r : WorldTools.RADII) scopes.option(Integer.toString(r), r == 0 ? lang.ref("entries.entities.whole") : ctx.text("entries.entities.blocks", "radius", r));
        scopes.value(Integer.toString(radius)).onChange((a, value) -> {
            int r;
            try { r = Integer.parseInt(value); } catch (NumberFormatException bad) { return Result.error("?"); }
            if (!WorldTools.RADII.contains(r)) return Result.error("?");
            if (r > 0 && !a.player().getWorld().equals(w)) return Result.error(lang.plain(a.player(), "spawn.other-world"));
            state(a.player()).entityRadius = r;
            a.refresh();
            return Result.ok();
        });
        Ui.Toggle guarded = Look.asSwitch(Ui.toggle("ent-guarded", lang.ref("entries.entities.guarded")).description(lang.ref("entries.entities.guarded-desc")).value(e.entityProtected))
                .onChange((a, value) -> { state(a.player()).entityProtected = value; a.refresh(); return Result.ok(); });

        e.entityTypes.retainAll(counts.keySet());
        Ui.Box list = Ui.col().id("ent-list").gap(2).scrollY(Look.on() ? LIST_PX : 300);
        if (counts.isEmpty()) list.child(Ui.text(ctx.text("entries.entities.none")).style(Ui.TextStyle.MUTED));
        int i = 0;
        for (Map.Entry<String, int[]> c : counts.entrySet()) {
            if (i++ >= MAX_ROWS) break;
            String type = c.getKey();
            String[] n = CorePicks.name(plugin, "ENTITY_TYPE", type);
            int free = c.getValue()[0], kept = c.getValue()[1];
            String under = ctx.text(kept > 0 ? "entries.entities.count-guarded" : "entries.entities.count", "count", free, "guarded", kept);
            Ui.Box r = Look.listRow(Ui.row().gap(6), e.entityTypes.contains(type));
            // as the game-rule rows: name, id and count on the left, the switch at the right edge (its label is one space)
            r.child(Ui.col().gap(1).grow(5).children(Look.vanilla(n[0], n[1]), Look.small(Ui.text(under).style(Ui.TextStyle.MUTED).nowrap())));
            r.child(Look.asSwitch(Ui.toggle(key("ent-t-", type), Look.on() ? " " : n[0]).value(e.entityTypes.contains(type))).onChange((a, value) -> {
                EntryState st = state(a.player());
                if (value) st.entityTypes.add(type); else st.entityTypes.remove(type);
                a.refresh();
                return Result.ok();
            }));
            list.child(r);
        }
        if (counts.size() > MAX_ROWS) list.child(Look.small(Ui.text(ctx.text("server.more", "count", counts.size() - MAX_ROWS)).style(Ui.TextStyle.MUTED)));
        Ui.Box left = card(Ui.col().gap(3).grow(3)).child(group(ctx, "entries.entities.title", "count", scope.size(), "world", w.getName())).child(scopes).child(list);
        if (!here) left.child(Look.small(Ui.text(ctx.text("entries.entities.other-world")).style(Ui.TextStyle.MUTED).maxLines(2)));

        int take = WorldTools.matching(scope, e.entityTypes, e.entityProtected).size();
        ActionPreview p = plugin.worldTools().removePreview(viewer, w, center, radius, e.entityTypes, e.entityProtected, take);
        Ui.Box right = card(Ui.col().gap(3).grow(2)).child(group(ctx, "entries.entities.remove-title")).child(guarded)
                .child(Ui.text(e.entityTypes.isEmpty() ? ctx.text("entries.entities.choose") : p.text()).maxLines(3).id("ent-summary"));
        right.child(Look.danger(Ui.button("ent-remove").label(ctx.text("entries.entities.remove", "count", take))).disabled(take == 0)
                .onClick(a -> {
                    Player pl = a.player();
                    EntryState st = state(pl);
                    int rad = pl.getWorld().equals(w) ? st.entityRadius : 0;
                    java.util.Set<String> types = java.util.Set.copyOf(st.entityTypes);
                    boolean all = st.entityProtected;
                    WorldTools tools = plugin.worldTools();
                    WorldTools.Removal plan = tools.snapshot(pl, w, rad, types, all);
                    return confirmed(a, tools.preview(pl, plan), (x, ok) -> tools.remove(x, plan, ok));
                }));
        right.child(runsLine(ctx, p));
        right.child(Look.small(Ui.text(ctx.text("entries.entities.note")).style(Ui.TextStyle.MUTED).maxLines(3)));
        if (Look.on()) return new Ui.Element<?>[]{Ui.row().gap(8).children(left, right)};
        return new Ui.Element<?>[]{left, right};
    }

    static Material icon(String kind) { return "biome".equals(kind) ? Material.GRASS_BLOCK : Material.COMPASS; }


}
