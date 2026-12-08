package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.actions.ActionPreview;
import Vystorm.vystorm_core.actions.ActionResult;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiFunction;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

/**
 * The chest versions of the home page and the player page, for spectators, players without the resource pack and
 * servers with screens off. Same entries and the same {@link PlayerActions}; a click acts at once. Danger actions ask
 * once more on the server: clear and kill by a second click within 10 s, kick and ban by Core's reason prompt and
 * confirm dialog; only that second step runs them with {@code confirmed}.
 */
final class PlayerChest {
    private PlayerChest() {}

    private static String t(FullMode plugin, Player p, String key, Object... args) { return plugin.lang().plain(p, key, args); }

    private static boolean may(FullMode plugin, Player p, PlayerAction a) {
        return !plugin.hideDenied() || plugin.core().admin().actions().missing(p, a.nodes) == null;
    }

    // ---- home

    static void home(FullMode plugin, Player p) {
        if (!plugin.mayOpen(p)) { plugin.lang().send(p, "no-permission"); return; }
        ControlChest c = ControlChest.create(plugin, p, 6, "chest.home-title");
        c.put(4, Material.COMMAND_BLOCK, t(plugin, p, "admin.title"), List.of(t(plugin, p, "home.note")), null);
        if (plugin.mayWorld(p)) c.put(10, Material.GRASS_BLOCK, t(plugin, p, "home.world"), List.of(t(plugin, p, "home.world-desc")), (v, click) -> ControlChest.home(plugin, v));
        if (plugin.mayPlayers(p))
            c.put(12, Material.PLAYER_HEAD, t(plugin, p, "home.players"), List.of(t(plugin, p, "home.players-desc", "online", Bukkit.getOnlinePlayers().size())),
                    (v, click) -> { plugin.state().of(v.getUniqueId()).nextForm = null; v.closeInventory(); plugin.playerMenu().pick(v, null, false); });
        if (plugin.mayServer(p))
            c.put(14, Material.COMPARATOR, t(plugin, p, "home.server"), List.of(t(plugin, p, "home.server-desc")), (v, click) -> ServerChest.home(plugin, v));
        c.put(16, Material.COMPASS, t(plugin, p, "home.search"), List.of(t(plugin, p, "chest.search-hint")), (v, click) -> {
            v.closeInventory();
            plugin.core().dialogs().prompt(plugin.owner(), v, plugin.lang().ref("home.search"), plugin.lang().ref("home.search-hint"), plugin.state().of(v.getUniqueId()).homeSearch,
                    typed -> { plugin.state().of(v.getUniqueId()).homeSearch = typed == null ? "" : typed.trim(); search(plugin, v); }, () -> home(plugin, v), Player::isOnline);
        });
        int slot = 27;
        for (Catalog.Used u : plugin.recent(p)) {
            Catalog.Entry e = Catalog.byId(u.id());
            if (e == null || !plugin.home().allowed(p, e) || slot > 36) continue;
            c.put(slot++, Material.PAPER, plugin.home().label(p, e), List.of(t(plugin, p, "home.recent") + ": " + (u.name().isEmpty() ? "-" : u.name())),
                    (v, click) -> { v.closeInventory(); plugin.home().go(v, e, u, null); });
        }
        if (slot == 27) c.put(27, Material.GRAY_DYE, t(plugin, p, "home.recent"), List.of(t(plugin, p, "home.no-recent")), null);
        slot = 45;
        for (Catalog.Used u : plugin.favouriteActions(p)) {
            Catalog.Entry e = Catalog.byId(u.id());
            if (e == null || !plugin.home().allowed(p, e) || slot > 53) continue;
            c.put(slot++, Material.NETHER_STAR, plugin.home().label(p, e), List.of(t(plugin, p, "home.favourites")), (v, click) -> { v.closeInventory(); plugin.home().go(v, e, null, null); });
        }
        c.show(p);
    }

