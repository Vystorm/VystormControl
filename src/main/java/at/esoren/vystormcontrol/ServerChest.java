package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.actions.ActionResult;
import Vystorm.vystorm_core.picker.PickReturn;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiFunction;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.ServerTickManager;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * The chest version of the Server menu, for spectators, players without the resource pack and servers with screens
 * off. Same pages and the same {@link ServerActions}; a click acts at once. Danger actions ask once more on the
 * server: a second click on the same tile within 10 s (whitelist with enforce, datapacks, sprint, remove all, IP bans);
 * only that second click runs them with {@code confirmed}.
 */
final class ServerChest {
    private ServerChest() {}

    private static String t(FullMode plugin, Player p, String key, Object... args) { return plugin.lang().plain(p, key, args); }

    private static final Material[] ICONS = {Material.WHITE_BANNER, Material.BARRIER, Material.CHEST, Material.KNOWLEDGE_BOOK, Material.CLOCK,
            Material.LODESTONE, Material.BOOK, Material.COMMAND_BLOCK, Material.BELL};

    /** The page the admin's view is on (the menu's fallback). */
    static void open(FullMode plugin, Player p) {
        ServerPage page = ServerPage.of(plugin.state().of(p.getUniqueId()).serverPage);
        if (page == null || !plugin.serverMenu().may(p, page)) home(plugin, p);
        else page(plugin, p, page);
    }

    static void home(FullMode plugin, Player p) {
        if (!plugin.mayServer(p)) { plugin.lang().send(p, "no-permission"); return; }
        ControlChest c = ControlChest.create(plugin, p, 3, "server.chest.title");
        int slot = 9;   // nine pages since 0.5.0: 9..17, the home arrow keeps 18
        for (ServerPage s : ServerPage.values()) {
            if (!plugin.serverMenu().may(p, s)) continue;
            c.put(slot++, ICONS[s.ordinal()], t(plugin, p, "stab." + s.key()), List.of(t(plugin, p, "server.chest.desc." + s.key())), (v, click) -> {
                plugin.state().of(v.getUniqueId()).serverPage = s.key();
                page(plugin, v, s);
            });
        }
        c.put(18, Material.ARROW, t(plugin, p, "chest.home"), List.of(), (v, click) -> PlayerChest.home(plugin, v));
        c.show(p);
    }

    static void page(FullMode plugin, Player p, ServerPage page) {
        if (!plugin.serverMenu().may(p, page)) { plugin.lang().send(p, "no-permission"); return; }
        ControlState.View v = plugin.state().of(p.getUniqueId());
        v.serverPage = page.key();
        v.serverForm = null;   // the chest has no forms: every tile acts at once or asks once more
        switch (page) {
            case WHITELIST -> whitelist(plugin, p, 0);
            case BANS -> bans(plugin, p);
            case SAVES -> saves(plugin, p);
            case DATAPACKS -> datapacks(plugin, p);
            case TICK -> tick(plugin, p);
            case FORCELOAD -> forceload(plugin, p);
            case INFO -> info(plugin, p);
            case FUNCTIONS -> EntryChest.functions(plugin, p, 0);
            case BROADCAST -> EntryChest.broadcast(plugin, p);
        }
    }

    private static void back(FullMode plugin, ControlChest c, Player p) {
        c.put(c.size() - 9, Material.ARROW, t(plugin, p, "chest.back"), List.of(), (v, click) -> home(plugin, v));
    }

    /** Shows the result in chat (also a success with its own message) and opens the chest again. */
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

    private static boolean may(FullMode plugin, Player p, ServerAction a) { return plugin.serverActions().may(p, a); }

    // ---- whitelist: 36 names per page, click removes

