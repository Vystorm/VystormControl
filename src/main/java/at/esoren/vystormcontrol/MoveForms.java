package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.panel.PanelAction;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import Vystorm.vystorm_core.picker.PickKind;
import Vystorm.vystorm_core.picker.PickReturn;
import Vystorm.vystorm_core.picker.Picked;
import Vystorm.vystorm_core.picker.PickedPlayer;
import Vystorm.vystorm_core.picker.PlayerPick;
import Vystorm.vystorm_core.picker.PlayerSource;
import Vystorm.vystorm_core.picker.WorldPick;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * The small forms of the 0.5.0 tiles on the player page (teleport to a spot, spread players, transfer). Fields go into
 * the admin's {@link EntryState}; Run in the bottom bar runs the form through {@link MoveActions}. Picking a spot uses
 * Core's world pick, choosing more players for a spread Core's player picker with several choices.
 */
final class MoveForms {
    private final FullMode plugin;

    MoveForms(FullMode plugin) { this.plugin = plugin; }

    private EntryState state(Player p) { return plugin.state().of(p.getUniqueId()).entries; }

    void fill(PanelContext ctx, Ui.Section s, PlayerAction a, ControlState.View v, Player online, String name) {
        if (online == null) return;
        v.entries.target(online.getUniqueId());
        switch (a) {
            case TP_SPOT -> spot(ctx, s, v.entries);
            case SPREAD -> spread(ctx, s, v.entries, online);
            case TRANSFER -> transfer(ctx, s, v.entries);
            default -> { }
        }
    }

    /** World chips for a form (the admin's world first chosen). */
    static Ui.Select worlds(String id, Object label, String chosen) {
        Ui.Select sel = Look.inlineChips(Ui.select(id, label));
        for (World w : Bukkit.getWorlds()) sel.option(w.getName(), w.getName());
        return sel.value(chosen);
    }

    private void spot(PanelContext ctx, Ui.Section s, EntryState e) {
        Lang lang = plugin.lang();
        Player viewer = ctx.player();
        World w = e.spotWorld == null ? null : Bukkit.getWorld(e.spotWorld);
        if (w == null) w = viewer.getWorld();
        String world = w.getName();
        s.child(worlds("spot-world", lang.ref("menu.world"), world).onChange((x, value) -> {
            if (Bukkit.getWorld(value) == null) return Result.error(lang.plain(x.player(), "menu.no-world", "world", value));
            EntryState st = state(x.player());
            if (!value.equals(st.spotWorld)) st.spotText = "";
            st.spotWorld = value;
            x.refresh();
            return Result.ok();
        }));
        s.child(Look.inline(Ui.input("spot-xyz", lang.ref("entries.spot-xyz")).value(e.spotText).maxLength(40).placeholder(lang.ref("entries.spot-hint"))
                .onChange((x, typed) -> { state(x.player()).spotText = typed == null ? "" : LogLines.clean(typed).trim(); x.refresh(); return Result.ok(); })));
        s.child(Ui.row().gap(4).children(
                Ui.button("spot-me").label(lang.ref("entries.spot-me")).onClick(x -> {
                    Location me = x.player().getLocation();
                    EntryState st = state(x.player());
                    st.spotWorld = me.getWorld().getName();
                    st.spotText = me.getBlockX() + " " + me.getBlockY() + " " + me.getBlockZ();
                    x.refresh();
                    return Result.ok();
                }),
                Ui.button("spot-spawn").label(lang.ref("entries.spot-spawn")).onClick(x -> {
                    EntryState st = state(x.player());
                    World sw = st.spotWorld == null ? null : Bukkit.getWorld(st.spotWorld);
                    if (sw == null) sw = x.player().getWorld();
                    Location sp = sw.getSpawnLocation();
                    st.spotWorld = sw.getName();
                    st.spotText = sp.getBlockX() + " " + sp.getBlockY() + " " + sp.getBlockZ();
                    x.refresh();
                    return Result.ok();
                }),
                Ui.button("spot-pick").label(lang.ref("entries.spot-pick")).onClick(x -> pickSpot(x, (st, l) -> {
                    st.spotWorld = l.getWorld().getName();
                    st.spotText = l.getBlockX() + " " + l.getBlockY() + " " + l.getBlockZ();
                }))));
        Location to = plugin.moveActions().spot(viewer, e);
        s.child(to == null ? Ui.text(ctx.text("entries.refused.spot")).style(Ui.TextStyle.WARN).maxLines(2)
                : Ui.text(ctx.text("entries.spot-now", "position", PlayerActions.at(to), "world", to.getWorld().getName())).maxLines(2));
    }

    /** Core's world pick of a position (any world); the choice goes into the admin's entries state. */
    private Result pickSpot(PanelAction from, java.util.function.BiConsumer<EntryState, Location> store) {
        WorldPick pick = WorldPick.builder(plugin.lang().ref("pick.title")).target(PickKind.POSITION).reach(64)
                .onPick((viewer, c) -> {
                    if (!(c.target() instanceof Picked.Position pos)) return Result.error(plugin.lang().plain(viewer, "pick.wrong"));
                    World w = Bukkit.getWorld(pos.world());
                    if (w == null) return Result.error(plugin.lang().plain(viewer, "pick.wrong"));
                    store.accept(state(viewer), new Location(w, pos.at().x(), pos.at().y(), pos.at().z()));
                    return Result.ok();
                }).build();
        return plugin.core().gui().pickers().world(from, pick);
    }