    /** Results of the home search (typed in Core's prompt); click opens, shift-click stars or unstars. */
    static void search(FullMode plugin, Player p) {
        String q = plugin.state().of(p.getUniqueId()).homeSearch;
        ControlChest c = ControlChest.create(plugin, p, 6, "chest.search-title", "query", q.isEmpty() ? "-" : q);
        List<Catalog.Entry> results = plugin.home().results(p, q);
        List<Catalog.Used> favs = plugin.favouriteActions(p);
        for (int i = 0; i < Math.min(45, results.size()); i++) {
            Catalog.Entry e = results.get(i);
            c.put(i, Catalog.has(favs, e.id()) ? Material.NETHER_STAR : Material.PAPER, plugin.home().label(p, e),
                    List.of("/" + e.words().getFirst(), t(plugin, p, "chest.search-click")), (v, click) -> {
                        if (click.isShiftClick()) { plugin.toggleFavouriteAction(v, e.id()); search(plugin, v); return; }
                        v.closeInventory();
                        plugin.home().go(v, e, null, null);
                    });
        }
        if (results.isEmpty()) c.put(22, Material.BARRIER, t(plugin, p, "home.none"), List.of(), null);
        c.put(45, Material.ARROW, t(plugin, p, "chest.back"), List.of(), (v, click) -> home(plugin, v));
        c.show(p);
    }

    // ---- player page

