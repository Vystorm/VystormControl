package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.actions.ActionResult;
import Vystorm.vystorm_core.picker.PickKind;
import Vystorm.vystorm_core.picker.PickReturn;
import Vystorm.vystorm_core.picker.Picked;
import Vystorm.vystorm_core.picker.PickedPlayer;
import Vystorm.vystorm_core.picker.PlayerPick;
import Vystorm.vystorm_core.picker.PlayerSource;
import Vystorm.vystorm_core.picker.WorldPick;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiFunction;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * The chest versions of the 0.5.0 entries, for spectators, players without the resource pack and servers with screens
 * off: the player page tiles (to a spot by Core's prompt or world pick, to world spawn, spread through Core's player
 * picker, transfer), the World pages Locate (with Place) and Entities, and the Server pages Functions and Broadcast.
 * Same actions as the screens; danger actions ask once more on the server (a second click within 10 s, or Core's confirm
 * dialog after a prompt).
 */
final class EntryChest {
    private EntryChest() {}

    private static String t(FullMode plugin, Player p, String key, Object... args) { return plugin.lang().plain(p, key, args); }

    private static EntryState state(FullMode plugin, Player p) { return plugin.state().of(p.getUniqueId()).entries; }

    /** The result in chat (also a success with its own message), then the chest again. */
    private static void after(FullMode plugin, Player p, ActionResult r, Runnable reopen) {
        if (!r.isOk()) p.sendMessage(LogLines.clean(r.message().isEmpty() ? t(plugin, p, "result." + r.code()) : r.message()));
        else if (!r.message().isEmpty()) p.sendMessage(LogLines.clean(r.message()));
        reopen.run();
    }

    /** First click arms a 10 s token on the server and says what will happen; the second click on the same tile runs with {@code confirmed}. */
    private static void twice(FullMode plugin, Player admin, String token, String text, BiFunction<Player, Boolean, ActionResult> action, Runnable reopen) {
        ActionResult r = action.apply(admin, false);
        if (r.code().equals(ActionResult.NEEDS_CONFIRM)) {
            if (plugin.state().of(admin.getUniqueId()).confirm(token, System.currentTimeMillis())) r = action.apply(admin, true);
            else { admin.sendMessage(LogLines.clean(t(plugin, admin, "server.chest.click-again", "text", text))); r = ActionResult.ok(""); }
        }
        after(plugin, admin, r, reopen);
    }

    /** Core's confirm dialog with the action's line; Confirm runs it with {@code confirmed}, then {@code reopen}. */
    private static void confirm(FullMode plugin, Player admin, String text, BiFunction<Player, Boolean, ActionResult> action, Runnable reopen) {
        ActionResult first = action.apply(admin, false);
        if (!first.code().equals(ActionResult.NEEDS_CONFIRM)) { after(plugin, admin, first, reopen); return; }
        plugin.core().dialogs().confirm(plugin.owner(), admin, plugin.lang().ref("player.confirm-title"), text,
                () -> after(plugin, admin, action.apply(admin, true), reopen), reopen, Player::isOnline);
    }

    private static Player target(FullMode plugin, Player admin, UUID id) {
        Player t = PlayerMenu.online(id);
        if (t == null || !t.isOnline()) admin.sendMessage(LogLines.clean(t(plugin, admin, "player.refused.offline", "player", plugin.state().of(admin.getUniqueId()).targetName)));
        return t == null || !t.isOnline() ? null : t;
    }

    // ---- the player page's tiles (PlayerChest puts them in slots 27, 28, 34 and 35)