    static void whitelist(FullMode plugin, Player p, int pageNo) {
        ServerActions actions = plugin.serverActions();
        ControlState.View v = plugin.state().of(p.getUniqueId());
        ControlChest c = ControlChest.create(plugin, p, 6, "server.chest.whitelist", "count", Bukkit.getWhitelistedPlayers().size());
        Runnable again = () -> whitelist(plugin, p, pageNo);
        boolean on = Bukkit.hasWhitelist(), enforced = Bukkit.isWhitelistEnforced();
        c.put(0, on ? Material.LIME_DYE : Material.GRAY_DYE, t(plugin, p, "server.whitelist.switch") + ": " + t(plugin, p, on ? "value.is-on" : "value.is-off"),
                List.of(on ? "/whitelist off" : "/whitelist on", t(plugin, p, "server.whitelist.switch-desc")),
                (x, click) -> twice(plugin, x, "wl-on:" + !on, actions.whitelistSwitchPreview(x, !on).text(), (pl, ok) -> actions.whitelistSwitch(pl, !on, ok), again));
        c.put(1, enforced ? Material.LIME_DYE : Material.GRAY_DYE, t(plugin, p, "server.whitelist.enforce") + ": " + t(plugin, p, enforced ? "value.is-on" : "value.is-off"),
                List.of(t(plugin, p, "server.whitelist.enforce-desc")),
                (x, click) -> twice(plugin, x, "wl-enforce:" + !enforced, actions.enforcePreview(x, !enforced).text(), (pl, ok) -> actions.enforce(pl, !enforced, ok), again));
        int unlisted = ServerActions.unlisted().size();
        c.put(2, Material.PAPER, t(plugin, p, unlisted == 0 ? "server.whitelist.all-listed" : "server.whitelist.unlisted", "count", unlisted),
                List.of(t(plugin, p, "server.whitelist.note")), null);
        c.put(4, Material.PLAYER_HEAD, t(plugin, p, "server.whitelist.add"), List.of(), (x, click) -> {
            x.closeInventory();
            plugin.core().gui().pickers().players(plugin.owner(), x, plugin.serverMenu().whitelistPick(), FullMode.back(plugin, q -> whitelist(plugin, q, 0)));
        });
        search(plugin, c, p, 6, () -> whitelist(plugin, p, 0));
        List<OfflinePlayer> listed = ServerActions.whitelisted(v.serverSearch);
        int pages = Math.max(1, (listed.size() + 35) / 36), pg = Math.clamp(pageNo, 0, pages - 1);
        List<OfflinePlayer> shown = listed.subList(pg * 36, Math.min(listed.size(), pg * 36 + 36));
        for (int i = 0; i < shown.size(); i++) {
            OfflinePlayer o = shown.get(i);
            String name = ServerActions.name(o);
            UUID id = o.getUniqueId();
            c.put(9 + i, Material.PLAYER_HEAD, name, List.of("/whitelist remove " + name, t(plugin, p, "server.chest.click-remove")),
                    (x, click) -> after(plugin, x, actions.whitelistAdd(x, id, name, false), () -> whitelist(plugin, x, pg)));
        }
        if (listed.isEmpty()) c.put(22, Material.BARRIER, t(plugin, p, v.serverSearch.isBlank() ? "server.whitelist.empty" : "home.none"), List.of(), null);
        back(plugin, c, p);
        if (pg > 0) c.put(48, Material.ARROW, t(plugin, p, "chest.previous"), List.of(), (x, click) -> whitelist(plugin, x, pg - 1));
        if (pg < pages - 1) c.put(50, Material.ARROW, t(plugin, p, "chest.next"), List.of(), (x, click) -> whitelist(plugin, x, pg + 1));
        c.show(p);
    }

    /** A compass tile that asks for a search text in Core's prompt, then shows the page again. */
    private static void search(FullMode plugin, ControlChest c, Player p, int slot, Runnable again) {
        String now = plugin.state().of(p.getUniqueId()).serverSearch;
        c.put(slot, Material.COMPASS, t(plugin, p, "home.search") + (now.isBlank() ? "" : ": " + now), List.of(t(plugin, p, "server.search-hint")), (x, click) -> {
            x.closeInventory();
            plugin.core().dialogs().prompt(plugin.owner(), x, plugin.lang().ref("home.search"), plugin.lang().ref("server.search-hint"), now,
                    typed -> { plugin.state().of(x.getUniqueId()).serverSearch = typed == null ? "" : LogLines.clean(typed).trim(); again.run(); }, again, Player::isOnline);
        });
    }