    static void player(FullMode plugin, Player p) {
        ControlState.View v = plugin.state().of(p.getUniqueId());
        if (!plugin.mayPlayers(p)) { plugin.lang().send(p, "no-permission"); return; }
        if (v.target == null) { plugin.playerMenu().pick(p, null, false); return; }
        UUID id = v.target;
        OfflinePlayer off = Bukkit.getOfflinePlayer(id);
        Player online = PlayerMenu.online(id);
        boolean on = online != null && online.isOnline();
        String name = on ? online.getName() : v.targetName;
        v.form = null;   // the chest has no forms: every tile acts at once or asks once more
        PlayerActions actions = plugin.playerActions();
        ControlChest c = ControlChest.create(plugin, p, 6, "chest.player-title", "player", name);
        Runnable again = () -> player(plugin, p);

        List<String> info = new ArrayList<>();
        if (on) {
            info.add(t(plugin, p, "player.health") + ": " + WorldActions.fmt(Math.ceil(online.getHealth())) + " / " + WorldActions.fmt(Math.round(PlayerMenu.maxHealth(online))));
            info.add(t(plugin, p, "player.food") + ": " + online.getFoodLevel() + " / 20");
            info.add(t(plugin, p, "player.level") + ": " + online.getLevel());
            info.add(t(plugin, p, "player.position") + ": " + PlayerActions.at(online.getLocation()) + " " + online.getWorld().getName());
            Location spawn = PlayerActions.respawn(online);
            info.add(t(plugin, p, "player.spawn") + ": " + (spawn == null ? t(plugin, p, "player.spawn-world") : PlayerActions.at(spawn)));
            info.add(t(plugin, p, "mode." + PlayerActions.mode(online.getGameMode())) + "  |  " + t(plugin, p, off.isOp() ? "player.op" : "player.not-op"));
        } else {
            info.add(t(plugin, p, "player.offline"));
            info.add(t(plugin, p, "player.banned") + ": " + actions.banState(p, off));
        }
        c.put(0, Material.PLAYER_HEAD, name, info, null);
        c.put(9, Material.SPYGLASS, t(plugin, p, "player.other"), List.of(t(plugin, p, "player.other-hint")), (x, click) -> { x.closeInventory(); plugin.playerMenu().pick(x, null, true); });

        if (on && may(plugin, p, PlayerAction.GAMEMODE)) {
            int slot = 2;
            for (GameMode m : PlayerMenu.MODES) {
                c.put(slot++, online.getGameMode() == m ? Material.LIME_DYE : Material.GRAY_DYE, t(plugin, p, "player.group-mode") + ": " + t(plugin, p, "mode." + PlayerActions.mode(m)),
                        List.of("/gamemode " + PlayerActions.mode(m) + " " + name), (x, click) -> withOnline(plugin, x, id, tg -> actions.gameMode(x, tg, m), again));
            }
        }
        if (on && may(plugin, p, PlayerAction.GOTO))
            c.put(11, Material.ENDER_PEARL, t(plugin, p, "player.goto", "player", name), List.of(), (x, click) -> { x.closeInventory(); withOnline(plugin, x, id, tg -> actions.goTo(x, tg), () -> { }); });
        if (on && may(plugin, p, PlayerAction.BRING))
            c.put(12, Material.LEAD, t(plugin, p, "player.bring"), List.of(), (x, click) -> withOnline(plugin, x, id, tg -> actions.bring(x, tg), again));
        if (plugin.state().of(p.getUniqueId()).spectateOrigin != null && may(plugin, p, PlayerAction.SPECTATE))
            c.put(13, Material.ENDER_EYE, t(plugin, p, "player.finish-spectating"), List.of(), (x, click) -> c.after(x, actions.finishSpectating(x), again));
        else if (on && may(plugin, p, PlayerAction.SPECTATE))
            c.put(13, Material.ENDER_EYE, t(plugin, p, "player.spectate"), List.of(), (x, click) -> { x.closeInventory(); withOnline(plugin, x, id, tg -> actions.spectate(x, tg), () -> { }); });
        if (on && may(plugin, p, PlayerAction.SPAWNPOINT))
            c.put(14, Material.RED_BED, t(plugin, p, "player.set-spawn"), List.of(t(plugin, p, "player.spawn-text", "position", PlayerActions.at(p.getLocation()), "world", p.getWorld().getName())),
                    (x, click) -> withOnline(plugin, x, id, tg -> actions.spawnPoint(x, tg), again));

        if (on && may(plugin, p, PlayerAction.GIVE) && Look.picker(CorePicks.Kind.ITEM))
            c.put(15, Material.CHEST, t(plugin, p, "items.give"), List.of(t(plugin, p, "items.chest.give")),
                    (x, click) -> { x.closeInventory(); pickThen(plugin, x, CorePicks.Kind.ITEM, name, null, id); });
        if (on && may(plugin, p, PlayerAction.SUMMON) && Look.picker(CorePicks.Kind.ENTITY))
            c.put(16, Material.EGG, t(plugin, p, "items.summon"), List.of(t(plugin, p, "items.chest.summon")),
                    (x, click) -> { x.closeInventory(); pickThen(plugin, x, CorePicks.Kind.ENTITY, name, null, id); });
        if (on && may(plugin, p, PlayerAction.ATTRIBUTE))
            c.put(19, Material.GOLDEN_APPLE, t(plugin, p, "items.attributes"), List.of(), (x, click) -> items(plugin, x, "attributes"));
        if (on && may(plugin, p, PlayerAction.EFFECT))
            c.put(25, Material.POTION, t(plugin, p, "items.effects"), List.of(t(plugin, p, "player.effects") + ": " + online.getActivePotionEffects().size()),
                    (x, click) -> items(plugin, x, "effects"));
        if (on && may(plugin, p, PlayerAction.ENCHANT))
            c.put(26, Material.ENCHANTED_BOOK, t(plugin, p, "items.enchant"), List.of(), (x, click) -> items(plugin, x, "enchant"));
        if (on && may(plugin, p, PlayerAction.XP))
            c.put(20, Material.EXPERIENCE_BOTTLE, t(plugin, p, "player.xp") + " " + online.getLevel(), List.of(t(plugin, p, "chest.rule-number")),
                    (x, click) -> withOnline(plugin, x, id, tg -> actions.xp(x, tg, Math.clamp(tg.getLevel() + (click.isRightClick() ? -1 : 1) * (click.isShiftClick() ? 10 : 1), 0, PlayerActions.MAX_LEVEL)), again));
        if (on && may(plugin, p, PlayerAction.RECIPES))
            c.put(21, Material.KNOWLEDGE_BOOK, t(plugin, p, "player.recipes"), List.of(t(plugin, p, "chest.all-none"), actions.recipesPreview(p, online, false).text()),
                    (x, click) -> {
                        if (click.isRightClick()) confirm(plugin, x, actions.recipesPreview(x, online, false).text(),
                                (pl, ok) -> withTarget(plugin, pl, id, tg -> actions.recipes(pl, tg, false, ok)));
                        else withOnline(plugin, x, id, tg -> actions.recipes(x, tg, true, false), again);
                    });
        if (on && id.equals(plugin.state().of(p.getUniqueId()).recipeTarget) && may(plugin, p, PlayerAction.RECIPES))
            c.put(50, Material.BOOK, t(plugin, p, "player.restore-recipes"), List.of(),
                    (x, click) -> withOnline(plugin, x, id, tg -> actions.restoreRecipes(x, tg), again));
        if (on && may(plugin, p, PlayerAction.ADVANCEMENTS))
            c.put(22, Material.WRITABLE_BOOK, t(plugin, p, "player.advancements"), List.of(t(plugin, p, "chest.all-none")),
                    (x, click) -> {
                        if (click.isRightClick()) confirm(plugin, x, actions.advancementsPreview(x, online, false).text(),
                                (pl, ok) -> withTarget(plugin, pl, id, tg -> actions.advancements(pl, tg, false, ok)));
                        else withOnline(plugin, x, id, tg -> actions.advancements(x, tg, true, false), again);
                    });
        if (on && may(plugin, p, PlayerAction.CLEAR))
            c.put(23, Material.LAVA_BUCKET, t(plugin, p, "player.clear"), List.of(t(plugin, p, "player.clear-count", "player", name, "count", PlayerActions.items(online)), t(plugin, p, "chest.twice")),
                    (x, click) -> twice(plugin, x, "clear:" + id, id, (pl, ok) -> withTarget(plugin, pl, id, tg -> actions.clear(pl, tg, ok)), again));
        if (on && may(plugin, p, PlayerAction.KILL))
            c.put(24, Material.SKELETON_SKULL, t(plugin, p, "player.kill"), List.of(t(plugin, p, "chest.twice")),
                    (x, click) -> twice(plugin, x, "kill:" + id, id, (pl, ok) -> withTarget(plugin, pl, id, tg -> actions.kill(pl, tg, ok)), again));

        if (on && may(plugin, p, PlayerAction.KICK) && !p.getUniqueId().equals(id))
            c.put(29, Material.IRON_DOOR, t(plugin, p, "player.kick"), List.of(t(plugin, p, "chest.reason-prompt")), (x, click) -> {
                x.closeInventory();
                plugin.core().dialogs().prompt(plugin.owner(), x, plugin.lang().ref("player.kick"), plugin.lang().ref("player.reason"), "", reason -> {
                    Player tg = PlayerMenu.online(id);
                    if (tg == null) { x.sendMessage(t(plugin, x, "player.refused.offline", "player", name)); return; }
                    ActionPreview pv = actions.kickPreview(x, tg, reason);
                    confirm(plugin, x, pv.text(), (pl, ok) -> withTarget(plugin, pl, id, t2 -> actions.kick(pl, t2, reason, ok)));
                }, () -> player(plugin, x), Player::isOnline);
            });
        boolean banned = off.isBanned();
        if (!banned && may(plugin, p, PlayerAction.BAN) && !p.getUniqueId().equals(id)) {
            c.put(30, Material.BARRIER, t(plugin, p, "player.ban"), List.of(t(plugin, p, "player.duration") + ": " + t(plugin, p, PlayerActions.durationKey(v.banDuration)), t(plugin, p, "chest.reason-prompt")), (x, click) -> {
                x.closeInventory();
                plugin.core().dialogs().prompt(plugin.owner(), x, plugin.lang().ref("player.ban"), plugin.lang().ref("player.reason"), "", reason -> {
                    String duration = plugin.state().of(x.getUniqueId()).banDuration;
                    ActionPreview pv = actions.banPreview(x, Bukkit.getOfflinePlayer(id), name, reason, duration);
                    confirm(plugin, x, pv.text(), (pl, ok) -> actions.ban(pl, Bukkit.getOfflinePlayer(id), name, reason, duration, ok));
                }, () -> player(plugin, x), Player::isOnline);
            });
            c.put(31, Material.CLOCK, t(plugin, p, "player.duration") + ": " + t(plugin, p, PlayerActions.durationKey(v.banDuration)), List.of(t(plugin, p, "chest.next-duration")), (x, click) -> {
                ControlState.View view = plugin.state().of(x.getUniqueId());
                int i = PlayerActions.DURATIONS.indexOf(view.banDuration);
                view.banDuration = PlayerActions.DURATIONS.get((i + 1) % PlayerActions.DURATIONS.size());
                player(plugin, x);
            });
        }
        if (banned && may(plugin, p, PlayerAction.UNBAN))
            c.put(30, Material.LIME_DYE, t(plugin, p, "player.unban"), List.of(actions.banState(p, off)), (x, click) -> c.after(x, actions.unban(x, Bukkit.getOfflinePlayer(id), name), again));
        if (may(plugin, p, PlayerAction.WHITELIST)) {
            boolean listed = off.isWhitelisted();
            c.put(32, listed ? Material.WHITE_BANNER : Material.GRAY_BANNER, t(plugin, p, listed ? "player.whitelist-on" : "player.whitelist-off"), List.of(),
                    (x, click) -> c.after(x, actions.whitelist(x, Bukkit.getOfflinePlayer(id), name, !Bukkit.getOfflinePlayer(id).isWhitelisted()), again));
        }
        if (on) EntryChest.playerTiles(plugin, c, p, id, name, again);
        if (plugin.chatMute(p)) c.put(33, Material.NAME_TAG, t(plugin, p, "player.mute"), List.of(t(plugin, p, "player.mute-hint")), (x, click) -> { x.closeInventory(); x.performCommand("mute"); });

        c.put(45, Material.ARROW, t(plugin, p, "chest.back"), List.of(), (x, click) -> home(plugin, x));
        c.put(49, Material.BOOK, t(plugin, p, "player.note-short"), List.of(t(plugin, p, on ? "player.note" : "player.offline-note", "player", name)), null);
        c.show(p);
    }

