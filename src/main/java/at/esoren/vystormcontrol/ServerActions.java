package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.actions.ActionPreview;
import Vystorm.vystorm_core.actions.ActionResult;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Date;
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
    /** Internal part of this class, see {@link ServerWorldActions}; made on first use (stateless, a second copy from a race does no harm). */
    private ServerWorldActions worldActionsPart;
    private ServerWorldActions worldActions() { ServerWorldActions h = worldActionsPart; if (h == null) worldActionsPart = h = new ServerWorldActions(this); return h; }
    /** Internal part of this class, see {@link ServerAccessActions}; made on first use (stateless, a second copy from a race does no harm). */
    private ServerAccessActions accessPart;
    private ServerAccessActions access() { ServerAccessActions h = accessPart; if (h == null) accessPart = h = new ServerAccessActions(this); return h; }
    static final int MAX_FORCELOAD_AREA = 256, MAX_STEPS = 72_000, MAX_SPRINT = 72_000, MAX_IDLE = 1440;
    static final double MIN_RATE = 1, MAX_RATE = 10_000;

    final FullMode plugin;

    ServerActions(FullMode plugin) { this.plugin = plugin; }

    String t(CommandSender viewer, String key, Object... args) { return plugin.lang().plain(viewer, key, args); }

    String onOff(CommandSender viewer, boolean on) { return t(viewer, on ? "value.is-on" : "value.is-off"); }

    ActionPreview.Builder preview(ServerAction a) {
        ActionPreview.Builder b = ActionPreview.builder(a.id).confirm(a.danger);
        for (String n : a.nodes) b.permission(n);
        if (plugin.staffNote()) b.notify(Section.NOTIFY);
        return b;
    }

    ActionResult run(CommandSender actor, ActionPreview p, boolean confirmed, String target, Supplier<ActionResult> action) {
        // server-wide state: on the global thread (Folia); forced chunks go on to their own regions from there
        ActionResult r = plugin.core().admin().actions().run(plugin.owner(), actor, p, confirmed, () -> FullMode.global(plugin, actor, action));
        if (r.isOk() && actor instanceof Player admin) plugin.used(admin, Catalog.ofAction(p.id()), target == null ? "" : target, target == null ? "" : target);
        return r;
    }

    ActionResult done(CommandSender actor, Object before, Object after) { return ActionResult.ok(t(actor, "action.done"), before, after); }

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

    ActionPreview whitelistSwitchPreview(CommandSender viewer, boolean on) { return access().whitelistSwitchPreview(viewer, on); }
    ActionResult whitelistSwitch(CommandSender actor, boolean on, boolean confirmed) { return access().whitelistSwitch(actor, on, confirmed); }
    ActionPreview enforcePreview(CommandSender viewer, boolean on) { return access().enforcePreview(viewer, on); }
    ActionResult enforce(CommandSender actor, boolean on, boolean confirmed) { return access().enforce(actor, on, confirmed); }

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

    ActionPreview whitelistAddPreview(CommandSender viewer, String name, boolean add) { return access().whitelistAddPreview(viewer, name, add); }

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

    ActionResult whitelistAdd(CommandSender actor, UUID id, String name, boolean add) { return access().whitelistAdd(actor, id, name, add); }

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
    static String mask(String ip) { return BanKeys.mask(ip); }

    /** Row key of an IP ban: 12 hex digits of SHA-256 (the address is not in the screen document or the log). */
    static String hash(String ip) { return BanKeys.hash(ip); }

    static Ban ban(BanEntry<?> e, boolean ip) {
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

    static BanEntry<?> find(String key, boolean ip) {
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

    ActionPreview pardonPreview(CommandSender viewer, Ban b) { return access().pardonPreview(viewer, b); }
    ActionResult pardon(CommandSender actor, String key, boolean ip, boolean confirmed) { return access().pardon(actor, key, ip, confirmed); }
    ActionPreview expiryPreview(CommandSender viewer, Ban b, String duration) { return access().expiryPreview(viewer, b, duration); }
    ActionResult expiry(CommandSender actor, String key, boolean ip, String duration, boolean confirmed) { return access().expiry(actor, key, ip, duration, confirmed); }

    // ---- saves

    ActionPreview savePreview(CommandSender viewer) { return worldActions().savePreview(viewer); }
    ActionResult save(CommandSender actor) { return worldActions().save(actor); }
    ActionPreview autosavePreview(CommandSender viewer, World w, boolean on) { return worldActions().autosavePreview(viewer, w, on); }

    final java.util.Map<UUID, Object> pauses = new java.util.HashMap<>();

    ActionPreview pausePreview(Player actor, World world) { return worldActions().pausePreview(actor, world); }
    ActionResult pause(Player actor, World world, boolean confirmed) { return worldActions().pause(actor, world, confirmed); }

    void restorePauses() { worldActions().restorePauses(); }
    ActionResult autosave(CommandSender actor, World w, boolean on) { return worldActions().autosave(actor, w, on); }

    // ---- datapacks

    Datapacks packs() { return worldActions().packs(); }
    void packs(Datapacks d) { worldActions().packs(d); }
    Datapacks.Pack pack(String id) { return worldActions().pack(id); }
    ActionPreview datapackPreview(CommandSender viewer, Datapacks.Pack p, boolean on) { return worldActions().datapackPreview(viewer, p, on); }
    ActionResult datapack(CommandSender actor, String id, boolean on, boolean confirmed) { return worldActions().datapack(actor, id, on, confirmed); }

    // ---- tick (Bukkit 1.20.4+; the page is hidden where the server has no tick manager)

    /** The server's tick manager, or null on a server without one. */
    static ServerTickManager ticks() {
        try { return Bukkit.getServerTickManager(); } catch (RuntimeException | LinkageError missing) { return null; }
    }

    static boolean tickAvailable() { return ticks() != null; }

    static String rate(double r) { return WorldActions.fmt(Math.round(r * 10) / 10.0); }

    ActionPreview freezePreview(CommandSender viewer, boolean on) { return worldActions().freezePreview(viewer, on); }
    ActionResult freeze(CommandSender actor, boolean on) { return worldActions().freeze(actor, on); }
    ActionPreview stepPreview(CommandSender viewer, int steps) { return worldActions().stepPreview(viewer, steps); }
    ActionResult step(CommandSender actor, int steps) { return worldActions().step(actor, steps); }
    ActionPreview ratePreview(CommandSender viewer, double rate) { return worldActions().ratePreview(viewer, rate); }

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

    ActionPreview sprintPreview(CommandSender viewer, int ticks) { return worldActions().sprintPreview(viewer, ticks); }
    ActionResult sprint(CommandSender actor, int ticks, boolean confirmed) { return worldActions().sprint(actor, ticks, confirmed); }

    // ---- forceload (chunks; vanilla's command takes block coordinates)

    /** The forced chunks of a world as {x, z}, sorted. */
    static List<int[]> forced(World w) {
        List<int[]> out = new ArrayList<>();
        for (Chunk c : w.getForceLoadedChunks()) out.add(new int[]{c.getX(), c.getZ()});
        out.sort(Comparator.<int[]>comparingInt(c -> c[0]).thenComparingInt(c -> c[1]));
        return out;
    }

    ActionPreview forceAddPreview(CommandSender viewer, World w, int cx, int cz, boolean add) { return worldActions().forceAddPreview(viewer, w, cx, cz, add); }

    ActionResult forceAdd(CommandSender actor, World w, int cx, int cz, boolean add) { return worldActions().forceAdd(actor, w, cx, cz, add); }
    ActionPreview forceClearPreview(CommandSender viewer, World w) { return worldActions().forceClearPreview(viewer, w); }
    ActionResult forceClear(CommandSender actor, World w, boolean confirmed) { return worldActions().forceClear(actor, w, confirmed); }

    /** Number of chunks a block box touches. */
    static long chunks(int x1, int z1, int x2, int z2) { return ChunkArea.count(x1, z1, x2, z2); }

    ActionPreview forceAreaPreview(CommandSender viewer, World w, int x1, int z1, int x2, int z2) { return worldActions().forceAreaPreview(viewer, w, x1, z1, x2, z2); }
    ActionResult forceArea(CommandSender actor, World w, int x1, int z1, int x2, int z2, boolean confirmed) { return worldActions().forceArea(actor, w, x1, z1, x2, z2, confirmed); }

    // ---- idle timeout

    ActionPreview idlePreview(CommandSender viewer, int minutes) { return worldActions().idlePreview(viewer, minutes); }

    String idleText(CommandSender viewer, int minutes) { return minutes <= 0 ? t(viewer, "server.info.idle-off") : t(viewer, "server.info.idle-minutes", "minutes", minutes); }

    ActionResult idle(CommandSender actor, int minutes) { return worldActions().idle(actor, minutes); }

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