    static void playerTiles(FullMode plugin, ControlChest c, Player p, UUID id, String name, Runnable again) {
        MoveActions move = plugin.moveActions();
        if (may(plugin, p, PlayerAction.TP_SPOT))
            c.put(27, Material.COMPASS, t(plugin, p, "entries.spot"), List.of(t(plugin, p, "entries.chest.spot")), (x, click) -> {
                x.closeInventory();
                if (click.isRightClick()) {
                    WorldPick pick = WorldPick.builder(plugin.lang().ref("pick.title")).target(PickKind.POSITION).reach(64).onPick((viewer, cp) -> {
                        if (!(cp.target() instanceof Picked.Position pos)) return Vystorm.vystorm_core.panel.Result.error(t(plugin, viewer, "pick.wrong"));
                        World w = Bukkit.getWorld(pos.world());
                        Player tg = target(plugin, viewer, id);
                        if (w == null || tg == null) return Vystorm.vystorm_core.panel.Result.ok();
                        after(plugin, viewer, move.spot(viewer, tg, new Location(w, pos.at().x(), pos.at().y(), pos.at().z())), () -> { });
                        return Vystorm.vystorm_core.panel.Result.ok();
                    }).build();
                    plugin.core().gui().pickers().world(plugin.owner(), x, pick, FullMode.back(plugin, q -> PlayerChest.player(plugin, q)));
                    return;
                }
                plugin.core().dialogs().prompt(plugin.owner(), x, plugin.lang().ref("entries.spot"), plugin.lang().ref("entries.spot-hint"), "", typed -> {
                    Player tg = target(plugin, x, id);
                    if (tg == null) { PlayerChest.player(plugin, x); return; }
                    EntryState e = state(plugin, x);
                    e.target(id);
                    e.spotWorld = x.getWorld().getName();
                    e.spotText = typed == null ? "" : LogLines.clean(typed).trim();
                    Location to = move.spot(x, e);
                    after(plugin, x, to == null ? ActionResult.failed(t(plugin, x, "entries.refused.spot")) : move.spot(x, tg, to), () -> PlayerChest.player(plugin, x));
                }, () -> PlayerChest.player(plugin, x), Player::isOnline);
            });
        if (may(plugin, p, PlayerAction.TP_SPAWN))
            c.put(28, Material.RED_BED, t(plugin, p, "entries.tp-spawn"), List.of(), (x, click) -> {
                Player tg = target(plugin, x, id);
                if (tg != null) after(plugin, x, move.toSpawn(x, tg), again);
            });
        if (may(plugin, p, PlayerAction.SPREAD) && !state(plugin, p).retryNames.isEmpty())
            c.put(51, Material.FIREWORK_ROCKET, t(plugin, p, "entries.spread-retry"), List.copyOf(state(plugin, p).retryNames.values()), (x, click) -> retrySpread(plugin, x));
        if (may(plugin, p, PlayerAction.SPREAD))
            c.put(34, Material.FIREWORK_ROCKET, t(plugin, p, "entries.spread"), List.of(t(plugin, p, "entries.chest.spread", "distance", 5, "range", 50), t(plugin, p, "chest.twice")),
                    (x, click) -> { x.closeInventory(); spread(plugin, x, id, name); });
        if (may(plugin, p, PlayerAction.TRANSFER) && plugin.moveForms().transferAvailable())
            c.put(35, Material.ENDER_PEARL, t(plugin, p, "entries.transfer"), List.of(t(plugin, p, "entries.chest.transfer")), (x, click) -> transfer(plugin, x, id, name));
    }

    static void retrySpread(FullMode plugin, Player player) {
        confirm(plugin, player, t(plugin, player, "entries.spread-retry") + ": " + String.join(", ", state(plugin, player).retryNames.values()),
                plugin.moveActions()::retrySpread, () -> plugin.playerMenu().reopen(player));
    }

    private static boolean may(FullMode plugin, Player p, PlayerAction a) { return plugin.core().admin().actions().missing(p, a.nodes) == null; }