    // ---- the 0.4.0 actions in chests (give, effects, enchant, attributes, summon)

    /**
     * Core's item or registry picker from the chest; its choice runs at once (the picker itself is the form here) and
     * the chest opens again. Give with more than 10 stacks asks once more through Core's confirm dialog.
     */
    static void pickThen(FullMode plugin, Player admin, CorePicks.Kind kind, String name, org.bukkit.inventory.ItemStack forItem, UUID id) {
        ControlState.View v = plugin.state().of(admin.getUniqueId());
        switch (kind) { case ITEM -> v.give = null; case EFFECT -> v.effect = null; case ENCHANTMENT -> v.enchant = null; case ENTITY -> v.summon = null; }
        Runnable back = () -> { if (kind == CorePicks.Kind.EFFECT) items(plugin, admin, "effects"); else if (kind == CorePicks.Kind.ENCHANTMENT) items(plugin, admin, "enchant"); else player(plugin, admin); };
        CorePicks.open(plugin, admin, kind, name, forItem, q -> {
            ControlState.View view = plugin.state().of(q.getUniqueId());
            ItemActions ia = plugin.itemActions();
            Player t = PlayerMenu.online(id);
            if (t == null || !t.isOnline()) { q.sendMessage(LogLines.clean(t(plugin, q, "player.refused.offline", "player", view.targetName))); player(plugin, q); return; }
            ActionResult r = null;
            switch (kind) {
                case ITEM -> {
                    if (view.give == null) break;
                    String gid = view.give.id(), gname = view.give.name();
                    org.bukkit.inventory.ItemStack item = view.giveItem;
                    int amount = view.giveAmount;
                    view.give = null;
                    r = ia.give(q, t, gid, gname, item, amount, false);
                    if (r.code().equals(ActionResult.NEEDS_CONFIRM)) {
                        confirm(plugin, q, ia.givePreview(q, t, gid, gname, item, amount).text(), (pl, ok) -> withTarget(plugin, pl, id, tg -> ia.give(pl, tg, gid, gname, item, amount, ok)));
                        return;
                    }
                }
                case EFFECT -> { if (view.effect != null) { r = ia.addEffect(q, t, view.effect.id(), view.effect.name(), view.effectLevel, view.effectSeconds); view.effect = null; } }
                case ENCHANTMENT -> { if (view.enchant != null) { r = ia.enchant(q, t, view.enchant.id(), view.enchant.name(), view.enchantLevel); view.enchant = null; } }
                case ENTITY -> { if (view.summon != null) { r = ia.summon(q, t, view.summon.id(), view.summon.name(), "me"); view.summon = null; } }
            }
            if (r != null) q.sendMessage(LogLines.clean(r.isOk() ? (r.message().isEmpty() ? t(plugin, q, "action.done") : r.message())
                    : r.message().isEmpty() ? t(plugin, q, "result." + r.code()) : r.message()));
            back.run();
        });
    }