    // ---- bans: left click unbans, right click sets the chosen expiry; IP bans need a second click

    static void bans(FullMode plugin, Player p) {
        ServerActions actions = plugin.serverActions();
        ControlState.View v = plugin.state().of(p.getUniqueId());
        ControlChest c = ControlChest.create(plugin, p, 6, "server.chest.bans");
        Runnable again = () -> bans(plugin, p);
        int slot = 0;
        if (actions.may(p, ServerAction.BANLIST)) {
            for (ServerActions.Ban b : ServerActions.bans(false, v.serverSearch)) {
                if (slot >= 36) break;
                c.put(slot++, Material.PLAYER_HEAD, b.shown(), lore(plugin, p, b), (x, click) -> {
                    if (click.isRightClick()) after(plugin, x, actions.expiry(x, b.key(), false, plugin.state().of(x.getUniqueId()).expiry, false), again);
                    else after(plugin, x, actions.pardon(x, b.key(), false, false), again);
                });
            }
        }
        if (actions.may(p, ServerAction.IP_LIST)) {
            slot = 36;
            for (ServerActions.Ban b : ServerActions.bans(true, v.serverSearch)) {
                if (slot >= 45) break;
                c.put(slot++, Material.NAME_TAG, b.shown(), lore(plugin, p, b), (x, click) -> {
                    if (click.isRightClick()) twice(plugin, x, "ipx:" + b.key(), actions.expiryPreview(x, b, plugin.state().of(x.getUniqueId()).expiry).text(),
                            (pl, ok) -> actions.expiry(pl, b.key(), true, plugin.state().of(pl.getUniqueId()).expiry, ok), again);
                    else twice(plugin, x, "ipu:" + b.key(), actions.pardonPreview(x, b).text(), (pl, ok) -> actions.pardon(pl, b.key(), true, ok), again);
                });
            }
        }
        back(plugin, c, p);
        c.put(49, Material.CLOCK, t(plugin, p, "server.bans.new-expiry") + ": " + t(plugin, p, PlayerActions.durationKey(v.expiry)), List.of(t(plugin, p, "chest.next-duration")), (x, click) -> {
            ControlState.View view = plugin.state().of(x.getUniqueId());
            int i = PlayerActions.DURATIONS.indexOf(view.expiry);
            view.expiry = PlayerActions.DURATIONS.get((i + 1) % PlayerActions.DURATIONS.size());
            bans(plugin, x);
        });
        search(plugin, c, p, 53, again);
        c.show(p);
    }

    private static List<String> lore(FullMode plugin, Player p, ServerActions.Ban b) {
        List<String> l = new ArrayList<>();
        l.add(plugin.serverActions().until(p, b.expires()));
        l.add(t(plugin, p, "server.chest.by", "source", b.source() == null || b.source().isBlank() ? "-" : b.source()));
        if (b.reason() != null && !b.reason().isBlank()) l.add(b.reason());
        l.add(t(plugin, p, b.ip() ? "server.chest.ip-click" : "server.chest.ban-click"));
        return l;
    }

    // ---- saves

    static void saves(FullMode plugin, Player p) {
        ServerActions actions = plugin.serverActions();
        ControlChest c = ControlChest.create(plugin, p, 3, "server.chest.saves");
        Runnable again = () -> saves(plugin, p);
        if (may(plugin, p, ServerAction.SAVE_ALL))
            c.put(4, Material.CHEST, t(plugin, p, "server.saves.save"), List.of("/save-all", t(plugin, p, "server.saves.now-text")), (x, click) -> after(plugin, x, actions.save(x), again));
        int slot = 9;
        for (World w : Bukkit.getWorlds()) {
            if (slot > 17) break;
            boolean auto = w.isAutoSave();
            String name = w.getName();
            c.put(slot++, auto ? Material.LIME_DYE : Material.GRAY_DYE, name + ": " + t(plugin, p, auto ? "value.is-on" : "value.is-off"),
                    List.of(auto ? "/save-off" : "/save-on", t(plugin, p, "server.saves.auto-note"), t(plugin, p, "server.saves.pause-click", "world", name)), (x, click) -> {
                        World world = Bukkit.getWorld(name);
                        if (world != null && world.isAutoSave() && click.isRightClick()) twice(plugin, x, "pause:" + world.getUID(),
                                actions.pausePreview(x, world).text(), (pl, ok) -> actions.pause(pl, world, ok), again);
                        else if (world != null) after(plugin, x, actions.autosave(x, world, !world.isAutoSave()), again);
                    });
        }
        back(plugin, c, p);
        c.show(p);
    }