    /** Core's player picker with several choices, then the confirm dialog: around the admin, 5 apart, range 50. */
    static void spread(FullMode plugin, Player admin, UUID first, String firstName) {
        PlayerPick pick = PlayerPick.builder(plugin.lang().ref("entries.spread-pick-title")).sources(PlayerSource.ONLINE, PlayerSource.NEARBY).includeSelf(true)
                .multiple(MoveActions.MAX_SPREAD).preselected(java.util.Set.of(first))
                .onPick((viewer, picks) -> {
                    EntryState e = state(plugin, viewer);
                    e.target(first);
                    e.spread.clear();
                    for (PickedPlayer c : picks.chosen()) e.spread.put(c.id(), c.name());
                    return Vystorm.vystorm_core.panel.Result.ok();
                }).build();
        plugin.core().gui().pickers().players(plugin.owner(), admin, pick, FullMode.back(plugin, q -> {
            EntryState e = state(plugin, q);
            if (e.spread.isEmpty()) { PlayerChest.player(plugin, q); return; }
            Map<UUID, String> who = new java.util.LinkedHashMap<>(e.spread);
            Location center = q.getLocation();
            confirm(plugin, q, plugin.moveActions().spreadPreview(q, who, center, 5, 50).text(),
                    (pl, ok) -> plugin.moveActions().spread(pl, who, center, 5, 50, ok), () -> PlayerChest.player(plugin, q));
        }));
    }

    /** The servers of the config list; a click asks once more and sends the player. */
    static void transfer(FullMode plugin, Player p, UUID id, String name) {
        ControlChest c = ControlChest.create(plugin, p, 3, "entries.chest.transfer-title", "player", name);
        int slot = 0;
        for (MoveActions.Target to : plugin.transferTargets()) {
            if (slot >= 18) break;
            c.put(slot++, Material.ENDER_PEARL, to.label(), List.of(to.address(), t(plugin, p, "chest.twice")), (x, click) -> {
                Player tg = target(plugin, x, id);
                if (tg == null) return;
                twice(plugin, x, "transfer:" + id + ":" + to.key(), plugin.moveActions().transferPreview(x, tg, to).text(),
                        (pl, ok) -> plugin.moveActions().transfer(pl, tg, to.key(), ok), () -> PlayerChest.player(plugin, x));
            });
        }
        c.put(18, Material.ARROW, t(plugin, p, "chest.back"), List.of(), (x, click) -> PlayerChest.player(plugin, x));
        c.show(p);
    }

    // ---- World: Locate (left click searches, shift-click places at my position with a second click)