    /** The chest pages of effects, enchant and attributes ({@code which}). */
    static void items(FullMode plugin, Player p, String which) {
        ControlState.View v = plugin.state().of(p.getUniqueId());
        UUID id = v.target;
        Player t = id == null ? null : PlayerMenu.online(id);
        if (t == null || !t.isOnline()) { player(plugin, p); return; }
        String name = t.getName();
        ItemActions ia = plugin.itemActions();
        Runnable again = () -> items(plugin, p, which);
        ControlChest c = ControlChest.create(plugin, p, 6, "items.chest.title-" + which, "player", name);
        switch (which) {
            case "effects" -> {
                int slot = 0;
                for (org.bukkit.potion.PotionEffect e : List.copyOf(t.getActivePotionEffects())) {
                    if (slot >= 36) break;
                    String eid = ItemActions.id(e.getType());
                    String n = english(plugin, "EFFECT", eid);
                    c.put(slot++, Material.POTION, n + " " + ItemActions.roman(e.getAmplifier() + 1) + "  " + ItemActions.time(e.getDuration() < 0 ? -1 : e.getDuration() / 20),
                            List.of(eid, t(plugin, p, "items.chest.click-remove"), t(plugin, p, "durations.chest-effect")), (x, click) -> {
                                int[] change = DurationPages.effectClick(click);   // right/shift: duration, Q: infinite (0.5.0)
                                if (change != null) withOnline(plugin, x, id, tg -> plugin.durations().effectTime(x, tg, eid, n, change[0], change[1] == 1), again);
                                else withOnline(plugin, x, id, tg -> ia.removeEffect(x, tg, eid, n), again);
                            });
                }
                if (slot == 0) c.put(13, Material.GLASS_BOTTLE, t(plugin, p, "items.no-effects", "player", name), List.of(), null);
                if (Look.picker(CorePicks.Kind.EFFECT))
                    c.put(49, Material.BREWING_STAND, t(plugin, p, "items.add-effect"), List.of(), (x, click) -> { x.closeInventory(); pickThen(plugin, x, CorePicks.Kind.EFFECT, name, null, id); });
                c.put(51, Material.MILK_BUCKET, t(plugin, p, "items.clear-effects"), List.of("/effect clear " + name), (x, click) -> withOnline(plugin, x, id, tg -> ia.clearEffects(x, tg), again));
            }
            case "enchant" -> {
                org.bukkit.inventory.ItemStack held = ItemActions.held(t);
                if (held == null) c.put(4, Material.BARRIER, t(plugin, p, "items.no-held", "player", name), List.of(), null);
                else {
                    c.put(4, held.getType(), english(plugin, "ITEM", held.getType().getKey().toString()), List.of(held.getType().getKey().toString()), null);
                    int slot = 9;
                    for (var e : held.getEnchantments().entrySet()) {
                        if (slot >= 45) break;
                        String eid = ItemActions.id(e.getKey());
                        String n = english(plugin, "ENCHANTMENT", eid);
                        c.put(slot++, Material.ENCHANTED_BOOK, n + " " + ItemActions.roman(e.getValue()), List.of(eid, t(plugin, p, "items.chest.click-remove")),
                                (x, click) -> withOnline(plugin, x, id, tg -> ia.unenchant(x, tg, eid, n), again));
                    }
                    if (Look.picker(CorePicks.Kind.ENCHANTMENT))
                        c.put(49, Material.ENCHANTING_TABLE, t(plugin, p, "items.add-enchant"), List.of(), (x, click) -> {
                            x.closeInventory();
                            pickThen(plugin, x, CorePicks.Kind.ENCHANTMENT, name, ItemActions.held(t), id);
                        });
                }
            }
            case "attributes" -> {
                int slot = 10;
                for (ItemActions.AttributeSpec spec : ItemActions.ATTRIBUTES) {
                    var a = ItemActions.attribute(spec.id());
                    var inst = a == null ? null : ItemActions.instance(t, a.getValue());
                    if (inst == null) continue;
                    String n = english(plugin, "ATTRIBUTE", a.getKey());
                    double base = inst.getBaseValue();
                    c.put(slot, Material.PAPER, n + ": " + WorldActions.fmt(base), List.of(a.getKey(), t(plugin, p, "detail.default") + ": " + WorldActions.fmt(inst.getDefaultValue()),
                            t(plugin, p, "items.chest.attribute-click", "step", WorldActions.fmt(spec.step()))), (x, click) -> {
                        double next = click.isShiftClick() ? inst.getDefaultValue() : base + (click.isRightClick() ? -spec.step() : spec.step());
                        withOnline(plugin, x, id, tg -> ia.attribute(x, tg, spec.id(), n, Math.clamp(next, spec.min(), spec.max())), again);
                    });
                    slot += slot % 9 == 7 ? 3 : 1;
                }
            }
            default -> { }
        }
        c.put(45, Material.ARROW, t(plugin, p, "chest.back"), List.of(), (x, click) -> player(plugin, x));
        c.show(p);
    }