    private void spread(PanelContext ctx, Ui.Section s, EntryState e, Player target) {
        Lang lang = plugin.lang();
        Player viewer = ctx.player();
        var who = MoveActions.spreadWho(e, target);
        List<String> names = new ArrayList<>(who.values());
        String shown = names.size() <= 6 ? String.join(", ", names) : String.join(", ", names.subList(0, 6)) + " +" + (names.size() - 6);
        s.child(Ui.row().gap(6).children(Ui.text(ctx.text("entries.spread-who", "count", names.size(), "players", shown)).maxLines(2).grow(3),
                Ui.button("spread-choose").label(lang.ref("entries.spread-choose")).onClick(this::choosePlayers)));
        if (!e.retryNames.isEmpty()) s.child(Ui.button("spread-retry").label(lang.ref("entries.spread-retry")).onClick(a -> {
            a.closeAndThen(pl -> EntryChest.retrySpread(plugin, pl));
            return Result.ok();
        }));
        Location c = plugin.moveActions().spreadCenter(viewer, e);
        s.child(Ui.row().gap(6).children(
                Ui.text(ctx.text(e.spreadPicked ? "entries.spread-center-picked" : "entries.spread-center-me", "x", c.getBlockX(), "z", c.getBlockZ(), "world", c.getWorld().getName()))
                        .maxLines(2).grow(3),
                Ui.button("spread-me").label(lang.ref("entries.spot-me")).onClick(x -> { state(x.player()).spreadPicked = false; x.refresh(); return Result.ok(); }),
                Ui.button("spread-pick").label(lang.ref("entries.spot-pick")).onClick(x -> pickSpot(x, (st, l) -> {
                    st.spreadPicked = true;
                    st.spreadWorld = l.getWorld().getName();
                    st.spreadX = l.getX();
                    st.spreadZ = l.getZ();
                }))));
        e.spreadRange = Math.clamp(e.spreadRange, 1, MoveActions.MAX_RANGE);
        e.spreadDistance = Math.clamp(e.spreadDistance, 0, MoveActions.MAX_DISTANCE);
        s.child(Ui.row().gap(8).children(
                Look.compact(Ui.number("spread-distance", lang.ref("entries.spread-distance")).range(0, MoveActions.MAX_DISTANCE, 1).value(e.spreadDistance))
                        .onChange((x, value) -> { state(x.player()).spreadDistance = (int) Math.round(value); x.refresh(); return Result.ok(); }).grow(1),
                Look.compact(Ui.number("spread-range", lang.ref("entries.spread-range")).range(1, MoveActions.MAX_RANGE, 1).value(e.spreadRange))
                        .onChange((x, value) -> { state(x.player()).spreadRange = (int) Math.round(value); x.refresh(); return Result.ok(); }).grow(1)));
    }

    /** Core's player picker with several choices (online players); the choice replaces the spread list. */
    private Result choosePlayers(PanelAction from) {
        EntryState e = state(from.player());
        PlayerPick pick = PlayerPick.builder(plugin.lang().ref("entries.spread-pick-title")).sources(PlayerSource.ONLINE, PlayerSource.NEARBY)
                .includeSelf(true).multiple(MoveActions.MAX_SPREAD).preselected(java.util.Set.copyOf(e.spread.keySet()))
                .onPick((admin, picks) -> {
                    if (picks.chosen().isEmpty()) return Result.ok();
                    EntryState st = state(admin);
                    st.spread.clear();
                    for (PickedPlayer c : picks.chosen()) st.spread.put(c.id(), c.name());
                    return Result.ok();
                }).build();
        from.closeAndThen(p -> plugin.core().gui().pickers().players(plugin.owner(), p, pick, FullMode.back(plugin, q -> plugin.playerMenu().reopen(q))));
        return Result.ok();
    }

    private void transfer(PanelContext ctx, Ui.Section s, EntryState e) {
        Lang lang = plugin.lang();
        MoveActions.Target chosen = plugin.moveActions().transferChoice(e);
        if (chosen == null) { s.child(Ui.text(ctx.text("entries.refused.transfer")).style(Ui.TextStyle.WARN).maxLines(2)); return; }
        Ui.Select sel = Look.inlineChips(Ui.select("transfer-to", lang.ref("entries.transfer-to")));
        for (MoveActions.Target t : plugin.transferTargets()) sel.option(t.key(), t.label());
        if (chosen != null) sel.value(chosen.key());
        s.child(sel.onChange((x, value) -> {
            if (plugin.moveActions().target(value) == null) return Result.error("?");
            state(x.player()).transfer = value;
            x.refresh();
            return Result.ok();
        }));
        if (chosen != null) s.child(Look.small(Ui.text(ctx.text("entries.transfer-address", "address", chosen.address())).style(Ui.TextStyle.MUTED).nowrap()));
        s.child(Look.small(Ui.text(ctx.text("entries.transfer-note")).style(Ui.TextStyle.MUTED).maxLines(2)));
    }

    /** For tests and the chest: whether the transfer tile shows (the config list has a target). */
    boolean transferAvailable() { return !plugin.transferTargets().isEmpty(); }
}