    static void locate(FullMode plugin, Player p, int pageNo) {
        WorldTools tools = plugin.worldTools();
        EntryState e = state(plugin, p);
        World w = plugin.menu().world(p, plugin.state().of(p.getUniqueId()));
        String kind = "biome".equals(e.locateKind) ? "biome" : "structure";
        List<String> ids = tools.ids(kind, e.locateSearch);
        int pages = Math.max(1, (ids.size() + 44) / 45), pg = Math.clamp(pageNo, 0, pages - 1);
        ControlChest c = ControlChest.create(plugin, p, 6, "entries.chest.locate", "world", w.getName(), "page", pg + 1);
        Runnable again = () -> locate(plugin, p, pg);
        boolean place = "structure".equals(kind) && tools.may(p, WorldTools.PLACE_NODES);
        List<String> shown = ids.subList(pg * 45, Math.min(ids.size(), pg * 45 + 45));
        for (int i = 0; i < shown.size(); i++) {
            String id = shown.get(i);
            List<String> lore = new ArrayList<>(List.of(id, t(plugin, p, "entries.chest.locate-click")));
            if (place) lore.add(t(plugin, p, "entries.chest.place-click"));
            c.put(i, WorldToolsPage.icon(kind), tools.name(kind, id)[0], lore, (x, click) -> {
                if (click.isShiftClick() && place) {
                    Location at = WorldTools.placeAt(x, new EntryState());
                    twice(plugin, x, "place:" + id, tools.placePreview(x, id, at).text(), (pl, ok) -> tools.place(pl, id, at, ok), again);
                    return;
                }
                EntryState st = state(plugin, x);
                st.locateChoice = id;
                after(plugin, x, tools.locate(x, w, kind, id, st), again);
            });
        }
        if (ids.isEmpty()) c.put(22, Material.BARRIER, t(plugin, p, "home.none"), List.of(), null);
        c.put(45, Material.ARROW, t(plugin, p, "chest.back"), List.of(), (x, click) -> ControlChest.home(plugin, x));
        c.put(46, "biome".equals(kind) ? Material.GRASS_BLOCK : Material.COMPASS, t(plugin, p, "biome".equals(kind) ? "entries.locate.biomes" : "entries.locate.structures"),
                List.of(t(plugin, p, "entries.chest.kind")), (x, click) -> {
                    EntryState st = state(plugin, x);
                    st.locateKind = "biome".equals(st.locateKind) ? "structure" : "biome";
                    st.locateSearch = "";
                    locate(plugin, x, 0);
                });
        if (pg > 0) c.put(48, Material.ARROW, t(plugin, p, "chest.previous"), List.of(), (x, click) -> locate(plugin, x, pg - 1));
        if (e.found && w.getName().equals(e.foundWorld) && tools.may(p, PlayerAction.GOTO.nodes))
            for (boolean surface : new boolean[]{false, true}) {
                Location to = WorldTools.landing(w, e, surface);
                c.put(surface ? 51 : 49, Material.ENDER_PEARL, t(plugin, p, surface ? "entries.locate.surface" : "entries.locate.teleport"),
                        List.of(PlayerActions.at(to)), to == null ? null : (x, click) -> {
                            x.closeInventory();
                            ActionResult r = tools.teleport(x, to);
                            if (!r.isOk()) after(plugin, x, r, again);
                        });
            }
        if (pg < pages - 1) c.put(50, Material.ARROW, t(plugin, p, "chest.next"), List.of(), (x, click) -> locate(plugin, x, pg + 1));
        c.put(53, Material.OAK_SIGN, t(plugin, p, "home.search") + (e.locateSearch.isBlank() ? "" : ": " + e.locateSearch), List.of(t(plugin, p, "entries.locate.search-hint")), (x, click) -> {
            x.closeInventory();
            plugin.core().dialogs().prompt(plugin.owner(), x, plugin.lang().ref("home.search"), plugin.lang().ref("entries.locate.search-hint"), state(plugin, x).locateSearch,
                    typed -> { state(plugin, x).locateSearch = typed == null ? "" : LogLines.clean(typed).trim(); locate(plugin, x, 0); }, () -> locate(plugin, x, 0), Player::isOnline);
        });
        c.show(p);
    }

    // ---- World: Entities (click selects a type; scope, guarded and remove at the bottom)