    private static String english(FullMode plugin, String kind, String id) {
        return Look.has(Look.REGISTRY_PICKER) ? CorePicks.name(plugin, kind, id)[0] : ItemActions.pretty(id);
    }

    private static void withOnline(FullMode plugin, Player admin, UUID id, java.util.function.Function<Player, ActionResult> action, Runnable reopen) {
        Player t = PlayerMenu.online(id);
        ActionResult r = t == null || !t.isOnline() ? ActionResult.failed(plugin.lang().plain(admin, "player.refused.offline", "player", plugin.state().of(admin.getUniqueId()).targetName))
                : action.apply(t);
        if (!r.isOk()) admin.sendMessage(LogLines.clean(r.message().isEmpty() ? plugin.lang().plain(admin, "result." + r.code()) : r.message()));
        else if (!r.message().isEmpty()) admin.sendMessage(LogLines.clean(r.message()));
        reopen.run();
    }

    private static ActionResult withTarget(FullMode plugin, Player admin, UUID id, java.util.function.Function<Player, ActionResult> action) {
        Player t = PlayerMenu.online(id);
        return t == null || !t.isOnline() ? ActionResult.failed(plugin.lang().plain(admin, "player.refused.offline", "player", plugin.state().of(admin.getUniqueId()).targetName)) : action.apply(t);
    }

