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
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.BiFunction;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;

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
    static final String PANEL = "player";
    static final String ARG_APPLIED = "control.player-arg";
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ROOT).withZone(ZoneId.systemDefault());
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT).withZone(ZoneId.systemDefault());
    static final List<GameMode> MODES = List.of(GameMode.SURVIVAL, GameMode.CREATIVE, GameMode.ADVENTURE, GameMode.SPECTATOR);

    /** How the page finds an online player by id (a seam: server checks without a game client put a stand-in here). */
    static volatile java.util.function.Function<UUID, Player> lookup = Bukkit::getPlayer;

    static Player online(UUID id) { return id == null ? null : lookup.apply(id); }

    private final FullMode plugin;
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
        } catch (RuntimeException | LinkageError failure) { plugin.owner().getLogger().fine("Player menu entry not registered: " + failure); }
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

    private boolean shown(Player p, PlayerAction a, boolean online) { return (online || !a.online) && (!plugin.hideDenied() || may(p, a)); }

    private Result answer(PanelAction a, ActionResult r) {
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
        info(ctx, left, v, off, online, name);
        Ui.Box right = Ui.col().gap(1).grow(3);
        if (v.notice != null) right.child(Ui.text(v.notice).style(Ui.TextStyle.WARN).id("notice"));
        groups(ctx, right, v, off, online, name);
        ActionPreview preview = on || PlayerAction.BAN.form.equals(v.form) ? plugin.playerActions().formPreview(viewer, v, off, name) : null;
        PlayerAction formAction = PlayerAction.ofForm(v.form);
        if (formAction != null && (preview != null || (on && formAction.items()))) right.child(form(ctx, v, off, online, name, preview));
        else if (formAction != null && on && formAction.entries()) right.child(entryForm(ctx, v, online, name));

        String subtitle = on ? ctx.text("player.subtitle-online", "player", name, "minutes", minutesOnline(id), "world", online.getWorld().getName(), "ping", ping(online))
                : ctx.text("player.subtitle-offline", "player", name, "seen", seen(off));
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

    private void info(PanelContext ctx, Ui.Box card, ControlState.View v, OfflinePlayer off, Player online, String name) {
        Lang lang = plugin.lang();
        boolean on = online != null && online.isOnline();
        card.child(Ui.row().justify(Ui.Justify.CENTER).child(Look.face(off.getUniqueId(), name, 40)));
        card.child(Ui.row().justify(Ui.Justify.CENTER).child(Ui.heading(name).level(2)));
        String state = (on ? ctx.text("mode." + PlayerActions.mode(online.getGameMode())) : ctx.text("player.offline")) + "  |  "
                + ctx.text(off.isOp() ? "player.op" : "player.not-op");
        card.child(Ui.row().justify(Ui.Justify.CENTER).child(Look.small(Ui.text(state).style(Ui.TextStyle.MUTED).nowrap())));
        Ui.Kv kv = Look.valuesRight(Ui.kv());
        if (on) {
            kv.row(lang.ref("player.health"), WorldActions.fmt(Math.ceil(online.getHealth())) + " / " + WorldActions.fmt(Math.round(maxHealth(online))))
                    .row(lang.ref("player.food"), online.getFoodLevel() + " / 20")
                    .row(lang.ref("player.level"), ctx.text("player.level-value", "level", online.getLevel(), "percent", Math.round(online.getExp() * 100)))
                    .row(lang.ref("player.position"), PlayerActions.at(online.getLocation()))
                    .row(lang.ref("player.world"), online.getWorld().getName());
            Location spawn = PlayerActions.respawn(online);
            kv.row(lang.ref("player.spawn"), spawn == null ? ctx.text("player.spawn-world")
                    : PlayerActions.at(spawn) + (spawn.getWorld() != null && !spawn.getWorld().equals(online.getWorld()) ? " " + spawn.getWorld().getName() : ""));
            kv.row(lang.ref("player.first"), first(online));
            kv.row(lang.ref("player.effects"), effects(ctx, online));
        } else {
            kv.row(lang.ref("player.last-seen"), seen(off)).row(lang.ref("player.first"), first(off))
                    .row(lang.ref("player.banned"), plugin.playerActions().banState(ctx.player(), off))
                    .row(lang.ref("player.whitelisted"), ctx.text(off.isWhitelisted() ? "value.is-on" : "value.is-off"));
        }
        card.child(kv);
        // the two 0.4.0 forms that have no place in the mock-up's tile groups sit in the card: attributes belong to the
        // values above, summon is "at me" or "at this player"
        List<Ui.Element<?>> more = new ArrayList<>();
        Player viewer = ctx.player();
        if (on && shown(viewer, PlayerAction.ATTRIBUTE, true)) more.add(formTile(v, PlayerAction.ATTRIBUTE, lang.ref("items.attributes")).grow(1));
        if (on && shown(viewer, PlayerAction.SUMMON, true) && Look.picker(CorePicks.Kind.ENTITY)) more.add(formTile(v, PlayerAction.SUMMON, lang.ref("items.summon")).grow(1));
        if (!more.isEmpty()) card.child(Ui.row().gap(4).children(more.toArray(Ui.Element[]::new)));
        if (viewer.hasPermission(InventoryCopies.NODE) && (on || plugin.inventoryCopies().load(off.getUniqueId()) != null)) {
            UUID target = off.getUniqueId();
            card.child(Ui.button("inventory").label(lang.ref("player.inventory")).onClick(a -> {
                a.closeAndThen(q -> plugin.inventoryCopies().open(q, target, name, false));
                return Result.ok();
            }));
        }
        card.child(Ui.button("other").label(lang.ref("player.other")).onClick(a -> { pick(a.player(), a, true); return Result.ok(); }));
        card.child(Look.small(Ui.text(ctx.text("player.other-hint")).style(Ui.TextStyle.MUTED)));
    }

    @SuppressWarnings("deprecation")
    static double maxHealth(Player p) {
        try { return p.getMaxHealth(); } catch (RuntimeException | LinkageError none) { return 20; }
    }

    private String first(OfflinePlayer off) {
        long first = off.getFirstPlayed();
        return first <= 0 ? "-" : DAY.format(Instant.ofEpochMilli(first));
    }

    private String seen(OfflinePlayer off) {
        long last = 0;
        try { last = plugin.core().data().knownPlayers().get(off.getUniqueId()).map(k -> k.lastSeen()).orElse(0L); } catch (RuntimeException | LinkageError none) { /* below */ }
        if (last <= 0) last = off.getLastPlayed();
        return last <= 0 ? "-" : DAY.format(Instant.ofEpochMilli(last)) + " " + CLOCK.format(Instant.ofEpochMilli(last));
    }

    /** Minutes since the join Core saw (its known-player store keeps the last join of an online player). */
    private long minutesOnline(UUID id) {
        try {
            long since = plugin.core().data().knownPlayers().get(id).map(k -> k.lastSeen()).orElse(0L);
            return since <= 0 ? 0 : Math.max(0, (System.currentTimeMillis() - since) / 60_000);
        } catch (RuntimeException | LinkageError none) { return 0; }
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

    private Ui.Button tile(String id, Object label) { return Ui.button(id).label(label); }

    /** A group title: gold text on the screen layout (as in the mock-up; a heading is taller), a heading elsewhere. */
    private Ui.Element<?> group(PanelContext ctx, String key) { return Look.group(plugin.lang().ref(key), ctx.text(key)); }

    private void groups(PanelContext ctx, Ui.Box right, ControlState.View v, OfflinePlayer off, Player online, String name) {
        Lang lang = plugin.lang();
        Player viewer = ctx.player();
        boolean on = online != null && online.isOnline();
        UUID id = off.getUniqueId();

        if (on && shown(viewer, PlayerAction.GAMEMODE, true)) {
            Ui.Grid g = Ui.grid(4).gap(4);
            for (GameMode m : MODES) {
                Ui.Button b = tile("gm-" + PlayerActions.mode(m), lang.ref("mode." + PlayerActions.mode(m)));
                if (online.getGameMode() == m) Look.chosen(b);
                g.child(b.onClick(a -> {
                    Player t = PlayerMenu.online(id);
                    return t == null ? answer(a, ActionResult.failed(lang.plain(a.player(), "player.refused.offline", "player", name)))
                            : answer(a, plugin.playerActions().gameMode(a.player(), t, m));
                }));
            }
            right.child(group(ctx, "player.group-mode")).child(g);
        }

        List<Ui.Element<?>> move = new ArrayList<>();
        if (on && shown(viewer, PlayerAction.GOTO, true))
            move.add(tile("goto", ctx.text("player.goto", "player", name)).onClick(a -> moveAway(a, id, (p, t) -> plugin.playerActions().goTo(p, t))));
        if (on && shown(viewer, PlayerAction.BRING, true))
            move.add(tile("bring", lang.ref("player.bring")).disabled(viewer.getUniqueId().equals(id))
                    .onClick(a -> withOnline(a, id, t -> answer(a, plugin.playerActions().bring(a.player(), t)))));
        if (v.spectateOrigin != null && shown(viewer, PlayerAction.SPECTATE, true))
            move.add(tile("spectate", lang.ref("player.finish-spectating")).onClick(a -> answer(a, plugin.playerActions().finishSpectating(a.player()))));
        else if (on && shown(viewer, PlayerAction.SPECTATE, true))
            move.add(tile("spectate", lang.ref("player.spectate")).disabled(viewer.getUniqueId().equals(id))
                    .onClick(a -> moveAway(a, id, (p, t) -> plugin.playerActions().spectate(p, t))));
        if (on && shown(viewer, PlayerAction.SPAWNPOINT, true)) move.add(formTile(v, PlayerAction.SPAWNPOINT, lang.ref("player.set-spawn")));
        if (on && shown(viewer, PlayerAction.TP_SPOT, true)) move.add(formTile(v, PlayerAction.TP_SPOT, lang.ref("entries.spot")));
        if (on && shown(viewer, PlayerAction.TP_SPAWN, true))
            move.add(tile("tp-spawn", lang.ref("entries.tp-spawn")).onClick(a -> withOnline(a, id, t -> answer(a, plugin.moveActions().toSpawn(a.player(), t)))));
        if (on && shown(viewer, PlayerAction.SPREAD, true)) move.add(formTile(v, PlayerAction.SPREAD, lang.ref("entries.spread")));
        if (!move.isEmpty()) right.child(group(ctx, "player.group-move")).child(Ui.grid(4).gap(4).children(move.toArray(Ui.Element[]::new)));

        List<Ui.Element<?>> items = new ArrayList<>();
        if (on && shown(viewer, PlayerAction.GIVE, true) && Look.picker(CorePicks.Kind.ITEM)) items.add(formTile(v, PlayerAction.GIVE, lang.ref("items.give")));
        if (on && shown(viewer, PlayerAction.EFFECT, true)) items.add(formTile(v, PlayerAction.EFFECT, lang.ref("items.effects")));
        if (on && shown(viewer, PlayerAction.ENCHANT, true)) items.add(formTile(v, PlayerAction.ENCHANT, lang.ref("items.enchant")));
        if (on && shown(viewer, PlayerAction.XP, true)) items.add(formTile(v, PlayerAction.XP, lang.ref("player.xp")));
        if (on && id.equals(v.recipeTarget) && shown(viewer, PlayerAction.RECIPES, true))
            items.add(tile("restore-recipes", lang.ref("player.restore-recipes")).onClick(a -> withOnline(a, id, t -> answer(a, plugin.playerActions().restoreRecipes(a.player(), t)))));
        if (on && shown(viewer, PlayerAction.RECIPES, true)) items.add(formTile(v, PlayerAction.RECIPES, lang.ref("player.recipes")));
        if (on && shown(viewer, PlayerAction.ADVANCEMENTS, true)) items.add(formTile(v, PlayerAction.ADVANCEMENTS, lang.ref("player.advancements")));
        if (on && shown(viewer, PlayerAction.CLEAR, true)) items.add(formTile(v, PlayerAction.CLEAR, lang.ref("player.clear")));
        if (on && shown(viewer, PlayerAction.KILL, true)) items.add(formTile(v, PlayerAction.KILL, lang.ref("player.kill")));
        if (!items.isEmpty()) right.child(group(ctx, "player.group-items")).child(Ui.grid(4).gap(4).children(items.toArray(Ui.Element[]::new)));

        List<Ui.Element<?>> mod = new ArrayList<>();
        if (on && shown(viewer, PlayerAction.KICK, true)) mod.add(formTile(v, PlayerAction.KICK, lang.ref("player.kick")).disabled(viewer.getUniqueId().equals(id)));
        boolean banned = off.isBanned();
        if (!banned && shown(viewer, PlayerAction.BAN, on)) mod.add(formTile(v, PlayerAction.BAN, lang.ref("player.ban")).disabled(viewer.getUniqueId().equals(id)));
        if (banned && shown(viewer, PlayerAction.UNBAN, on))
            mod.add(tile("unban", lang.ref("player.unban")).onClick(a -> answer(a, plugin.playerActions().unban(a.player(), Bukkit.getOfflinePlayer(id), name))));
        if (shown(viewer, PlayerAction.WHITELIST, on)) {
            boolean listed = off.isWhitelisted();
            mod.add(tile("whitelist", lang.ref(listed ? "player.whitelist-on" : "player.whitelist-off"))
                    .onClick(a -> answer(a, plugin.playerActions().whitelist(a.player(), Bukkit.getOfflinePlayer(id), name, !Bukkit.getOfflinePlayer(id).isWhitelisted()))));
        }
        if (on && shown(viewer, PlayerAction.TRANSFER, true) && plugin.moveForms().transferAvailable())
            mod.add(formTile(v, PlayerAction.TRANSFER, lang.ref("entries.transfer")));
        if (plugin.chatMute(viewer))
            mod.add(tile("mute", lang.ref("player.mute")).tooltip(lang.ref("player.mute-hint"))
                    .onClick(a -> { a.closeAndThen(p -> p.performCommand("mute")); return Result.ok(); }));
        if (!mod.isEmpty()) right.child(group(ctx, "player.group-moderation")).child(Ui.grid(4).gap(4).children(mod.toArray(Ui.Element[]::new)));

        right.child(Look.small(Ui.text(ctx.text(on ? "player.note" : "player.offline-note", "player", name)).style(Ui.TextStyle.MUTED).maxLines(2)));
        if (move.isEmpty() && items.isEmpty() && mod.isEmpty() && !(on && shown(viewer, PlayerAction.GAMEMODE, true)))
            right.child(Ui.text(ctx.text("menu.nothing")).style(Ui.TextStyle.MUTED));
    }

    /** A tile that opens its form; danger tiles are red, the open one is highlighted. */
    private Ui.Button formTile(ControlState.View v, PlayerAction a, Object label) {
        Ui.Button b = tile("tile-" + a.form, label);
        // as in the mock-up: danger tiles stay red-outlined also while their form is open; the open one of the others is gold
        if (a.danger) Look.danger(b); else if (a.form.equals(v.form)) Look.chosen(b);
        return b.onClick(x -> {
            ControlState.View view = plugin.state().of(x.player().getUniqueId());
            view.form = a.form.equals(view.form) ? null : a.form;
            view.notice = null;
            x.refresh();
            return Result.ok();
        });
    }

    private Result withOnline(PanelAction a, UUID id, java.util.function.Function<Player, Result> then) {
        Player t = PlayerMenu.online(id);
        if (t == null || !t.isOnline()) return answer(a, ActionResult.failed(plugin.lang().plain(a.player(), "player.refused.offline", "player", plugin.state().of(a.player().getUniqueId()).targetName)));
        return then.apply(t);
    }

    /** Go to and Spectate move the admin away: the screen closes first; the result goes to chat. */
    private Result moveAway(PanelAction a, UUID id, BiFunction<Player, Player, ActionResult> action) {
        return withOnline(a, id, t -> {
            a.closeAndThen(p -> {
                Player target = PlayerMenu.online(id);
                ActionResult r = target == null ? ActionResult.failed(plugin.lang().plain(p, "player.refused.offline", "player", plugin.state().of(p.getUniqueId()).targetName))
                        : action.apply(p, target);
                if (!r.isOk()) {
                    p.sendMessage(LogLines.clean(r.message().isEmpty() ? plugin.lang().plain(p, "result." + r.code()) : r.message()));
                    reopen(p);
                } else plugin.lang().send(p, "player.moved", "player", plugin.state().of(p.getUniqueId()).targetName);
            });
            return Result.ok();
        });
    }

    // ---- the small form and the bottom bar

    private Ui.Element<?> form(PanelContext ctx, ControlState.View v, OfflinePlayer off, Player online, String name, ActionPreview preview) {
        Lang lang = plugin.lang();
        PlayerAction a = PlayerAction.ofForm(v.form);
        Ui.Section s = Look.framed(Ui.section(ctx.text(a.texts() + "form." + v.form, "player", name)).variant(a.danger ? Ui.Variant.ERROR : Ui.Variant.CARD));
        s.id("form");
        if (a.items()) {
            new ItemForms(plugin).fill(ctx, s, a, v, online, name);
            if (preview == null) return s;
        }
        if (a.entries()) plugin.moveForms().fill(ctx, s, a, v, online, name);
        switch (a) {
            case BAN -> {
                Ui.Select d = Look.inlineChips(Ui.select("ban-duration", lang.ref("player.duration")));
                for (String k : PlayerActions.DURATIONS) d.option(k, lang.ref(PlayerActions.durationKey(k)));
                d.value(v.banDuration).onChange((x, value) -> {
                    if (!PlayerActions.DURATIONS.contains(value)) return Result.error("?");
                    plugin.state().of(x.player().getUniqueId()).banDuration = value;
                    x.refresh();
                    return Result.ok();
                });
                s.child(Ui.row().gap(8).children(Look.inline(reason("ban-reason", v.banReason, true)).grow(2), d.grow(3)));
            }
            case KICK -> s.child(Look.inline(reason("kick-reason", v.kickReason, false)));
            case XP -> {
                int level = v.xpLevels < 0 && online != null ? online.getLevel() : Math.max(0, v.xpLevels);
                s.child(Ui.number("xp-levels", lang.ref("player.levels")).range(0, PlayerActions.MAX_LEVEL, 1).value(Math.min(level, PlayerActions.MAX_LEVEL))
                        .onChange((x, value) -> { plugin.state().of(x.player().getUniqueId()).xpLevels = (int) Math.round(value); x.refresh(); return Result.ok(); }));
            }
            case RECIPES, ADVANCEMENTS -> {
                Ui.Select g = Look.inlineChips(Ui.select("grant", lang.ref("player.grant")));
                g.option("all", lang.ref("player.grant-all")).option("none", lang.ref("player.grant-none"));
                g.value("none".equals(v.grant) ? "none" : "all").onChange((x, value) -> {
                    plugin.state().of(x.player().getUniqueId()).grant = "none".equals(value) ? "none" : "all";
                    x.refresh();
                    return Result.ok();
                });
                s.child(g);
            }
            case CLEAR -> s.child(Ui.text(ctx.text("player.clear-count", "player", name, "count", PlayerActions.items(online))));
            case KILL -> s.child(Ui.text(ctx.text("player.kill-text", "player", name)));
            case SPAWNPOINT -> s.child(Ui.text(ctx.text("player.spawn-text", "position", PlayerActions.at(ctx.player().getLocation()), "world", ctx.player().getWorld().getName())));
            default -> { }
        }
        s.child(Look.captioned(ctx.text("items.runs"), preview.apiCall()));
        String command = preview.command() == null ? "-" : preview.command();
        s.child(Look.small(Ui.text(ctx.text("player.copy-line", "command", command, "note", preview.commandNote().isEmpty() ? "" : "(" + preview.commandNote() + ")"))
                .style(Ui.TextStyle.MUTED).maxLines(2)));
        return s;
    }

    /** A 0.5.0 form whose fields do not make a run yet (a spot that is not three numbers): the fields only, so they can be fixed. */
    private Ui.Element<?> entryForm(PanelContext ctx, ControlState.View v, Player online, String name) {
        PlayerAction a = PlayerAction.ofForm(v.form);
        Ui.Section s = Look.framed(Ui.section(ctx.text(a.texts() + "form." + v.form, "player", name)).variant(a.danger ? Ui.Variant.ERROR : Ui.Variant.CARD));
        s.id("form");
        plugin.moveForms().fill(ctx, s, a, v, online, name);
        return s;
    }

    private Ui.Input reason(String id, String value, boolean ban) {
        return Ui.input(id, plugin.lang().ref("player.reason")).value(value).maxLength(100).placeholder(plugin.lang().ref("player.reason-hint"))
                .onChange((x, typed) -> {
                    ControlState.View view = plugin.state().of(x.player().getUniqueId());
                    String clean = LogLines.clean(typed == null ? "" : typed).trim();
                    if (ban) view.banReason = clean; else view.kickReason = clean;
                    x.refresh();
                    return Result.ok();
                });
    }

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
