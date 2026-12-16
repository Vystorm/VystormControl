package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.actions.ActionPreview;
import Vystorm.vystorm_core.actions.ActionResult;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Date;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Supplier;
import org.bukkit.BanEntry;
import org.bukkit.BanList;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.OfflinePlayer;
import org.bukkit.ServerTickManager;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * The action layer of the Server menu: every change the menu (screen, chest or a server check) makes goes through
 * here, as an {@link ActionPreview} run by Core's action runner, which checks the permissions again (the own node and
 * the vanilla node of {@link ServerAction}), refuses a danger action without a confirmed call, writes the log line with
 * before and after and sends the staff note. Whitelist and bans are the server's own lists (Bukkit API), so the vanilla
 * commands and the json files see the same. IP addresses never leave this class in full: rows, previews and the log
 * show them masked. Server thread.
 */
final class ServerActions {
    static final int MAX_FORCELOAD_AREA = 256, MAX_STEPS = 72_000, MAX_SPRINT = 72_000, MAX_IDLE = 1440;
    static final double MIN_RATE = 1, MAX_RATE = 10_000;

    private final FullMode plugin;
    private volatile Datapacks packs;

    ServerActions(FullMode plugin) { this.plugin = plugin; }

    private String t(CommandSender viewer, String key, Object... args) { return plugin.lang().plain(viewer, key, args); }

    private String onOff(CommandSender viewer, boolean on) { return t(viewer, on ? "value.is-on" : "value.is-off"); }

    private ActionPreview.Builder preview(ServerAction a) {
        ActionPreview.Builder b = ActionPreview.builder(a.id).confirm(a.danger);
        for (String n : a.nodes) b.permission(n);
        if (plugin.staffNote()) b.notify(Section.NOTIFY);
        return b;
    }

    private ActionResult run(CommandSender actor, ActionPreview p, boolean confirmed, String target, Supplier<ActionResult> action) {
        // server-wide state: on the global thread (Folia); forced chunks go on to their own regions from there
        ActionResult r = plugin.core().admin().actions().run(plugin.owner(), actor, p, confirmed, () -> FullMode.global(plugin, actor, action));
        if (r.isOk() && actor instanceof Player admin) plugin.used(admin, Catalog.ofAction(p.id()), target == null ? "" : target, target == null ? "" : target);
        return r;
    }

    private ActionResult done(CommandSender actor, Object before, Object after) { return ActionResult.ok(t(actor, "action.done"), before, after); }

    /** Whether the viewer may use an action (own node and vanilla node). */
    boolean may(CommandSender viewer, ServerAction a) { return plugin.core().admin().actions().missing(viewer, a.nodes) == null; }

    boolean may(CommandSender viewer, List<String> nodes) { return plugin.core().admin().actions().missing(viewer, nodes) == null; }

    // ---- whitelist

    /** Online players who are neither on the whitelist nor op: the ones an enforced whitelist kicks (vanilla's rule). */
    static List<Player> unlisted() {
        List<Player> out = new ArrayList<>();
        for (Player p : List.copyOf(Bukkit.getOnlinePlayers())) if (!p.isWhitelisted() && !p.isOp()) out.add(p);
        return out;
    }

    /** Kicks those of {@code targets} who are still online (the server may have kicked them itself); returns how many had to go. */
    private int kick(List<Player> targets) {
        for (Player p : targets) if (p.isOnline()) FullMode.runFor(plugin, p, () -> { if (p.isOnline()) p.kickPlayer(t(p, "server.whitelist.kicked")); });
        return targets.size();
    }

    ActionPreview whitelistSwitchPreview(CommandSender viewer, boolean on) {
        boolean enforced = Bukkit.isWhitelistEnforced();
        int kicked = on && enforced ? unlisted().size() : 0;
        String text = on ? (enforced ? t(viewer, "server.whitelist.action-on-enforce", "count", kicked) : t(viewer, "server.whitelist.action-on"))
                : t(viewer, "server.whitelist.action-off");
        return preview(ServerAction.WHITELIST_SWITCH).text(text).confirm(on && enforced)
                .apiCall("Bukkit.setWhitelist(" + on + ")" + (on && enforced ? "; kick " + kicked : "")).command("/whitelist " + (on ? "on" : "off"))
                .change(onOff(viewer, Bukkit.hasWhitelist()), onOff(viewer, on)).build();
    }