    // ---- datapacks

    static void datapacks(FullMode plugin, Player p) {
        ServerActions actions = plugin.serverActions();
        Datapacks packs = actions.packs();
        ControlChest c = ControlChest.create(plugin, p, 6, "server.chest.datapacks");
        Runnable again = () -> datapacks(plugin, p);
        List<Datapacks.Pack> all = packs.list();
        for (int i = 0; i < Math.min(45, all.size()); i++) {
            Datapacks.Pack pk = all.get(i);
            var preview = actions.datapackPreview(p, pk, !pk.enabled());
            List<String> lore = new ArrayList<>(List.of(t(plugin, p, pk.enabled() ? "server.datapacks.enabled" : "server.datapacks.disabled"), preview.command()));
            if (pk.locked()) lore.add(t(plugin, p, "server.datapacks.required-tag"));
            lore.add(t(plugin, p, packs.canToggle() ? "server.chest.pack-click" : "server.chest.pack-copy"));
            c.put(i, pk.enabled() ? Material.LIME_DYE : Material.GRAY_DYE, pk.id(), lore, (x, click) -> {
                if (!packs.canToggle()) { x.closeInventory(); plugin.core().admin().actions().copyAsCommand(x, actions.datapackPreview(x, pk, !pk.enabled())); return; }
                twice(plugin, x, "pack:" + pk.id() + ":" + !pk.enabled(), actions.datapackPreview(x, pk, !pk.enabled()).text(),
                        (pl, ok) -> actions.datapack(pl, pk.id(), !pk.enabled(), ok), again);
            });
        }
        if (all.isEmpty()) c.put(22, Material.PAPER, t(plugin, p, "server.datapacks.no-list"), List.of("/datapack list"), (x, click) -> {
            x.closeInventory();
            plugin.core().admin().actions().copyAsCommand(x, Vystorm.vystorm_core.actions.ActionPreview.builder("datapack.list").command("/datapack list").build());
        });
        back(plugin, c, p);
        c.show(p);
    }

    // ---- tick: freeze, step (left 1, right 20, shift 100), rate (left +1, right -1, shift 10), sprint 1 minute (second click)