    static void entities(FullMode plugin, Player p) {
        EntryState e = state(plugin, p);
        World w = plugin.menu().world(p, plugin.state().of(p.getUniqueId()));
        boolean here = p.getWorld().equals(w);
        int radius = here ? e.entityRadius : 0;
        Location center = WorldTools.center(p, w, radius);
        List<org.bukkit.entity.Entity> scope = WorldTools.inScope(w, center, center == null ? 0 : radius);
        Map<String, int[]> counts = WorldTools.counts(scope);
        e.entityTypes.retainAll(counts.keySet());
        ControlChest c = ControlChest.create(plugin, p, 6, "entries.chest.entities", "world", w.getName(), "count", scope.size());
        Runnable again = () -> entities(plugin, p);
        int slot = 0;
        for (Map.Entry<String, int[]> x : counts.entrySet()) {
            if (slot >= 45) break;
            String type = x.getKey();
            boolean on = e.entityTypes.contains(type);
            c.put(slot++, on ? Material.LIME_DYE : Material.GRAY_DYE, CorePicks.name(plugin, "ENTITY_TYPE", type)[0],
                    List.of(type, t(plugin, p, x.getValue()[1] > 0 ? "entries.entities.count-guarded" : "entries.entities.count", "count", x.getValue()[0], "guarded", x.getValue()[1]),
                            t(plugin, p, "entries.chest.type-click")), (v, click) -> {
                        EntryState st = state(plugin, v);
                        if (!st.entityTypes.remove(type)) st.entityTypes.add(type);
                        entities(plugin, v);
                    });
        }
        if (counts.isEmpty()) c.put(22, Material.BARRIER, t(plugin, p, "entries.entities.none"), List.of(), null);
        c.put(45, Material.ARROW, t(plugin, p, "chest.back"), List.of(), (v, click) -> ControlChest.home(plugin, v));
        c.put(47, Material.SPYGLASS, radius == 0 ? t(plugin, p, "entries.entities.whole") : t(plugin, p, "entries.entities.blocks", "radius", radius),
                List.of(t(plugin, p, here ? "entries.chest.scope" : "entries.entities.other-world")), (v, click) -> {
                    EntryState st = state(plugin, v);
                    int i = WorldTools.RADII.indexOf(st.entityRadius);
                    st.entityRadius = WorldTools.RADII.get((i + 1) % WorldTools.RADII.size());
                    entities(plugin, v);
                });
        c.put(48, e.entityProtected ? Material.NAME_TAG : Material.PAPER, t(plugin, p, "entries.entities.guarded") + ": " + t(plugin, p, e.entityProtected ? "value.is-on" : "value.is-off"),
                List.of(t(plugin, p, "entries.entities.guarded-desc")), (v, click) -> { EntryState st = state(plugin, v); st.entityProtected = !st.entityProtected; entities(plugin, v); });
        int take = WorldTools.matching(scope, e.entityTypes, e.entityProtected).size();
        java.util.Set<String> types = java.util.Set.copyOf(e.entityTypes);
        boolean all = e.entityProtected;
        c.put(50, Material.TNT, t(plugin, p, "entries.entities.remove", "count", take), List.of(t(plugin, p, "entries.entities.note")), (v, click) -> {
            if (types.isEmpty()) { v.sendMessage(LogLines.clean(t(plugin, v, "entries.refused.entities-none"))); return; }
            int rad = v.getWorld().equals(w) ? state(plugin, v).entityRadius : 0;
            WorldTools tools = plugin.worldTools();
            WorldTools.Removal plan = tools.snapshot(v, w, rad, types, all);
            confirm(plugin, v, tools.preview(v, plan).text(), (pl, ok) -> tools.remove(pl, plan, ok), again);
        });
        c.show(p);
    }

    // ---- Server: Functions (left click runs, right click schedules in 60 s; both need a second click)

    static void functions(FullMode plugin, Player p, int pageNo) {
        ServerTools tools = plugin.serverTools();
        ControlState.View v = plugin.state().of(p.getUniqueId());
        List<String> shown = ServerTools.functions(v.serverSearch);
        int pages = Math.max(1, (shown.size() + 44) / 45), pg = Math.clamp(pageNo, 0, pages - 1);
        ControlChest c = ControlChest.create(plugin, p, 6, "entries.chest.functions", "count", ServerTools.functions().size(), "page", pg + 1);
        Runnable again = () -> functions(plugin, p, pg);
        boolean run = plugin.serverMenu().may(p, ServerAction.FUNCTION_RUN), later = plugin.serverMenu().may(p, ServerAction.FUNCTION_SCHEDULE);
        List<String> page = shown.subList(pg * 45, Math.min(shown.size(), pg * 45 + 45));
        for (int i = 0; i < page.size(); i++) {
            String f = page.get(i);
            List<String> lore = new ArrayList<>();
            if (run) lore.add(t(plugin, p, "entries.chest.function-click"));
            if (later) lore.add(t(plugin, p, "entries.chest.schedule-click"));
            c.put(i, Material.COMMAND_BLOCK, f, lore, (x, click) -> {
                boolean sched = click.isRightClick() ? later : !run;
                if (sched ? !later : !run) return;
                twice(plugin, x, (sched ? "schedule:" : "function:") + f, tools.functionPreview(x, f, sched, 60).text(), (pl, ok) -> tools.function(pl, f, sched, 60, ok), again);
            });
        }
        if (shown.isEmpty()) c.put(22, Material.BARRIER, t(plugin, p, "home.none"), List.of(), null);
        c.put(45, Material.ARROW, t(plugin, p, "chest.back"), List.of(), (x, click) -> ServerChest.home(plugin, x));
        if (pg > 0) c.put(48, Material.ARROW, t(plugin, p, "chest.previous"), List.of(), (x, click) -> functions(plugin, x, pg - 1));
        if (pg < pages - 1) c.put(50, Material.ARROW, t(plugin, p, "chest.next"), List.of(), (x, click) -> functions(plugin, x, pg + 1));
        c.put(53, Material.COMPASS, t(plugin, p, "home.search") + (v.serverSearch.isBlank() ? "" : ": " + v.serverSearch), List.of(t(plugin, p, "server.search-hint")), (x, click) -> {
            x.closeInventory();
            plugin.core().dialogs().prompt(plugin.owner(), x, plugin.lang().ref("home.search"), plugin.lang().ref("server.search-hint"), plugin.state().of(x.getUniqueId()).serverSearch,
                    typed -> { plugin.state().of(x.getUniqueId()).serverSearch = typed == null ? "" : LogLines.clean(typed).trim(); functions(plugin, x, 0); },
                    () -> functions(plugin, x, 0), Player::isOnline);
        });
        c.show(p);
    }