    ActionResult whitelistSwitch(CommandSender actor, boolean on, boolean confirmed) {
        boolean before = Bukkit.hasWhitelist();
        if (before == on) return ActionResult.failed(t(actor, on ? "server.whitelist.already-on" : "server.whitelist.already-off"));
        return run(actor, whitelistSwitchPreview(actor, on), confirmed, "", () -> {
            List<Player> leave = on && Bukkit.isWhitelistEnforced() ? unlisted() : List.of();
            Bukkit.setWhitelist(on);
            int kicked = kick(leave);
            return Bukkit.hasWhitelist() == on ? ActionResult.ok(t(actor, "server.whitelist.done", "count", kicked), onOff(actor, before), onOff(actor, on))
                    : ActionResult.failed(t(actor, "player.refused.server"));
        });
    }

    ActionPreview enforcePreview(CommandSender viewer, boolean on) {
        boolean active = Bukkit.hasWhitelist();
        int kicked = on && active ? unlisted().size() : 0;
        return preview(ServerAction.WHITELIST_ENFORCE)
                .text(on ? (active ? t(viewer, "server.whitelist.action-enforce-kick", "count", kicked) : t(viewer, "server.whitelist.action-enforce-on"))
                        : t(viewer, "server.whitelist.action-enforce-off"))
                .confirm(on && active).apiCall("Bukkit.setWhitelistEnforced(" + on + ")").commandNote(t(viewer, "server.whitelist.enforce-note"))
                .change(onOff(viewer, Bukkit.isWhitelistEnforced()), onOff(viewer, on)).build();
    }

    ActionResult enforce(CommandSender actor, boolean on, boolean confirmed) {
        boolean before = Bukkit.isWhitelistEnforced();
        if (before == on) return ActionResult.failed(t(actor, "server.whitelist.same"));
        return run(actor, enforcePreview(actor, on), confirmed, "", () -> {
            List<Player> leave = on && Bukkit.hasWhitelist() ? unlisted() : List.of();
            Bukkit.setWhitelistEnforced(on);
            int kicked = kick(leave);
            return Bukkit.isWhitelistEnforced() == on ? ActionResult.ok(t(actor, "server.whitelist.done", "count", kicked), onOff(actor, before), onOff(actor, on))
                    : ActionResult.failed(t(actor, "player.refused.server"));
        });
    }

    /** The whitelist, sorted by name; only names that contain the search. */
    static List<OfflinePlayer> whitelisted(String search) {
        String q = search == null ? "" : search.trim().toLowerCase(Locale.ROOT);
        List<OfflinePlayer> out = new ArrayList<>();
        for (OfflinePlayer o : Bukkit.getWhitelistedPlayers()) if (q.isEmpty() || name(o).toLowerCase(Locale.ROOT).contains(q)) out.add(o);
        out.sort(Comparator.comparing(o -> name(o).toLowerCase(Locale.ROOT)));
        return out;
    }

    static String name(OfflinePlayer o) {
        String n = o.getName();
        return n == null ? o.getUniqueId().toString().substring(0, 8) : n;
    }

    ActionPreview whitelistAddPreview(CommandSender viewer, String name, boolean add) {
        ServerAction a = add ? ServerAction.WHITELIST_ADD : ServerAction.WHITELIST_REMOVE;
        return preview(a).text(t(viewer, add ? "player.action.whitelist-on" : "player.action.whitelist-off", "player", name)).target(name)
                .apiCall(name + ".setWhitelisted(" + add + ")").command("/whitelist " + (add ? "add " : "remove ") + name)
                .change(!add, add).build();
    }

    /**
     * The offline player of {@code id} as the server's user cache knows it, so whitelist.json gets the name:
     * {@code Bukkit.getOfflinePlayer(UUID)} of a player who is not online carries an empty name on Paper and Purpur
     * (1.20.6 to 26.3; {@code getName()} still answers from the cache) and wrote {@code "name": ""}. Paper's cache
     * lookup by name never asks Mojang; elsewhere the name is used only in offline mode (no lookup either). The UUID
     * must match, or the plain UUID player is used.
     */
    @SuppressWarnings("deprecation")
    static OfflinePlayer named(UUID id, String name) {
        OfflinePlayer byId = Bukkit.getOfflinePlayer(id);
        if (name == null || name.isBlank() || byId.isOnline()) return byId;
        try {
            Object cached = Bukkit.class.getMethod("getOfflinePlayerIfCached", String.class).invoke(null, name);
            if (cached instanceof OfflinePlayer o && id.equals(o.getUniqueId())) return o;
        } catch (ReflectiveOperationException | RuntimeException notPaper) { /* below */ }
        try {
            if (!Bukkit.getOnlineMode()) {
                OfflinePlayer o = Bukkit.getOfflinePlayer(name);
                if (id.equals(o.getUniqueId())) return o;
            }
        } catch (RuntimeException unknown) { /* below */ }
        return byId;
    }