    static void tick(FullMode plugin, Player p) {
        ServerActions actions = plugin.serverActions();
        ControlChest c = ControlChest.create(plugin, p, 3, "server.chest.tick");
        Runnable again = () -> tick(plugin, p);
        ServerTickManager tm = ServerActions.ticks();
        if (tm != null) {
            boolean frozen = tm.isFrozen();
            c.put(10, frozen ? Material.BLUE_ICE : Material.ICE, t(plugin, p, frozen ? "server.tick.unfreeze" : "server.tick.freeze"),
                    List.of(frozen ? "/tick unfreeze" : "/tick freeze"), (x, click) -> after(plugin, x, actions.freeze(x, !frozen), again));
            c.put(12, Material.REPEATER, t(plugin, p, "server.tick.step"), List.of(t(plugin, p, "server.chest.step-click")),
                    (x, click) -> after(plugin, x, actions.step(x, click.isShiftClick() ? 100 : click.isRightClick() ? 20 : 1), again));
            double rate = tm.getTickRate();
            c.put(14, Material.CLOCK, t(plugin, p, "server.tick.rate") + ": " + ServerActions.rate(rate), List.of(t(plugin, p, "chest.rule-number")), (x, click) -> {
                double next = Math.clamp(Math.round(rate) + (click.isRightClick() ? -1 : 1) * (click.isShiftClick() ? 10 : 1), ServerActions.MIN_RATE, ServerActions.MAX_RATE);
                after(plugin, x, actions.rate(x, next), again);
            });
            if (tm.isSprinting())
                c.put(16, Material.BARRIER, t(plugin, p, "server.tick.sprint-stop"), List.of("/tick sprint stop"), (x, click) -> after(plugin, x, actions.sprint(x, 0, false), again));
            else
                c.put(16, Material.SUGAR, t(plugin, p, "server.tick.sprint") + " 1200", List.of("/tick sprint 1200", t(plugin, p, "chest.twice")),
                        (x, click) -> twice(plugin, x, "sprint", actions.sprintPreview(x, 1200).text(), (pl, ok) -> actions.sprint(pl, 1200, ok), again));
            c.put(4, Material.PAPER, t(plugin, p, "server.tick.state") + ": " + t(plugin, p, tm.isSprinting() ? "server.tick.sprinting" : tm.isStepping() ? "server.tick.stepping"
                    : frozen ? "server.tick.frozen" : "server.tick.normal"), List.of(t(plugin, p, "server.info.tps") + ": " + ServerMenu.tps(plugin.core().compat().platform().getTPS())), null);
        }
        back(plugin, c, p);
        c.show(p);
    }

    // ---- forceload: world, add here, area, remove all (second click), chunks (click removes)

    static void forceload(FullMode plugin, Player p) {
        ServerActions actions = plugin.serverActions();
        ControlState.View v = plugin.state().of(p.getUniqueId());
        World w = plugin.serverMenu().forceWorld(p, v);
        List<int[]> chunks = ServerActions.forced(w);
        ControlChest c = ControlChest.create(plugin, p, 6, "server.chest.forceload", "world", w.getName(), "count", chunks.size());
        Runnable again = () -> forceload(plugin, p);
        List<World> worlds = Bukkit.getWorlds();
        c.put(0, Material.GRASS_BLOCK, t(plugin, p, "chest.world", "world", w.getName()), List.of(t(plugin, p, "chest.world-hint")), (x, click) -> {
            int i = worlds.indexOf(w);
            v.forcePage = 0;
            v.forceWorld = worlds.get((i + 1) % worlds.size()).getName();
            forceload(plugin, x);
        });
        String name = w.getName();
        c.put(2, Material.LODESTONE, t(plugin, p, "server.forceload.add-here-other"), List.of(t(plugin, p, "server.forceload.title", "world", name)), (x, click) -> {
            World world = Bukkit.getWorld(name);
            if (world == null || !world.equals(x.getWorld())) { x.sendMessage(LogLines.clean(t(plugin, x, "spawn.other-world"))); return; }
            after(plugin, x, actions.forceAdd(x, world, x.getLocation().getBlockX() >> 4, x.getLocation().getBlockZ() >> 4, true), again);
        });
        if (plugin.core().gui().pickers().available())
            c.put(4, Material.MAP, t(plugin, p, "server.forceload.add-area"), List.of(t(plugin, p, "server.forceload.note", "max", ServerActions.MAX_FORCELOAD_AREA)), (x, click) -> {
                x.closeInventory();
                plugin.core().gui().pickers().world(plugin.owner(), x, plugin.serverMenu().areaPick(w, q -> forceload(plugin, q)), FullMode.back(plugin, q -> forceload(plugin, q)));
            });
        if (!chunks.isEmpty())
            c.put(6, Material.TNT, t(plugin, p, "server.forceload.clear"), List.of(t(plugin, p, "chest.twice")), (x, click) -> {
                World world = Bukkit.getWorld(name);
                if (world != null) twice(plugin, x, "fl-clear:" + name, actions.forceClearPreview(x, world).text(), (pl, ok) -> actions.forceClear(pl, world, ok), again);
            });
        var page = v.chunkPage(chunks, 36);
        String label = (v.forcePage + 1) + " / " + v.forcePages;
        if (v.forcePage > 0) c.put(48, Material.ARROW, t(plugin, p, "chest.previous"), List.of(label), (x, click) -> { v.forcePage--; again.run(); });
        if (v.forcePage + 1 < v.forcePages) c.put(50, Material.ARROW, t(plugin, p, "chest.next"), List.of(label), (x, click) -> { v.forcePage++; again.run(); });
        c.put(49, Material.COMPASS, t(plugin, p, "chunk-filter"), List.of(label, v.forceFilter), (x, click) ->
                plugin.core().dialogs().prompt(plugin.owner(), x, plugin.lang().ref("chunk-filter"), "X Z", v.forceFilter,
                        typed -> { v.forceFilter = typed == null ? "" : typed.trim(); v.forcePage = 0; again.run(); }, again, Player::isOnline));
        for (int i = 0; i < page.size(); i++) {
            int cx = page.get(i)[0], cz = page.get(i)[1];
            c.put(9 + i, Material.FILLED_MAP, t(plugin, p, "server.forceload.chunk", "x", cx, "z", cz),
                    List.of(t(plugin, p, "server.forceload.blocks", "x1", cx * 16, "x2", cx * 16 + 15, "z1", cz * 16, "z2", cz * 16 + 15), t(plugin, p, "server.chest.click-remove")),
                    (x, click) -> {
                        World world = Bukkit.getWorld(name);
                        if (world != null) after(plugin, x, actions.forceAdd(x, world, cx, cz, false), again);
                    });
        }
        if (page.isEmpty()) c.put(22, Material.BARRIER, t(plugin, p, chunks.isEmpty() ? "server.forceload.none" : "chunk-no-match", "world", name), List.of(), null);
        back(plugin, c, p);
        c.show(p);
    }