    /** First click arms a 10 s token on the server; the second click on the same tile runs with {@code confirmed}. */
    private static void twice(FullMode plugin, Player admin, String token, UUID id, BiFunction<Player, Boolean, ActionResult> action, Runnable reopen) {
        ActionResult r = action.apply(admin, false);
        if (r.code().equals(ActionResult.NEEDS_CONFIRM)) {
            if (plugin.state().of(admin.getUniqueId()).confirm(token, System.currentTimeMillis())) r = action.apply(admin, true);
            else { admin.sendMessage(LogLines.clean(plugin.lang().plain(admin, "chest.click-again"))); r = ActionResult.ok(""); }
        }
        if (!r.isOk()) admin.sendMessage(LogLines.clean(r.message().isEmpty() ? plugin.lang().plain(admin, "result." + r.code()) : r.message()));
        else if (!r.message().isEmpty()) admin.sendMessage(LogLines.clean(r.message()));
        reopen.run();
    }

    /** Core's confirm dialog with the action's own line; Confirm runs it with {@code confirmed}, then the chest again. */
    private static void confirm(FullMode plugin, Player admin, String text, BiFunction<Player, Boolean, ActionResult> action) {
        plugin.core().dialogs().confirm(plugin.owner(), admin, plugin.lang().ref("player.confirm-title"), text, () -> {
            ActionResult r = action.apply(admin, true);
            admin.sendMessage(LogLines.clean(r.isOk() ? (r.message().isEmpty() ? plugin.lang().plain(admin, "action.done") : r.message())
                    : r.message().isEmpty() ? plugin.lang().plain(admin, "result." + r.code()) : r.message()));
            player(plugin, admin);
        }, () -> player(plugin, admin), Player::isOnline);
    }
}