    ActionResult whitelistAdd(CommandSender actor, UUID id, String name, boolean add) {
        OfflinePlayer o = add ? named(id, name) : Bukkit.getOfflinePlayer(id);
        if (o.isWhitelisted() == add) return ActionResult.failed(t(actor, add ? "server.whitelist.listed" : "server.whitelist.not-listed", "player", name));
        return run(actor, whitelistAddPreview(actor, name, add), false, "", () -> {
            o.setWhitelisted(add);
            return o.isWhitelisted() == add ? done(actor, !add, add) : ActionResult.failed(t(actor, "player.refused.server"));
        });
    }

    // ---- ban list

    /**
     * One ban: {@code key} is the row id (the player's UUID; for an IP ban a short hash of the address, never the address),
     * {@code shown} the player's name or the masked address.
     */
    record Ban(String key, UUID id, String shown, String reason, String source, Date created, Date expires, boolean ip) {}

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static Collection<BanEntry> entries(BanList.Type type) {
        BanList list = Bukkit.getBanList(type);
        return list == null ? List.of() : List.copyOf((Collection<BanEntry>) list.getEntries());
    }

    /** The address of an IP ban as text (never shown; only masked and hashed). */
    private static String address(BanEntry<?> e) {
        Object t = e.getBanTarget();
        return t instanceof InetAddress a ? a.getHostAddress() : String.valueOf(e.getTarget());
    }

    /** {@code 203.0.x.x}, {@code 2001:db8:x:x}: enough to tell two bans apart, not enough to find the person. */
    static String mask(String ip) {
        if (ip == null || ip.isBlank()) return "x";
        if (ip.contains(":")) {
            String[] g = ip.split(":");
            return (g.length > 0 ? g[0] : "x") + ":" + (g.length > 1 ? g[1] : "x") + ":x:x";
        }
        String[] o = ip.split("\\.");
        return o.length == 4 ? o[0] + "." + o[1] + ".x.x" : "x";
    }