    // ---- info and idle timeout (left +1, right -1, shift 10; 0 = off)

    static void info(FullMode plugin, Player p) {
        ServerActions actions = plugin.serverActions();
        ControlChest c = ControlChest.create(plugin, p, 3, "server.chest.info");
        Runnable again = () -> info(plugin, p);
        if (actions.may(p, ServerAction.INFO)) {
            List<String> lore = new ArrayList<>();
            lore.add(t(plugin, p, "server.info.version") + ": " + ServerMenu.shortVersion(Bukkit.getVersion()));
            lore.add(t(plugin, p, "server.info.players") + ": " + Bukkit.getOnlinePlayers().size() + " / " + Bukkit.getMaxPlayers());
            lore.add(t(plugin, p, "server.info.worlds") + ": " + Bukkit.getWorlds().size());
            lore.add(t(plugin, p, "server.info.tps") + ": " + ServerMenu.tps(plugin.core().compat().platform().getTPS()));
            lore.add(t(plugin, p, "server.info.whitelist") + ": " + t(plugin, p, Bukkit.hasWhitelist() ? "value.is-on" : "value.is-off"));
            if (actions.may(p, ServerAction.SEED)) lore.add(t(plugin, p, "server.info.seed") + ": " + Bukkit.getWorlds().getFirst().getSeed());
            c.put(11, Material.BOOK, Bukkit.getName() + " " + Bukkit.getBukkitVersion().split("-")[0], lore, null);
        }
        if (may(plugin, p, ServerAction.IDLE)) {
            int now = Bukkit.getIdleTimeout();
            c.put(15, Material.CLOCK, t(plugin, p, "server.info.idle") + ": " + actions.idleText(p, now), List.of("/setidletimeout " + now, t(plugin, p, "chest.rule-number"), t(plugin, p, "server.info.idle-note")),
                    (x, click) -> after(plugin, x, actions.idle(x, Math.clamp(Bukkit.getIdleTimeout() + (click.isRightClick() ? -1 : 1) * (click.isShiftClick() ? 10 : 1), 0, ServerActions.MAX_IDLE)), again));
        }
        back(plugin, c, p);
        c.show(p);
    }
}
