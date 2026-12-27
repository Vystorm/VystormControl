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
import Vystorm.vystorm_core.picker.PickReturn;
import Vystorm.vystorm_core.picker.PickedPlayer;
import Vystorm.vystorm_core.picker.PlayerPick;
import Vystorm.vystorm_core.picker.PlayerSource;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.BiFunction;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;

/**
 * The player page as one Core panel ({@code player}, argument: the player's UUID), as in the approved mock-up: an info
 * card on the left (head, name, mode, op state, health, food, level, position, world, spawn point, first joined,
 * effects, "Other player..."), on the right the tile groups Game mode, Move, Items and effects, Moderation, the small
 * form of the chosen tile, and the bottom bar with the last action, Copy as command, Cancel and Run. Tiles whose nodes
 * the viewer lacks are hidden; tiles that need the player online are hidden while they are offline. Every run goes
 * through {@link PlayerActions}; danger actions ask once more on the server. Spectators and players without a screen
 * get {@link PlayerChest}.
 */
final class PlayerMenu {
    /** Internal part of this class, see {@link PlayerForms}; made on first use (stateless, a second copy from a race does no harm). */
    private PlayerForms formsPart;
    private PlayerForms forms() { PlayerForms h = formsPart; if (h == null) formsPart = h = new PlayerForms(this); return h; }
    /** Internal part of this class, see {@link PlayerInfoPage}; made on first use (stateless, a second copy from a race does no harm). */
    private PlayerInfoPage infoPagePart;
    private PlayerInfoPage infoPage() { PlayerInfoPage h = infoPagePart; if (h == null) infoPagePart = h = new PlayerInfoPage(this); return h; }
    static final String PANEL = "player";
    static final String ARG_APPLIED = "control.player-arg";
    static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ROOT).withZone(ZoneId.systemDefault());
    static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT).withZone(ZoneId.systemDefault());
    static final List<GameMode> MODES = List.of(GameMode.SURVIVAL, GameMode.CREATIVE, GameMode.ADVENTURE, GameMode.SPECTATOR);

    /** How the page finds an online player by id (a seam: server checks without a game client put a stand-in here). */
    static volatile java.util.function.Function<UUID, Player> lookup = Bukkit::getPlayer;

    static Player online(UUID id) { return id == null ? null : lookup.apply(id); }

    final FullMode plugin;
    private final Panels panels;

    PlayerMenu(FullMode plugin) {
        this.plugin = plugin;
        this.panels = plugin.core().gui().panels().of(plugin.owner());
    }

    void register() {
        panels.register(PANEL, PanelSpec.builder(plugin.lang().ref("player.menu-title"))
                .access(plugin::mayPlayers)
                .contextFallback((p, fc) -> { applyArg(p, fc.arg()); PlayerChest.player(plugin, p); })
                .render(ctx -> {
                    if (ctx.session().get(ARG_APPLIED) == null) {
                        ctx.session().put(ARG_APPLIED, Boolean.TRUE);
                        applyArg(ctx.player(), ctx.arg());
                    }
                    return render(ctx);
                }).build());
    }

    /** Sneak + right-click on a player (Core's player menu): one entry "Admin actions" for staff. */
    void registerPlayerMenuEntry() {
        try {
            plugin.core().gui().playerMenu().register(plugin.owner(), Vystorm.vystorm_core.playermenu.PlayerMenuEntry.builder("admin-actions").priority(900)
                    .icon((viewer, target) -> plugin.lang().name(new ItemStack(Material.COMMAND_BLOCK), viewer, "player.entry", "player", target.getName()))
                    .visibleWhen((viewer, target) -> plugin.mayPlayers(viewer))
                    .onClick((viewer, target, click) -> {
                        UUID id = target.getUniqueId();
                        String name = target.getName();
                        plugin.tasks().entity(viewer, () -> { if (viewer.isOnline()) open(viewer, id, name); });
                        return Vystorm.vystorm_core.playermenu.PlayerMenu.Result.CLOSE;
                    }).build());
        } catch (RuntimeException | LinkageError failure) { plugin.owner().getLogger().warning("Player menu entry not registered, so sneak + right-click on a player shows no admin actions: " + failure); }
    }

    /** A UUID argument chooses the target (the name comes from the server or Core's known players). */
    void applyArg(Player viewer, String arg) {
        UUID id;
        try { id = arg == null || arg.isBlank() ? null : UUID.fromString(arg.trim()); } catch (IllegalArgumentException bad) { id = null; }
        if (id == null) return;
        ControlState.View v = plugin.state().of(viewer.getUniqueId());
        v.target(id, name(id, null));
    }

    /** The shown name of a player: online name, Core's known name, the server's cached name, or the short id. */
    String name(UUID id, String fallback) {
        Player online = PlayerMenu.online(id);
        if (online != null) return online.getName();
        try {
            var known = plugin.core().data().knownPlayers().get(id);
            if (known.isPresent()) return known.get().name();
        } catch (RuntimeException | LinkageError none) { /* fall through */ }
        if (fallback != null && !fallback.isBlank()) return fallback;
        String cached = Bukkit.getOfflinePlayer(id).getName();
        return cached != null ? cached : id.toString().substring(0, 8);
    }

    /** Opens the page of a player; the chest when no screen can open. */
    void open(Player viewer, UUID id, String name) {
        ControlState.View v = plugin.state().of(viewer.getUniqueId());
        v.target(id, name(id, name));
        if (v.nextForm != null) { v.form = v.nextForm; v.nextForm = null; }
        PanelOpenResult r;
        try { r = panels.open(viewer, PANEL, id.toString()); } catch (RuntimeException failure) { r = PanelOpenResult.NONE; }
        if (r == null || r == PanelOpenResult.NONE) PlayerChest.player(plugin, viewer);
    }

    /** Reopens the page of the current target (after a confirm or a pick). */
    void reopen(Player viewer) {
        ControlState.View v = plugin.state().of(viewer.getUniqueId());
        if (v.target == null) plugin.home().open(viewer); else open(viewer, v.target, v.targetName);
    }

    /**
     * Core's player picker (Online / Nearby / Recent / Search); the choice opens its page. Cancel goes back to the page
     * the admin came from: the player page when one was open, else the home page.
     */
    void pick(Player viewer, PanelAction from, boolean backToPage) {
        ControlState.View v = plugin.state().of(viewer.getUniqueId());
        boolean back = backToPage && v.target != null;
        PlayerPick pick = PlayerPick.builder(plugin.lang().ref("player.pick-title"))
                .sources(PlayerSource.ONLINE, PlayerSource.NEARBY, PlayerSource.RECENT, PlayerSource.SEARCH).includeSelf(true)
                .onPick((admin, picks) -> {
                    if (picks.chosen().isEmpty()) return Result.ok();
                    PickedPlayer c = picks.chosen().getFirst();
                    ControlState.View view = plugin.state().of(admin.getUniqueId());
                    view.target(c.id(), c.name());
                    view.picked = true;
                    return Result.ok();
                }).build();
        PickReturn after = FullMode.back(plugin, p -> {
            ControlState.View view = plugin.state().of(p.getUniqueId());
            if (view.picked || back) { view.picked = false; reopen(p); }
            else { view.nextForm = null; plugin.home().open(p); }
        });
        if (from != null) from.closeAndThen(p -> plugin.core().gui().pickers().players(plugin.owner(), p, pick, after));
        else plugin.core().gui().pickers().players(plugin.owner(), viewer, pick, after);
    }

    private boolean may(Player p, PlayerAction a) { return plugin.core().admin().actions().missing(p, a.nodes) == null; }

    boolean shown(Player p, PlayerAction a, boolean online) { return (online || !a.online) && (!plugin.hideDenied() || may(p, a)); }

    Result answer(PanelAction a, ActionResult r) {
        ControlState.View v = plugin.state().of(a.player().getUniqueId());
        v.notice = r.isOk() ? null : (r.message().isEmpty() ? plugin.lang().plain(a.player(), "result." + r.code()) : r.message());
        if (r.code().equals(ActionResult.NO_PERMISSION)) v.notice = plugin.lang().plain(a.player(), "result.no-permission-node", "node", r.message());
        a.refresh();
        return r.isOk() ? Result.ok(r.message()) : Result.error(v.notice == null ? r.code() : v.notice);
    }

    /**
     * Runs an action; when Core's runner answers that it needs a confirm, the confirm is asked on the server (Core's
     * confirm dialog with the action's own line) and only its Confirm button runs it again with {@code confirmed}.
     */
    private Result confirmed(PanelAction a, ActionPreview preview, BiFunction<Player, Boolean, ActionResult> action) {
        ActionResult first = action.apply(a.player(), false);
        if (!first.code().equals(ActionResult.NEEDS_CONFIRM)) {
            if (first.isOk()) closeForm(plugin.state().of(a.player().getUniqueId()));
            return answer(a, first);
        }
        String text = preview == null ? plugin.lang().plain(a.player(), "player.confirm-text") : preview.text();
        a.closeAndThen(p -> askConfirm(p, text, action));
        return Result.ok();
    }

    /** After a run the form closes; the list forms of 0.4.0 (effects, enchantments, attributes) stay open to show the result. */
    static void closeForm(ControlState.View v) {
        PlayerAction a = PlayerAction.ofForm(v.form);
        if (a == PlayerAction.EFFECT || a == PlayerAction.ENCHANT || a == PlayerAction.ATTRIBUTE) return;
        v.form = null;
    }

    void askConfirm(Player p, String text, BiFunction<Player, Boolean, ActionResult> action) {
        plugin.core().dialogs().confirm(plugin.owner(), p, plugin.lang().ref("player.confirm-title"), text, () -> {
            ActionResult r = action.apply(p, true);
            ControlState.View v = plugin.state().of(p.getUniqueId());
            v.notice = r.isOk() ? null : (r.message().isEmpty() ? plugin.lang().plain(p, "result." + r.code()) : r.message());
            if (r.isOk()) closeForm(v);
            reopen(p);
        }, () -> reopen(p), Player::isOnline);
    }

    // ---- page

    Panel render(PanelContext ctx) {
        Lang lang = plugin.lang();
        Player viewer = ctx.player();
        ControlState.View v = plugin.state().of(viewer.getUniqueId());
        if (v.target == null) {
            return Panel.page(lang.ref("player.menu-title")).icon(Ui.item(Material.PLAYER_HEAD)).size(Panel.Size.LARGE)
                    .children(Ui.text(ctx.text("player.none")).style(Ui.TextStyle.MUTED),
                            Ui.button("other").label(lang.ref("player.other")).primary().onClick(a -> { pick(a.player(), a, false); return Result.ok(); }));
        }
        UUID id = v.target;
        OfflinePlayer off = Bukkit.getOfflinePlayer(id);
        Player online = PlayerMenu.online(id);
        boolean on = online != null && online.isOnline();
        String name = on ? online.getName() : v.targetName == null ? name(id, null) : v.targetName;
        v.targetName = name;
        if (v.form != null && !formShown(viewer, v.form, on)) v.form = null;

        Ui.Box left = card(Ui.col().gap(1).grow(1).minWidth(150)).id("info");
        infoPage().info(ctx, left, v, off, online, name);
        Ui.Box right = Ui.col().gap(1).grow(3);
        if (v.notice != null) right.child(Ui.text(v.notice).style(Ui.TextStyle.WARN).id("notice"));
        infoPage().groups(ctx, right, v, off, online, name);
        ActionPreview preview = on || PlayerAction.BAN.form.equals(v.form) ? plugin.playerActions().formPreview(viewer, v, off, name) : null;
        PlayerAction formAction = PlayerAction.ofForm(v.form);
        if (formAction != null && (preview != null || (on && formAction.items()))) right.child(forms().form(ctx, v, off, online, name, preview));
        else if (formAction != null && on && formAction.entries()) right.child(forms().entryForm(ctx, v, online, name));

        String subtitle = on ? ctx.text("player.subtitle-online", "player", name, "minutes", infoPage().minutesOnline(id), "world", online.getWorld().getName(), "ping", ping(online))
                : ctx.text("player.subtitle-offline", "player", name, "seen", infoPage().seen(off));
        Panel panel = Panel.page(ctx.text("player.title", "player", name)).subtitle(subtitle).icon(Look.head(id, name)).size(Panel.Size.LARGE)
                .children(Ui.row().gap(8).children(left, right));
        Look.back(panel, HomeMenu.PANEL);
        panel.footer(footer(ctx, v, off, name, preview));
        String[] last = last(ctx, name);
        Look.footer(panel, last[0], last[1], last[2]);
        return panel;
    }

    /** Whether the viewer may use the form's tile for this target now. */
    private boolean formShown(Player viewer, String form, boolean online) {
        PlayerAction a = PlayerAction.ofForm(form);
        return a != null && shown(viewer, a, online) && may(viewer, a);
    }

    private static Ui.Box card(Ui.Box box) { return Look.on() ? Look.card(box) : box; }

    @SuppressWarnings("deprecation")
    static double maxHealth(Player p) {
        try { return p.getMaxHealth(); } catch (RuntimeException | LinkageError none) { return 20; }
    }

    private static int ping(Player p) {
        try { return p.getPing(); } catch (RuntimeException | LinkageError none) { return 0; }
    }

    static final String[] ROMAN = {"I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X"};

    /** "Speed I 1:12, Haste II 0:30" (English effect names from the key), at most two and "+n". */
    static String effects(PanelContext ctx, Player p) {
        List<String> parts = new ArrayList<>();
        List<PotionEffect> all = new ArrayList<>(p.getActivePotionEffects());
        for (PotionEffect e : all) {
            if (parts.size() == 1) { parts.add("+" + (all.size() - 1)); break; }
            String key = e.getType().getKey().getKey();
            StringBuilder n = new StringBuilder();
            for (String w : key.split("_")) if (!w.isEmpty()) n.append(n.isEmpty() ? "" : " ").append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
            int amp = e.getAmplifier();
            int secs = e.getDuration() / 20;
            String time = e.getDuration() < 0 || secs > 99 * 60 ? "∞" : (secs / 60) + ":" + String.format(Locale.ROOT, "%02d", secs % 60);
            parts.add(n + " " + (amp >= 0 && amp < ROMAN.length ? ROMAN[amp] : Integer.toString(amp + 1)) + " " + time);
        }
        return parts.isEmpty() ? ctx.text("player.no-effects") : String.join(", ", parts);
    }

    // ---- tile groups

    Ui.Button tile(String id, Object label) { return Ui.button(id).label(label); }

    /** A group title: gold text on the screen layout (as in the mock-up; a heading is taller), a heading elsewhere. */
    Ui.Element<?> group(PanelContext ctx, String key) { return Look.group(plugin.lang().ref(key), ctx.text(key)); }

    Ui.Button formTile(ControlState.View v, PlayerAction a, Object label) { return forms().formTile(v, a, label); }
    Result withOnline(PanelAction a, UUID id, java.util.function.Function<Player, Result> then) { return forms().withOnline(a, id, then); }
    Result moveAway(PanelAction a, UUID id, BiFunction<Player, Player, ActionResult> action) { return forms().moveAway(a, id, action); }

    // ---- the small form and the bottom bar

    private Ui.Button[] footer(PanelContext ctx, ControlState.View v, OfflinePlayer off, String name, ActionPreview preview) {
        Lang lang = plugin.lang();
        boolean open = v.form != null && preview != null;
        UUID id = off.getUniqueId();
        Ui.Button copy = Ui.button("copy").label(lang.ref("player.copy")).disabled(!open).onClick(a -> {
            ControlState.View view = plugin.state().of(a.player().getUniqueId());
            ActionPreview p = plugin.playerActions().formPreview(a.player(), view, Bukkit.getOfflinePlayer(id), name);
            if (p == null) return Result.error(lang.plain(a.player(), "player.refused.no-form"));
            plugin.core().admin().actions().copyAsCommand(a.player(), p);
            return Result.ok(lang.plain(a.player(), "footer.copied"));
        });
        Ui.Button cancel = Ui.button("cancel").label(lang.ref("player.cancel")).disabled(v.form == null).onClick(a -> {
            plugin.state().of(a.player().getUniqueId()).form = null;
            a.refresh();
            return Result.ok();
        });
        PlayerAction formAction = PlayerAction.ofForm(v.form);
        Object runLabel = open ? ctx.text(formAction.texts() + "run." + v.form, "player", name) : lang.ref("player.run-none");
        Ui.Button run = Ui.button("run").label(runLabel).primary().disabled(!open).onClick(a -> {
            ControlState.View view = plugin.state().of(a.player().getUniqueId());
            OfflinePlayer t = Bukkit.getOfflinePlayer(id);
            ActionPreview p = plugin.playerActions().formPreview(a.player(), view, t, name);
            if (PlayerAction.ofForm(view.form) == PlayerAction.ADVANCEMENTS && p != null) {
                boolean grant = !"none".equals(view.grant);
                return confirmed(a, p, (pl, ok) -> {
                    Player target = online(id);
                    return target == null ? ActionResult.failed(plugin.lang().plain(pl, "player.refused.offline", "player", name))
                            : plugin.playerActions().advancements(pl, target, grant, ok);
                });
            }
            return confirmed(a, p, (pl, ok) -> plugin.playerActions().runForm(pl, plugin.state().of(pl.getUniqueId()), Bukkit.getOfflinePlayer(id), name, ok));
        });
        return new Ui.Button[]{copy, cancel, run};
    }

    /**
     * The newest log line about this player for the bottom bar: {note "Last: /gamemode survival Alex", status
     * "ok, 18:02 by Admin1", its colour}, or the "nothing yet" note without a status.
     */
    String[] last(PanelContext ctx, String name) {
        try {
            for (ActionLogEntry e : plugin.core().admin().actions().log(plugin.owner()).recent(50)) {
                if (!e.target().equalsIgnoreCase(name)) continue;
                return lastOf(ctx, e);
            }
        } catch (RuntimeException none) { /* below */ }
        return new String[]{ctx.text("player.last-none"), "", "muted"};
    }

    /** One log entry as {note, status, colour} for {@link Look#footer}. */
    static String[] lastOf(PanelContext ctx, ActionLogEntry e) {
        String status = ctx.text("items.last-status", "result", e.result(), "time", CLOCK.format(e.time()), "actor", e.actorName());
        return new String[]{ctx.text("items.last-note", "command", e.command().isEmpty() ? e.action() : e.command()), status,
                e.result().toLowerCase(Locale.ROOT).startsWith("ok") ? "ok" : "danger"};
    }
}