    /** Row key of an IP ban: 12 hex digits of SHA-256 (the address is not in the screen document or the log). */
    static String hash(String ip) {
        try {
            return "ip" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(ip.getBytes(StandardCharsets.UTF_8))).substring(0, 12);
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    private static Ban ban(BanEntry<?> e, boolean ip) {
        if (ip) {
            String a = address(e);
            String reference = hash(a);
            return new Ban(reference, null, mask(a) + " #" + reference, e.getReason(), e.getSource(), e.getCreated(), e.getExpiration(), true);
        }
        Object t = e.getBanTarget();
        UUID id = null;
        String name = e.getTarget();
        if (t instanceof org.bukkit.profile.PlayerProfile pp) {
            id = pp.getUniqueId();
            if (pp.getName() != null) name = pp.getName();
        }
        String shown = name == null || name.isBlank() ? (id == null ? "?" : id.toString().substring(0, 8)) : name;
        String key = id != null ? id.toString() : "n" + hash(shown).substring(2);
        return new Ban(key, id, shown, e.getReason(), e.getSource(), e.getCreated(), e.getExpiration(), false);
    }

    /** Player bans (or IP bans), newest first; only those whose name, reason or source contains the search. */
    static List<Ban> bans(boolean ip, String search) {
        String q = search == null ? "" : search.trim().toLowerCase(Locale.ROOT);
        List<Ban> out = new ArrayList<>();
        for (BanEntry<?> e : entries(ip ? BanList.Type.IP : BanList.Type.PROFILE)) {
            Ban b = ban(e, ip);
            if (!q.isEmpty() && !(low(b.shown()).contains(q) || low(b.reason()).contains(q) || low(b.source()).contains(q))) continue;
            out.add(b);
        }
        out.sort(Comparator.comparing((Ban b) -> b.created() == null ? 0L : -b.created().getTime()).thenComparing(Ban::shown));
        return out;
    }

    private static String low(String s) { return s == null ? "" : s.toLowerCase(Locale.ROOT); }

    private static BanEntry<?> find(String key, boolean ip) {
        for (BanEntry<?> e : entries(ip ? BanList.Type.IP : BanList.Type.PROFILE)) if (ban(e, ip).key().equals(key)) return e;
        return null;
    }

    static Ban banByKey(String key, boolean ip) {
        BanEntry<?> e = find(key, ip);
        return e == null ? null : ban(e, ip);
    }

    /** "until yyyy-MM-dd HH:mm" or "forever" in the viewer's language. */
    String until(CommandSender viewer, Date expires) {
        return expires == null ? t(viewer, "player.banstate.forever") : t(viewer, "player.banstate.until", "time", PlayerActions.until(expires.toInstant()));
    }

    ActionPreview pardonPreview(CommandSender viewer, Ban b) {
        ServerAction a = b.ip() ? ServerAction.IP_PARDON : ServerAction.BAN_PARDON;
        ActionPreview.Builder p = preview(a).text(t(viewer, b.ip() ? "server.bans.action-pardon-ip" : "player.action.unban", "player", b.shown(), "ip", b.shown()))
                .target(b.shown()).change(until(viewer, b.expires()), t(viewer, "player.banstate.none"));
        if (b.ip()) p.apiCall("ipBanEntry(" + b.shown() + ").remove()").commandNote(t(viewer, "server.bans.ip-note"));
        else p.apiCall("banEntry(" + b.shown() + ").remove()").command("/pardon " + b.shown());
        return p.build();
    }

    ActionResult pardon(CommandSender actor, String key, boolean ip, boolean confirmed) {
        BanEntry<?> e = find(key, ip);
        if (e == null) return ActionResult.failed(t(actor, "server.bans.gone"));
        Ban b = ban(e, ip);
        return run(actor, pardonPreview(actor, b), confirmed, "", () -> {
            e.remove();
            return find(key, ip) == null ? done(actor, until(actor, b.expires()), t(actor, "player.banstate.none")) : ActionResult.failed(t(actor, "player.refused.server"));
        });
    }

    ActionPreview expiryPreview(CommandSender viewer, Ban b, String duration) {
        Duration d = PlayerActions.duration(duration);
        Date to = d == null ? null : Date.from(Instant.now().plus(d));
        ServerAction a = b.ip() ? ServerAction.IP_EXPIRY : ServerAction.BAN_EXPIRY;
        return preview(a).text(t(viewer, "server.bans.action-expiry", "player", b.shown(), "before", until(viewer, b.expires()), "after", until(viewer, to)))
                .target(b.shown()).apiCall((b.ip() ? "ipBanEntry(" : "banEntry(") + b.shown() + ").setExpiration(" + (to == null ? "null" : PlayerActions.until(to.toInstant())) + "); save()")
                .commandNote(t(viewer, b.ip() ? "server.bans.ip-note" : "player.cmd-note.ban-duration"))
                .change(until(viewer, b.expires()), until(viewer, to)).build();
    }

    ActionResult expiry(CommandSender actor, String key, boolean ip, String duration, boolean confirmed) {
        if (!PlayerActions.DURATIONS.contains(duration)) return ActionResult.failed(t(actor, "player.refused.duration"));
        BanEntry<?> e = find(key, ip);
        if (e == null) return ActionResult.failed(t(actor, "server.bans.gone"));
        Ban b = ban(e, ip);
        Duration d = PlayerActions.duration(duration);
        return run(actor, expiryPreview(actor, b, duration), confirmed, "", () -> {
            Date to = d == null ? null : Date.from(Instant.now().plus(d));
            e.setExpiration(to);
            e.save();
            BanEntry<?> after = find(key, ip);
            return after != null && java.util.Objects.equals(after.getExpiration() == null ? null : after.getExpiration().getTime() / 1000, to == null ? null : to.getTime() / 1000)
                    ? done(actor, until(actor, b.expires()), until(actor, to)) : ActionResult.failed(t(actor, "player.refused.server"));
        });
    }

    // ---- saves

    ActionPreview savePreview(CommandSender viewer) {
        return preview(ServerAction.SAVE_ALL).text(t(viewer, "server.saves.action-save", "count", Bukkit.getWorlds().size()))
                .apiCall("Bukkit.savePlayers(); world.save() for each world").command("/save-all").build();
    }

    ActionResult save(CommandSender actor) {
        return run(actor, savePreview(actor), false, "", () -> {
            Bukkit.savePlayers();
            int n = 0;
            for (World w : Bukkit.getWorlds()) { w.save(); n++; }
            return ActionResult.ok(t(actor, "server.saves.saved", "count", n), "", n + " worlds");
        });
    }

    ActionPreview autosavePreview(CommandSender viewer, World w, boolean on) {
        return preview(on ? ServerAction.AUTOSAVE_ON : ServerAction.AUTOSAVE_OFF).world(w.getName())
                .text(t(viewer, "server.saves.action-auto", "world", w.getName(), "before", onOff(viewer, w.isAutoSave()), "after", onOff(viewer, on)))
                .apiCall(w.getName() + ".setAutoSave(" + on + ")").command(on ? "/save-on" : "/save-off").commandNote(t(viewer, "server.saves.auto-note"))
                .change(onOff(viewer, w.isAutoSave()), onOff(viewer, on)).build();
    }

    private final java.util.Map<UUID, Object> pauses = new java.util.HashMap<>();

    ActionPreview pausePreview(Player actor, World world) {
        return preview(ServerAction.AUTOSAVE_OFF).world(world.getName()).confirm(true)
                .text(t(actor, "server.saves.pause", "world", world.getName())).change(true, false).build();
    }

    ActionResult pause(Player actor, World world, boolean confirmed) {
        if (!world.isAutoSave()) return ActionResult.failed(t(actor, "server.whitelist.same"));
        return run(actor, pausePreview(actor, world), confirmed, world.getName(), () -> {
            Object token = new Object();
            UUID id = world.getUID();
            plugin.core().tasks().of(plugin.owner(), "autosave").later(5 * 60 * 20L, () -> {
                if (pauses.remove(id, token)) resume(id);
            });
            pauses.put(id, token);
            world.setAutoSave(false);
            return done(actor, true, false);
        });
    }

    private void resume(UUID id) {
        World world = Bukkit.getWorld(id);
        if (world != null && !world.isAutoSave()) world.setAutoSave(true);
    }

    void restorePauses() {
        for (UUID id : pauses.keySet()) resume(id);
        pauses.clear();
    }

    ActionResult autosave(CommandSender actor, World w, boolean on) {
        boolean before = w.isAutoSave();
        if (before == on) return ActionResult.failed(t(actor, "server.whitelist.same"));
        return run(actor, autosavePreview(actor, w, on), false, w.getName(), () -> {
            pauses.remove(w.getUID());
            w.setAutoSave(on);
            return w.isAutoSave() == on ? done(actor, onOff(actor, before), onOff(actor, on)) : ActionResult.failed(t(actor, "player.refused.server"));
        });
    }

    // ---- datapacks

    Datapacks packs() {
        Datapacks d = packs;
        if (d == null) packs = d = Datapacks.detect();
        return d;
    }

    /** Tests and server checks: a stand-in pack list. */
    void packs(Datapacks d) { packs = d; }

    Datapacks.Pack pack(String id) {
        for (Datapacks.Pack p : packs().list()) if (p.id().equals(id)) return p;
        return null;
    }

    ActionPreview datapackPreview(CommandSender viewer, Datapacks.Pack p, boolean on) {
        return preview(ServerAction.DATAPACK).target(p.id())
                .text(t(viewer, on ? "server.datapacks.action-on" : "server.datapacks.action-off", "pack", p.id()))
                .apiCall("Bukkit.getDatapackManager().getPack(" + p.id() + ").setEnabled(" + on + ")")
                .command("/datapack " + (on ? "enable " : "disable ") + Datapacks.quoted(p.id()))
                .change(onOff(viewer, p.enabled()), onOff(viewer, on)).build();
    }

    ActionResult datapack(CommandSender actor, String id, boolean on, boolean confirmed) {
        Datapacks d = packs();
        Datapacks.Pack p = pack(id);
        if (p == null) return ActionResult.failed(t(actor, "server.datapacks.unknown", "pack", id));
        if (!d.canToggle()) return ActionResult.failed(t(actor, "server.datapacks.no-toggle"));
        if (p.enabled() == on) return ActionResult.failed(t(actor, "server.whitelist.same"));
        if (!on && p.locked()) return ActionResult.failed(t(actor, "server.datapacks.required", "pack", id));
        return run(actor, datapackPreview(actor, p, on), confirmed, "", () -> {
            if (!d.set(id, on)) return ActionResult.failed(t(actor, "player.refused.server"));
            ServerTools.forget();
            return done(actor, onOff(actor, !on), onOff(actor, on));
        });
    }

    // ---- tick (Bukkit 1.20.4+; the page is hidden where the server has no tick manager)

    /** The server's tick manager, or null on a server without one. */
    static ServerTickManager ticks() {
        try { return Bukkit.getServerTickManager(); } catch (RuntimeException | LinkageError missing) { return null; }
    }

    static boolean tickAvailable() { return ticks() != null; }

    static String rate(double r) { return WorldActions.fmt(Math.round(r * 10) / 10.0); }

    ActionPreview freezePreview(CommandSender viewer, boolean on) {
        ServerTickManager tm = ticks();
        return preview(ServerAction.TICK_FREEZE).text(t(viewer, on ? "server.tick.action-freeze" : "server.tick.action-unfreeze"))
                .apiCall("Bukkit.getServerTickManager().setFrozen(" + on + ")").command(on ? "/tick freeze" : "/tick unfreeze")
                .change(tm == null ? "" : onOff(viewer, tm.isFrozen()), onOff(viewer, on)).build();
    }

    ActionResult freeze(CommandSender actor, boolean on) {
        ServerTickManager tm = ticks();
        if (tm == null) return ActionResult.failed(t(actor, "server.tick.missing"));
        if (tm.isFrozen() == on) return ActionResult.failed(t(actor, "server.whitelist.same"));
        return run(actor, freezePreview(actor, on), false, "", () -> {
            tm.setFrozen(on);
            return tm.isFrozen() == on ? done(actor, onOff(actor, !on), onOff(actor, on)) : ActionResult.failed(t(actor, "player.refused.server"));
        });
    }

    /** {@code steps} 0 stops a running step. */
    ActionPreview stepPreview(CommandSender viewer, int steps) {
        return preview(ServerAction.TICK_STEP).text(steps == 0 ? t(viewer, "server.tick.action-step-stop") : t(viewer, "server.tick.action-step", "count", steps))
                .apiCall(steps == 0 ? "Bukkit.getServerTickManager().stopStepping()" : "Bukkit.getServerTickManager().stepGameIfFrozen(" + steps + ")")
                .command(steps == 0 ? "/tick step stop" : "/tick step " + steps).change("", steps).build();
    }

    ActionResult step(CommandSender actor, int steps) {
        ServerTickManager tm = ticks();
        if (tm == null) return ActionResult.failed(t(actor, "server.tick.missing"));
        if (steps < 0 || steps > MAX_STEPS) return ActionResult.failed(t(actor, "server.tick.bad-steps", "max", MAX_STEPS));
        if (steps > 0 && !tm.isFrozen()) return ActionResult.failed(t(actor, "server.tick.not-frozen"));
        return run(actor, stepPreview(actor, steps), false, "", () -> {
            boolean ok = steps == 0 ? tm.stopStepping() : tm.stepGameIfFrozen(steps);
            return ok ? done(actor, "", steps) : ActionResult.failed(t(actor, steps == 0 ? "server.tick.not-stepping" : "server.tick.not-frozen"));
        });
    }

    ActionPreview ratePreview(CommandSender viewer, double rate) {
        ServerTickManager tm = ticks();
        String before = tm == null ? "" : rate(tm.getTickRate());
        return preview(ServerAction.TICK_RATE).text(t(viewer, "server.tick.action-rate", "before", before, "after", rate(rate)))
                .apiCall("Bukkit.getServerTickManager().setTickRate(" + rate(rate) + ")").command("/tick rate " + rate(rate)).change(before, rate(rate)).build();
    }

    ActionResult rate(CommandSender actor, double rate) {
        ServerTickManager tm = ticks();
        if (tm == null) return ActionResult.failed(t(actor, "server.tick.missing"));
        if (!(rate >= MIN_RATE && rate <= MAX_RATE)) return ActionResult.failed(t(actor, "server.tick.bad-rate"));
        String before = rate(tm.getTickRate());
        return run(actor, ratePreview(actor, rate), false, "", () -> {
            tm.setTickRate((float) rate);
            return done(actor, before, rate(tm.getTickRate()));
        });
    }

    /** {@code ticks} 0 stops a running sprint (that one does not ask). */
    ActionPreview sprintPreview(CommandSender viewer, int ticks) {
        return preview(ServerAction.TICK_SPRINT).confirm(ticks > 0)
                .text(ticks == 0 ? t(viewer, "server.tick.action-sprint-stop") : t(viewer, "server.tick.action-sprint", "count", ticks, "seconds", ticks / 20))
                .apiCall(ticks == 0 ? "Bukkit.getServerTickManager().stopSprinting()" : "Bukkit.getServerTickManager().requestGameToSprint(" + ticks + ")")
                .command(ticks == 0 ? "/tick sprint stop" : "/tick sprint " + ticks).change("", ticks).build();
    }

    ActionResult sprint(CommandSender actor, int ticks, boolean confirmed) {
        ServerTickManager tm = ticks();
        if (tm == null) return ActionResult.failed(t(actor, "server.tick.missing"));
        if (ticks < 0 || ticks > MAX_SPRINT) return ActionResult.failed(t(actor, "server.tick.bad-steps", "max", MAX_SPRINT));
        return run(actor, sprintPreview(actor, ticks), confirmed, "", () -> {
            if (ticks == 0) return tm.stopSprinting() ? done(actor, "", 0) : ActionResult.failed(t(actor, "server.tick.not-sprinting"));
            tm.requestGameToSprint(ticks);
            return done(actor, "", ticks);
        });
    }

    // ---- forceload (chunks; vanilla's command takes block coordinates)

    /** The forced chunks of a world as {x, z}, sorted. */
    static List<int[]> forced(World w) {
        List<int[]> out = new ArrayList<>();
        for (Chunk c : w.getForceLoadedChunks()) out.add(new int[]{c.getX(), c.getZ()});
        out.sort(Comparator.<int[]>comparingInt(c -> c[0]).thenComparingInt(c -> c[1]));
        return out;
    }

    ActionPreview forceAddPreview(CommandSender viewer, World w, int cx, int cz, boolean add) {
        ServerAction a = add ? ServerAction.FORCELOAD_ADD : ServerAction.FORCELOAD_REMOVE;
        return preview(a).world(w.getName())
                .text(t(viewer, add ? "server.forceload.action-add" : "server.forceload.action-remove", "x", cx, "z", cz, "world", w.getName()))
                .apiCall(w.getName() + ".setChunkForceLoaded(" + cx + ", " + cz + ", " + add + ")")
                .command(plugin.actions().in(w, "forceload " + (add ? "add " : "remove ") + cx * 16 + " " + cz * 16))
                .change(!add, add).build();
    }

    /** Folia: a chunk's force-load flag is set on the thread of its region. */
    private void force(World w, int cx, int cz, boolean add) {
        plugin.tasks().region(w, cx, cz, () -> w.setChunkForceLoaded(cx, cz, add));
    }

    ActionResult forceAdd(CommandSender actor, World w, int cx, int cz, boolean add) {
        if (w.isChunkForceLoaded(cx, cz) == add) return ActionResult.failed(t(actor, add ? "server.forceload.already" : "server.forceload.not-forced", "x", cx, "z", cz));
        return run(actor, forceAddPreview(actor, w, cx, cz, add), false, w.getName(), () -> {
            if (FullMode.folia()) { force(w, cx, cz, add); return done(actor, !add, add); }
            w.setChunkForceLoaded(cx, cz, add);
            return w.isChunkForceLoaded(cx, cz) == add ? done(actor, !add, add) : ActionResult.failed(t(actor, "player.refused.server"));
        });
    }

    ActionPreview forceClearPreview(CommandSender viewer, World w) {
        int n = w.getForceLoadedChunks().size();
        return preview(ServerAction.FORCELOAD_CLEAR).world(w.getName()).text(t(viewer, "server.forceload.action-clear", "count", n, "world", w.getName()))
                .apiCall(w.getName() + ".setChunkForceLoaded(x, z, false) for each").command(plugin.actions().in(w, "forceload remove all")).change(n, 0).build();
    }

    ActionResult forceClear(CommandSender actor, World w, boolean confirmed) {
        int n = w.getForceLoadedChunks().size();
        if (n == 0) return ActionResult.failed(t(actor, "server.forceload.none", "world", w.getName()));
        return run(actor, forceClearPreview(actor, w), confirmed, w.getName(), () -> {
            if (FullMode.folia()) { for (int[] c : forced(w)) force(w, c[0], c[1], false); return done(actor, n, 0); }
            for (int[] c : forced(w)) w.setChunkForceLoaded(c[0], c[1], false);
            int left = w.getForceLoadedChunks().size();
            return left == 0 ? done(actor, n, 0) : ActionResult.failed(t(actor, "player.refused.server"));
        });
    }

    /** Number of chunks a block box touches. */
    static long chunks(int x1, int z1, int x2, int z2) {
        long dx = Math.abs((long) Math.floorDiv(x2, 16) - Math.floorDiv(x1, 16)) + 1, dz = Math.abs((long) Math.floorDiv(z2, 16) - Math.floorDiv(z1, 16)) + 1;
        return dx * dz;
    }

    ActionPreview forceAreaPreview(CommandSender viewer, World w, int x1, int z1, int x2, int z2) {
        long n = chunks(x1, z1, x2, z2);
        return preview(ServerAction.FORCELOAD_AREA).world(w.getName())
                .text(t(viewer, "server.forceload.action-area", "count", n, "world", w.getName(), "from", x1 + " " + z1, "to", x2 + " " + z2))
                .apiCall(w.getName() + ".setChunkForceLoaded(x, z, true) for " + n + " chunks")
                .command(plugin.actions().in(w, "forceload add " + x1 + " " + z1 + " " + x2 + " " + z2)).change(w.getForceLoadedChunks().size(), "+" + n).build();
    }

    ActionResult forceArea(CommandSender actor, World w, int x1, int z1, int x2, int z2, boolean confirmed) {
        long n = chunks(x1, z1, x2, z2);
        if (n > MAX_FORCELOAD_AREA) return ActionResult.failed(t(actor, "server.forceload.too-many", "count", n, "max", MAX_FORCELOAD_AREA));
        return run(actor, forceAreaPreview(actor, w, x1, z1, x2, z2), confirmed, w.getName(), () -> {
            int before = w.getForceLoadedChunks().size();
            if (FullMode.folia()) {
                int added = 0;
                for (int cx = Math.floorDiv(Math.min(x1, x2), 16); cx <= Math.floorDiv(Math.max(x1, x2), 16); cx++)
                    for (int cz = Math.floorDiv(Math.min(z1, z2), 16); cz <= Math.floorDiv(Math.max(z1, z2), 16); cz++) {
                        if (!w.isChunkForceLoaded(cx, cz)) added++;
                        force(w, cx, cz, true);
                    }
                return ActionResult.ok(t(actor, "server.forceload.added", "count", added), before, before + added);
            }
            for (int cx = Math.floorDiv(Math.min(x1, x2), 16); cx <= Math.floorDiv(Math.max(x1, x2), 16); cx++)
                for (int cz = Math.floorDiv(Math.min(z1, z2), 16); cz <= Math.floorDiv(Math.max(z1, z2), 16); cz++) w.setChunkForceLoaded(cx, cz, true);
            int after = w.getForceLoadedChunks().size();
            return ActionResult.ok(t(actor, "server.forceload.added", "count", after - before), before, after);
        });
    }

    // ---- idle timeout

    ActionPreview idlePreview(CommandSender viewer, int minutes) {
        int now = Bukkit.getIdleTimeout();
        return preview(ServerAction.IDLE).text(t(viewer, "server.info.action-idle", "before", idleText(viewer, now), "after", idleText(viewer, minutes)))
                .apiCall("Bukkit.setIdleTimeout(" + minutes + ")").command("/setidletimeout " + minutes).change(now, minutes).build();
    }

    String idleText(CommandSender viewer, int minutes) { return minutes <= 0 ? t(viewer, "server.info.idle-off") : t(viewer, "server.info.idle-minutes", "minutes", minutes); }

    ActionResult idle(CommandSender actor, int minutes) {
        if (minutes < 0 || minutes > MAX_IDLE) return ActionResult.failed(t(actor, "server.info.bad-idle", "max", MAX_IDLE));
        int before = Bukkit.getIdleTimeout();
        return run(actor, idlePreview(actor, minutes), false, "", () -> {
            Bukkit.setIdleTimeout(minutes);
            return Bukkit.getIdleTimeout() == minutes ? done(actor, before, minutes) : ActionResult.failed(t(actor, "player.refused.server"));
        });
    }

    // ---- the open form of the page

    /** The preview of the form that is open on the page (shown as "Runs" and "Copy as command"), or null. */
    ActionPreview formPreview(CommandSender viewer, ControlState.View v) {
        if (v.serverForm == null) return null;
        return switch (v.serverForm) {
            case "expiry", "ip-expiry" -> {
                Ban b = banByKey(v.formKey, v.serverForm.equals("ip-expiry"));
                yield b == null ? null : expiryPreview(viewer, b, v.expiry);
            }
            case "tick-step" -> stepPreview(viewer, v.tickSteps);
            case "tick-rate" -> ratePreview(viewer, v.tickRate);
            case "tick-sprint" -> sprintPreview(viewer, v.sprintTicks);
            case "idle" -> idlePreview(viewer, v.idleMinutes < 0 ? Bukkit.getIdleTimeout() : v.idleMinutes);
            default -> null;
        };
    }

    /** The action of a form (for the permission check of the form's tile). */
    static ServerAction formAction(String form) {
        return form == null ? null : switch (form) {
            case "expiry" -> ServerAction.BAN_EXPIRY;
            case "ip-expiry" -> ServerAction.IP_EXPIRY;
            case "tick-step" -> ServerAction.TICK_STEP;
            case "tick-rate" -> ServerAction.TICK_RATE;
            case "tick-sprint" -> ServerAction.TICK_SPRINT;
            case "idle" -> ServerAction.IDLE;
            default -> null;
        };
    }

    /** Runs the open form (Run in the bottom bar). Danger forms need {@code confirmed}; the runner checks it. */
    ActionResult runForm(CommandSender actor, ControlState.View v, boolean confirmed) {
        if (v.serverForm == null) return ActionResult.failed(t(actor, "player.refused.no-form"));
        return switch (v.serverForm) {
            case "expiry" -> expiry(actor, v.formKey, false, v.expiry, confirmed);
            case "ip-expiry" -> expiry(actor, v.formKey, true, v.expiry, confirmed);
            case "tick-step" -> step(actor, v.tickSteps);
            case "tick-rate" -> rate(actor, v.tickRate);
            case "tick-sprint" -> sprint(actor, v.sprintTicks, confirmed);
            case "idle" -> idle(actor, v.idleMinutes < 0 ? Bukkit.getIdleTimeout() : v.idleMinutes);
            default -> ActionResult.failed(t(actor, "player.refused.no-form"));
        };
    }
}
