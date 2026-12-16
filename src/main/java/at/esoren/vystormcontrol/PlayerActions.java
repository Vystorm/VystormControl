package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.actions.ActionPreview;
import Vystorm.vystorm_core.actions.ActionResult;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Supplier;
import org.bukkit.BanEntry;
import org.bukkit.BanList;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Keyed;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.advancement.Advancement;
import org.bukkit.advancement.AdvancementProgress;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;

/**
 * The action layer of the player page: every change the page (screen, chest or a server check) makes goes through
 * here, as an {@link ActionPreview} run by Core's action runner, which checks the permissions again (the own node and
 * the vanilla node of {@link PlayerAction}), refuses a danger action without a confirmed call, writes the log line with
 * before and after and sends the staff note. Bans go into the server's own ban list (Bukkit API), so {@code /pardon}
 * and {@code banned-players.json} see them. Server thread.
 */
final class PlayerActions {
    /** Ban durations of the form, in order; "forever" has no expiry. */
    static final List<String> DURATIONS = List.of("1h", "1d", "7d", "forever");
    static final int MAX_LEVEL = 10_000;
    private static final DateTimeFormatter UNTIL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT).withZone(ZoneId.systemDefault());

    private final FullMode plugin;

    PlayerActions(FullMode plugin) { this.plugin = plugin; }

    private String t(CommandSender viewer, String key, Object... args) { return plugin.lang().plain(viewer, key, args); }

    static String mode(GameMode m) { return m == null ? "-" : m.name().toLowerCase(Locale.ROOT); }

    static String at(Location l) { return l == null ? "-" : l.getBlockX() + " " + l.getBlockY() + " " + l.getBlockZ(); }

    /** Duration of a form choice; null for "forever" or an unknown choice. */
    static Duration duration(String choice) {
        return switch (choice == null ? "" : choice) {
            case "1h" -> Duration.ofHours(1);
            case "1d" -> Duration.ofDays(1);
            case "7d" -> Duration.ofDays(7);
            default -> null;
        };
    }

    static String until(Instant when) { return UNTIL.format(when); }

    /** Lang key of a duration choice ({@code player.duration-1h} ...). */
    static String durationKey(String choice) { return "player.duration-" + (DURATIONS.contains(choice) ? choice : "1d"); }

    private ActionPreview.Builder preview(PlayerAction a, String target) {
        ActionPreview.Builder b = ActionPreview.builder(a.id).target(target).confirm(a.danger);
        for (String n : a.nodes) b.permission(n);
        if (plugin.staffNote()) b.notify(Section.NOTIFY);
        return b;
    }

    private ActionResult run(CommandSender actor, ActionPreview p, boolean confirmed, UUID target, Supplier<ActionResult> action) {
        ActionResult r = plugin.core().admin().actions().run(plugin.owner(), actor, p, confirmed, action);
        if (r.isOk() && actor instanceof Player admin) plugin.used(admin, Catalog.ofAction(p.id()), target == null ? "" : target.toString(), p.target());
        return r;
    }

    private ActionResult offline(CommandSender actor, String name) { return ActionResult.failed(t(actor, "player.refused.offline", "player", name)); }

    private static boolean self(CommandSender actor, OfflinePlayer target) { return actor instanceof Player p && p.getUniqueId().equals(target.getUniqueId()); }

    // ---- game mode (acts at once)

    ActionPreview gameModePreview(CommandSender viewer, Player t, GameMode m) {
        return preview(PlayerAction.GAMEMODE, t.getName())
                .text(t(viewer, "player.action.gamemode", "player", t.getName(), "before", mode(t.getGameMode()), "after", mode(m)))
                .apiCall(t.getName() + ".setGameMode(" + m.name() + ")").command("/gamemode " + mode(m) + " " + t.getName())
                .change(mode(t.getGameMode()), mode(m)).build();
    }

    ActionResult gameMode(CommandSender actor, Player t, GameMode m) {
        if (!t.isOnline()) return offline(actor, t.getName());
        GameMode before = t.getGameMode();
        return run(actor, gameModePreview(actor, t, m), false, t.getUniqueId(), () -> {
            t.setGameMode(m);
            return t.getGameMode() == m ? ActionResult.ok(t(actor, "action.done"), mode(before), mode(m)) : ActionResult.failed(t(actor, "player.refused.server"));
        });
    }

    // ---- move

    ActionPreview goToPreview(Player viewer, Player t) {
        return preview(PlayerAction.GOTO, t.getName())
                .text(t(viewer, "player.action.goto", "player", t.getName(), "position", at(t.getLocation()), "world", t.getWorld().getName()))
                .apiCall(viewer.getName() + ".teleport(" + t.getName() + ")").command("/teleport " + t.getName())
                .world(t.getWorld().getName()).change(at(viewer.getLocation()), at(t.getLocation())).build();
    }

    ActionResult goTo(Player actor, Player t) {
        if (!t.isOnline()) return offline(actor, t.getName());
        String before = at(actor.getLocation());
        // Folia: his position is read on his thread, the admin moves on his own (FullMode.teleport)
        return run(actor, goToPreview(actor, t), false, t.getUniqueId(), () -> FullMode.moved(plugin, actor,
                FullMode.teleport(plugin, actor, t, t::getLocation), () -> ActionResult.ok(t(actor, "action.done"), before, at(actor.getLocation()))));
    }

    ActionPreview bringPreview(Player viewer, Player t) {
        return preview(PlayerAction.BRING, t.getName())
                .text(t(viewer, "player.action.bring", "player", t.getName(), "position", at(viewer.getLocation()), "world", viewer.getWorld().getName()))
                .apiCall(t.getName() + ".teleport(" + viewer.getName() + ")").command("/teleport " + t.getName() + " " + viewer.getName())
                .world(viewer.getWorld().getName()).change(at(t.getLocation()), at(viewer.getLocation())).build();
    }

    ActionResult bring(Player actor, Player t) {
        if (!t.isOnline()) return offline(actor, t.getName());
        if (self(actor, t)) return ActionResult.failed(t(actor, "player.refused.self"));
        String before = at(t.getLocation());
        return run(actor, bringPreview(actor, t), false, t.getUniqueId(), () -> FullMode.moved(plugin, actor,
                FullMode.teleport(plugin, t, actor, actor::getLocation), () -> ActionResult.ok(t(actor, "action.done"), before, at(t.getLocation()))));
    }

    ActionPreview spectatePreview(Player viewer, Player t) {
        return preview(PlayerAction.SPECTATE, t.getName())
                .text(t(viewer, "player.action.spectate", "player", t.getName()))
                .apiCall(viewer.getName() + ".setGameMode(SPECTATOR); setSpectatorTarget(" + t.getName() + ")").command("/spectate " + t.getName())
                .commandNote(t(viewer, "player.cmd-note.spectate")).world(t.getWorld().getName()).change(mode(viewer.getGameMode()), "spectator").build();
    }

    ActionResult spectate(Player actor, Player t) {
        if (!t.isOnline()) return offline(actor, t.getName());
        if (self(actor, t)) return ActionResult.failed(t(actor, "player.refused.self"));
        GameMode before = actor.getGameMode();
        // Folia: the spectator target is set at once, but the teleport to him only lands a moment later
        if (FullMode.folia()) return ActionResult.failed(t(actor, "result.folia-off"));
        return run(actor, spectatePreview(actor, t), false, t.getUniqueId(), () -> {
            ControlState.View view = plugin.state().of(actor.getUniqueId());
            Location origin = actor.getLocation().clone();
            boolean mustMove = !actor.getWorld().equals(t.getWorld()) || origin.distanceSquared(t.getLocation()) > 4;
            actor.setGameMode(GameMode.SPECTATOR);
            if (mustMove && !actor.teleport(t.getLocation())) {
                actor.setGameMode(before);
                return ActionResult.failed(t(actor, "player.refused.teleport"));
            }
            if (view.spectateOrigin == null) {
                view.spectateOrigin = origin;
                view.spectateMode = before;
            }
            actor.setSpectatorTarget(t);
            return ActionResult.ok(t(actor, "action.done"), mode(before), "spectator " + t.getName());
        });
    }

    ActionResult finishSpectating(Player actor) {
        ControlState.View view = plugin.state().of(actor.getUniqueId());
        Location origin = view.spectateOrigin;
        if (origin == null) return ActionResult.failed(t(actor, "result.failed"));
        var preview = preview(PlayerAction.SPECTATE, actor.getName()).text(t(actor, "player.finish-spectating"))
                .world(origin.getWorld().getName()).change(at(actor.getLocation()), at(origin)).build();
        return run(actor, preview, false, actor.getUniqueId(), () -> {
            if (actor.getGameMode() == GameMode.SPECTATOR) actor.setSpectatorTarget(null);
            if (!FullMode.move(plugin, actor, origin)) return ActionResult.failed(t(actor, "player.refused.teleport"));
            actor.setGameMode(view.spectateMode);
            view.spectateOrigin = null;
            view.spectateMode = null;
            return ActionResult.ok(t(actor, "action.done"));
        });
    }

    // ---- spawn point (form: where the admin stands)

    ActionPreview spawnPreview(Player viewer, Player t) {
        Location to = viewer.getLocation();
        Location now = respawn(t);
        return preview(PlayerAction.SPAWNPOINT, t.getName())
                .text(t(viewer, "player.action.spawn", "player", t.getName(), "before", at(now), "after", at(to), "world", to.getWorld().getName()))
                .apiCall(t.getName() + ".setRespawnLocation(" + at(to).replace(' ', ',') + ", force)")
                .command(plugin.actions().in(to.getWorld(), "spawnpoint " + t.getName() + " " + at(to)))
                .world(to.getWorld().getName()).change(at(now), at(to)).build();
    }

    ActionResult spawnPoint(Player actor, Player t) {
        if (!t.isOnline()) return offline(actor, t.getName());
        Location to = actor.getLocation();
        String before = at(respawn(t));
        return run(actor, spawnPreview(actor, t), false, t.getUniqueId(), () -> {
            t.setRespawnLocation(to, true);
            return ActionResult.ok(t(actor, "action.done"), before, at(to));
        });
    }

    /** The player's own respawn point (bed, anchor or set), or null. */
    static Location respawn(Player t) {
        try { return t.getRespawnLocation(); } catch (RuntimeException unavailable) { return null; }
    }

    // ---- XP

    ActionPreview xpPreview(CommandSender viewer, Player t, int levels) {
        int n = Math.clamp(levels, 0, MAX_LEVEL);
        return preview(PlayerAction.XP, t.getName())
                .text(t(viewer, "player.action.xp", "player", t.getName(), "before", t.getLevel(), "after", n))
                .apiCall(t.getName() + ".setLevel(" + n + ")").command("/xp set " + t.getName() + " " + n + " levels")
                .change(t.getLevel(), n).build();
    }

    ActionResult xp(CommandSender actor, Player t, int levels) {
        if (!t.isOnline()) return offline(actor, t.getName());
        if (levels < 0 || levels > MAX_LEVEL) return ActionResult.failed(t(actor, "player.refused.level", "max", MAX_LEVEL));
        int before = t.getLevel();
        return run(actor, xpPreview(actor, t, levels), false, t.getUniqueId(), () -> {
            t.setLevel(levels);
            return ActionResult.ok(t(actor, "action.done"), before, t.getLevel());
        });
    }

    // ---- recipes and advancements (all / none)

    static List<NamespacedKey> recipeKeys() {
        List<NamespacedKey> keys = new ArrayList<>();
        for (Iterator<Recipe> it = Bukkit.recipeIterator(); it.hasNext(); ) if (it.next() instanceof Keyed k) keys.add(k.getKey());
        return keys;
    }

    ActionPreview recipesPreview(CommandSender viewer, Player t, boolean all) {
        String verb = all ? "give" : "take";
        return preview(PlayerAction.RECIPES, t.getName()).confirm(!all && viewer instanceof Player)
                .text(t(viewer, all ? "player.action.recipes-all" : "player.action.recipes-none", "player", t.getName()) + (all ? "" : " (" + t.getDiscoveredRecipes().size() + ")"))
                .apiCall(t.getName() + (all ? ".discoverRecipes(all)" : ".undiscoverRecipes(all)")).command("/recipe " + verb + " " + t.getName() + " *")
                .change("", all ? "all" : "none").build();
    }

    ActionResult recipes(CommandSender actor, Player t, boolean all, boolean confirmed) {
        if (!t.isOnline()) return offline(actor, t.getName());
        return run(actor, recipesPreview(actor, t, all), confirmed, t.getUniqueId(), () -> {
            List<NamespacedKey> keys = all ? recipeKeys() : List.copyOf(t.getDiscoveredRecipes());
            if (!all && !keys.isEmpty() && actor instanceof Player admin) {
                ControlState.View view = plugin.state().of(admin.getUniqueId());
                view.recipeTarget = t.getUniqueId();
                view.recipeUndo = java.util.Set.copyOf(keys);
            }
            int changed = all ? t.discoverRecipes(keys) : t.undiscoverRecipes(keys);
            return ActionResult.ok(t(actor, "player.done.recipes", "count", changed), "", (all ? "+" : "-") + changed);
        });
    }

    ActionResult restoreRecipes(Player admin, Player target) {
        var view = plugin.state().of(admin.getUniqueId());
        if (!target.isOnline() || !target.getUniqueId().equals(view.recipeTarget)) return ActionResult.failed(t(admin, "result.failed"));
        var preview = preview(PlayerAction.RECIPES, target.getName()).text(t(admin, "player.restore-recipes")).build();
        return run(admin, preview, false, target.getUniqueId(), () -> {
            int restored = target.discoverRecipes(view.recipeUndo);
            view.recipeUndo = java.util.Set.of();
            view.recipeTarget = null;
            return ActionResult.ok(t(admin, "player.done.recipes", "count", restored));
        });
    }

    ActionPreview advancementsPreview(CommandSender viewer, Player t, boolean all) {
        int earned = 0;
        if (!all) for (Iterator<Advancement> it = Bukkit.advancementIterator(); it.hasNext(); )
            earned += t.getAdvancementProgress(it.next()).getAwardedCriteria().size();
        return preview(PlayerAction.ADVANCEMENTS, t.getName()).confirm(!all)
                .text(t(viewer, all ? "player.action.advancements-all" : "player.action.advancements-none", "player", t.getName(), "count", earned))
                .apiCall(t.getName() + ".getAdvancementProgress(each)." + (all ? "awardCriteria" : "revokeCriteria") + "(each)")
                .command("/advancement " + (all ? "grant " : "revoke ") + t.getName() + " everything").change("", all ? "all" : "none").build();
    }

    ActionResult advancements(CommandSender actor, Player t, boolean all, boolean confirmed) {
        if (!t.isOnline()) return offline(actor, t.getName());
        return run(actor, advancementsPreview(actor, t, all), confirmed, t.getUniqueId(), () -> {
            int changed = 0;
            for (Iterator<Advancement> it = Bukkit.advancementIterator(); it.hasNext(); ) {
                AdvancementProgress pr = t.getAdvancementProgress(it.next());
                boolean was = pr.isDone();
                for (String c : List.copyOf(all ? pr.getRemainingCriteria() : pr.getAwardedCriteria())) {
                    if (all) pr.awardCriteria(c); else pr.revokeCriteria(c);
                }
                if (was != pr.isDone()) changed++;
            }
            return ActionResult.ok(t(actor, "player.done.advancements", "count", changed), "", (all ? "+" : "-") + changed);
        });
    }

    // ---- clear items and kill (danger: confirmed on the server)

    /** Items in the inventory (storage, armour, off hand) and on the cursor. */
    static int items(Player t) {
        int n = 0;
        for (ItemStack i : t.getInventory().getContents()) if (i != null && i.getAmount() > 0 && !i.getType().name().endsWith("AIR")) n += i.getAmount();
        ItemStack cursor = t.getItemOnCursor();
        if (cursor != null && cursor.getAmount() > 0 && !cursor.getType().name().endsWith("AIR")) n += cursor.getAmount();
        return n;
    }

    ActionPreview clearPreview(CommandSender viewer, Player t) {
        int n = items(t);
        return preview(PlayerAction.CLEAR, t.getName()).text(t(viewer, "player.action.clear", "player", t.getName(), "count", n))
                .apiCall(t.getName() + ".getInventory().clear()").command("/clear " + t.getName()).change(n, 0).build();
    }

    ActionResult clear(CommandSender actor, Player t, boolean confirmed) {
        if (!t.isOnline()) return offline(actor, t.getName());
        return run(actor, clearPreview(actor, t), confirmed, t.getUniqueId(), () -> {
            int before = items(t);
            t.getInventory().clear();
            t.setItemOnCursor(null);
            return ActionResult.ok(t(actor, "player.done.clear", "count", before), before, items(t));
        });
    }

    ActionPreview killPreview(CommandSender viewer, Player t) {
        return preview(PlayerAction.KILL, t.getName()).text(t(viewer, "player.action.kill", "player", t.getName()))
                .apiCall(t.getName() + ".setHealth(0)").command("/kill " + t.getName()).world(t.getWorld().getName())
                .change(WorldActions.fmt(t.getHealth()), 0).build();
    }

    ActionResult kill(CommandSender actor, Player t, boolean confirmed) {
        if (!t.isOnline()) return offline(actor, t.getName());
        return run(actor, killPreview(actor, t), confirmed, t.getUniqueId(), () -> {
            String before = WorldActions.fmt(t.getHealth());
            t.setHealth(0);
            return t.getHealth() <= 0 || t.isDead() ? ActionResult.ok(t(actor, "action.done"), before, 0) : ActionResult.failed(t(actor, "player.refused.server"));
        });
    }

    // ---- moderation

    ActionPreview kickPreview(CommandSender viewer, Player t, String reason) {
        String r = reason == null ? "" : reason.trim();
        return preview(PlayerAction.KICK, t.getName()).text(t(viewer, "player.action.kick", "player", t.getName(), "reason", r.isEmpty() ? "-" : r))
                .apiCall(t.getName() + ".kickPlayer(" + (r.isEmpty() ? "" : "reason") + ")").command("/kick " + t.getName() + (r.isEmpty() ? "" : " " + r))
                .change("online", "kicked").build();
    }

    ActionResult kick(CommandSender actor, Player t, String reason, boolean confirmed) {
        if (!t.isOnline()) return offline(actor, t.getName());
        if (self(actor, t)) return ActionResult.failed(t(actor, "player.refused.self"));
        String r = reason == null ? "" : reason.trim();
        return run(actor, kickPreview(actor, t, r), confirmed, t.getUniqueId(), () -> {
            t.kickPlayer(r.isEmpty() ? t(t, "player.kicked") : r);
            return ActionResult.ok(t(actor, "action.done"), "online", "kicked");
        });
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    static BanEntry<?> banEntry(OfflinePlayer t) {
        try {
            BanList list = Bukkit.getBanList(BanList.Type.PROFILE);
            return (BanEntry<?>) list.getBanEntry(Bukkit.createPlayerProfile(t.getUniqueId(), t.getName()));
        } catch (RuntimeException unavailable) { return null; }
    }

    /** "until yyyy-MM-dd HH:mm", "forever" or "not banned", in the viewer's language. */
    String banState(CommandSender viewer, OfflinePlayer t) {
        if (!t.isBanned()) return t(viewer, "player.banstate.none");
        BanEntry<?> e = banEntry(t);
        Date expires = e == null ? null : e.getExpiration();
        return expires == null ? t(viewer, "player.banstate.forever") : t(viewer, "player.banstate.until", "time", until(expires.toInstant()));
    }

    ActionPreview banPreview(CommandSender viewer, OfflinePlayer t, String name, String reason, String duration) {
        String r = reason == null ? "" : reason.trim();
        Duration d = duration(duration);
        String until = d == null ? t(viewer, "player.banstate.forever") : t(viewer, "player.banstate.until", "time", until(Instant.now().plus(d)));
        return preview(PlayerAction.BAN, name)
                .text(t(viewer, "player.action.ban", "player", name, "until", until, "reason", r.isEmpty() ? "-" : r))
                .apiCall(t(viewer, "player.banstate.api", "player", name, "until", until, "actor", viewer.getName(), "reason", r.isEmpty() ? "-" : r))
                .command("/ban " + name + (r.isEmpty() ? "" : " " + r)).commandNote(d == null ? "" : t(viewer, "player.cmd-note.ban-duration"))
                .change(banState(viewer, t), until).build();
    }

    ActionResult ban(CommandSender actor, OfflinePlayer t, String name, String reason, String duration, boolean confirmed) {
        if (self(actor, t)) return ActionResult.failed(t(actor, "player.refused.self"));
        if (!DURATIONS.contains(duration)) return ActionResult.failed(t(actor, "player.refused.duration"));
        String r = reason == null ? "" : reason.trim();
        Duration d = duration(duration);
        String before = banState(actor, t);
        return run(actor, banPreview(actor, t, name, r, duration), confirmed, t.getUniqueId(), () -> {
            Date expires = d == null ? null : Date.from(Instant.now().plus(d));
            String why = r.isEmpty() ? null : r;
            Player online = PlayerMenu.online(t.getUniqueId());
            if (online != null && online.isOnline()) online.ban(why, expires, actor.getName(), true);
            else t.ban(why, expires, actor.getName());   // the server's own profile (Paper's ban list refuses a Bukkit-made one)
            return t.isBanned() ? ActionResult.ok(t(actor, "action.done"), before, banState(actor, t)) : ActionResult.failed(t(actor, "player.refused.server"));
        });
    }

    ActionPreview unbanPreview(CommandSender viewer, OfflinePlayer t, String name) {
        return preview(PlayerAction.UNBAN, name).text(t(viewer, "player.action.unban", "player", name))
                .apiCall(t(viewer, "player.banstate.api-pardon", "player", name)).command("/pardon " + name)
                .change(banState(viewer, t), t(viewer, "player.banstate.none")).build();
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    ActionResult unban(CommandSender actor, OfflinePlayer t, String name) {
        if (!t.isBanned()) return ActionResult.failed(t(actor, "player.refused.not-banned", "player", name));
        String before = banState(actor, t);
        return run(actor, unbanPreview(actor, t, name), false, t.getUniqueId(), () -> {
            BanList list = Bukkit.getBanList(BanList.Type.PROFILE);
            list.pardon(Bukkit.createPlayerProfile(t.getUniqueId(), t.getName()));
            return t.isBanned() ? ActionResult.failed(t(actor, "player.refused.server")) : ActionResult.ok(t(actor, "action.done"), before, banState(actor, t));
        });
    }

    ActionPreview whitelistPreview(CommandSender viewer, OfflinePlayer t, String name, boolean on) {
        return preview(PlayerAction.WHITELIST, name)
                .text(t(viewer, on ? "player.action.whitelist-on" : "player.action.whitelist-off", "player", name))
                .apiCall(name + ".setWhitelisted(" + on + ")").command("/whitelist " + (on ? "add " : "remove ") + name)
                .commandNote(Bukkit.hasWhitelist() ? "" : t(viewer, "player.cmd-note.whitelist-off"))
                .change(t.isWhitelisted(), on).build();
    }

    ActionResult whitelist(CommandSender actor, OfflinePlayer t, String name, boolean on) {
        boolean before = t.isWhitelisted();
        // a player who is not online: the user cache's player, so whitelist.json gets the name (see ServerActions.named)
        OfflinePlayer target = on ? ServerActions.named(t.getUniqueId(), name) : t;
        return run(actor, whitelistPreview(actor, t, name, on), false, t.getUniqueId(), () -> {
            target.setWhitelisted(on);
            return target.isWhitelisted() == on ? ActionResult.ok(t(actor, "action.done"), before, on) : ActionResult.failed(t(actor, "player.refused.server"));
        });
    }

    // ---- the open form of the page

    /** The preview of the form that is open on the page (shown as "Runs" and "Copy as command"), or null. */
    ActionPreview formPreview(Player viewer, ControlState.View v, OfflinePlayer t, String name) {
        PlayerAction a = PlayerAction.ofForm(v.form);
        if (a == null) return null;
        if (a == PlayerAction.BAN) return banPreview(viewer, t, name, v.banReason, v.banDuration);
        Player online = PlayerMenu.online(t.getUniqueId());
        if (online == null || !online.isOnline()) return null;
        if (a.entries()) return plugin.moveActions().formPreview(viewer, v, online);
        ItemActions items = plugin.itemActions();
        return switch (a) {
            case GIVE -> v.give == null || v.giveItem == null ? null : items.givePreview(viewer, online, v.give.id(), v.give.name(), v.giveItem, Math.clamp(v.giveAmount, 1, ItemActions.MAX_GIVE));
            case EFFECT -> v.effect == null ? null : items.effectPreview(viewer, online, v.effect.id(), v.effect.name(), v.effectLevel, v.effectSeconds);
            case ENCHANT -> v.enchant == null || ItemActions.held(online) == null ? null : items.enchantPreview(viewer, online, v.enchant.id(), v.enchant.name(), v.enchantLevel);
            case ATTRIBUTE -> attributePreview(viewer, v, online);
            case SUMMON -> v.summon == null ? null : items.summonPreview(viewer, online, v.summon.id(), v.summon.name(), v.summonAt);
            case SPAWNPOINT -> spawnPreview(viewer, online);
            case XP -> xpPreview(viewer, online, v.xpLevels < 0 ? online.getLevel() : v.xpLevels);
            case RECIPES -> recipesPreview(viewer, online, !"none".equals(v.grant));
            case ADVANCEMENTS -> advancementsPreview(viewer, online, !"none".equals(v.grant));
            case CLEAR -> clearPreview(viewer, online);
            case KILL -> killPreview(viewer, online);
            case KICK -> kickPreview(viewer, online, v.kickReason);
            default -> null;
        };
    }

    /** English name of an attribute (Core's lists when there, else from the id). */
    String attributeName(String shortId) {
        var a = ItemActions.attribute(shortId);
        String id = a == null ? "minecraft:" + shortId : a.getKey();
        return Look.has(Look.REGISTRY_PICKER) ? CorePicks.name(plugin, "ATTRIBUTE", id)[0] : ItemActions.pretty(id);
    }

    private ActionPreview attributePreview(Player viewer, ControlState.View v, Player online) {
        var a = ItemActions.attribute(v.attribute);
        if (a == null || ItemActions.instance(online, a.getValue()) == null) return null;
        double value = Double.isNaN(v.attributeValue) ? ItemActions.instance(online, a.getValue()).getBaseValue() : v.attributeValue;
        return plugin.itemActions().attributePreview(viewer, online, v.attribute, attributeName(v.attribute), value);
    }

    /** Runs the open form (Run in the bottom bar). Danger forms need {@code confirmed}; the runner checks it. */
    ActionResult runForm(Player actor, ControlState.View v, OfflinePlayer t, String name, boolean confirmed) {
        PlayerAction a = PlayerAction.ofForm(v.form);
        if (a == null) return ActionResult.failed(t(actor, "player.refused.no-form"));
        if (a == PlayerAction.BAN) return ban(actor, t, name, v.banReason, v.banDuration, confirmed);
        Player online = PlayerMenu.online(t.getUniqueId());
        if (online == null || !online.isOnline()) return offline(actor, name);
        if (a.entries()) return plugin.moveActions().runForm(actor, v, online, confirmed);
        ItemActions items = plugin.itemActions();
        return switch (a) {
            case GIVE -> v.give == null ? ActionResult.failed(t(actor, "items.refused.no-item"))
                    : items.give(actor, online, v.give.id(), v.give.name(), v.giveItem, v.giveAmount, confirmed);
            case EFFECT -> {
                if (v.effect == null) yield ActionResult.failed(t(actor, "items.refused.no-pick"));
                ActionResult r = items.addEffect(actor, online, v.effect.id(), v.effect.name(), v.effectLevel, v.effectSeconds);
                if (r.isOk()) v.effect = null;
                yield r;
            }
            case ENCHANT -> {
                if (v.enchant == null) yield ActionResult.failed(t(actor, "items.refused.no-pick"));
                ActionResult r = items.enchant(actor, online, v.enchant.id(), v.enchant.name(), v.enchantLevel);
                if (r.isOk()) v.enchant = null;
                yield r;
            }
            case ATTRIBUTE -> {
                var spec = ItemActions.attribute(v.attribute);
                double value = Double.isNaN(v.attributeValue) && spec != null && ItemActions.instance(online, spec.getValue()) != null
                        ? ItemActions.instance(online, spec.getValue()).getBaseValue() : v.attributeValue;
                ActionResult r = items.attribute(actor, online, v.attribute, attributeName(v.attribute), value);
                if (r.isOk()) v.attributeValue = Double.NaN;
                yield r;
            }
            case SUMMON -> v.summon == null ? ActionResult.failed(t(actor, "items.refused.no-pick"))
                    : items.summon(actor, online, v.summon.id(), v.summon.name(), v.summonAt);
            case SPAWNPOINT -> spawnPoint(actor, online);
            case XP -> xp(actor, online, v.xpLevels < 0 ? online.getLevel() : v.xpLevels);
            case RECIPES -> recipes(actor, online, !"none".equals(v.grant), confirmed);
            case ADVANCEMENTS -> advancements(actor, online, !"none".equals(v.grant), confirmed);
            case CLEAR -> clear(actor, online, confirmed);
            case KILL -> kill(actor, online, confirmed);
            case KICK -> kick(actor, online, v.kickReason, confirmed);
            default -> ActionResult.failed(t(actor, "player.refused.no-form"));
        };
    }
}