    // ---- Server: Broadcast (kind and receivers cycle; the text is typed in Core's prompt, then sent; to all asks once more)

    static void broadcast(FullMode plugin, Player p) {
        EntryState e = state(plugin, p);
        ControlChest c = ControlChest.create(plugin, p, 3, "entries.chest.broadcast");
        c.put(11, Material.OAK_SIGN, t(plugin, p, "entries.broadcast.kind") + ": " + t(plugin, p, "entries.broadcast.kind-" + e.broadcastKind), List.of(t(plugin, p, "entries.chest.cycle")), (x, click) -> {
            EntryState st = state(plugin, x);
            st.broadcastKind = ServerTools.KINDS.get((ServerTools.KINDS.indexOf(st.broadcastKind) + 1) % ServerTools.KINDS.size());
            broadcast(plugin, x);
        });
        c.put(13, Material.PLAYER_HEAD, t(plugin, p, "entries.broadcast.to") + ": " + t(plugin, p, "world".equals(e.broadcastTo) ? "entries.broadcast.to-world" : "entries.broadcast.to-all"),
                List.of(t(plugin, p, "entries.chest.cycle")), (x, click) -> {
                    EntryState st = state(plugin, x);
                    st.broadcastTo = "world".equals(st.broadcastTo) ? "all" : "world";
                    broadcast(plugin, x);
                });
        c.put(15, Material.BELL, t(plugin, p, "entries.run.broadcast"), List.of(t(plugin, p, "entries.chest.broadcast-click")), (x, click) -> {
            x.closeInventory();
            plugin.core().dialogs().prompt(plugin.owner(), x, plugin.lang().ref("entries.broadcast.text"), plugin.lang().ref("entries.broadcast.hint"), state(plugin, x).broadcastText, typed -> {
                EntryState st = state(plugin, x);
                st.broadcastText = typed == null ? "" : LogLines.clean(typed).trim();
                if (st.broadcastText.isEmpty()) { after(plugin, x, ActionResult.failed(t(plugin, x, "entries.refused.text")), () -> broadcast(plugin, x)); return; }
                String kind = st.broadcastKind, to = st.broadcastTo, text = st.broadcastText;
                confirm(plugin, x, plugin.serverTools().broadcastPreview(x, kind, to, text).text(), (pl, ok) -> plugin.serverTools().broadcast(pl, kind, to, text, ok),
                        () -> broadcast(plugin, x));
            }, () -> broadcast(plugin, x), Player::isOnline);
        });
        c.put(18, Material.ARROW, t(plugin, p, "chest.back"), List.of(), (x, click) -> ServerChest.home(plugin, x));
        c.show(p);
    }
}
