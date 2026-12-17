package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.actions.ActionResult;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

/** The player info card and the action groups of {@link PlayerMenu}. Server thread only. */
final class PlayerInfoPage {
    private final PlayerMenu pm;

    PlayerInfoPage(PlayerMenu pm) { this.pm = pm; }

    void info(PanelContext ctx, Ui.Box card, ControlState.View v, OfflinePlayer off, Player online, String name) {
        Lang lang = pm.plugin.lang();
        boolean on = online != null && online.isOnline();
        card.child(Ui.row().justify(Ui.Justify.CENTER).child(Look.face(off.getUniqueId(), name, 40)));
        card.child(Ui.row().justify(Ui.Justify.CENTER).child(Ui.heading(name).level(2)));
        String state = (on ? ctx.text("mode." + PlayerActions.mode(online.getGameMode())) : ctx.text("player.offline")) + "  |  "
                + ctx.text(off.isOp() ? "player.op" : "player.not-op");
        card.child(Ui.row().justify(Ui.Justify.CENTER).child(Look.small(Ui.text(state).style(Ui.TextStyle.MUTED).nowrap())));
        Ui.Kv kv = Look.valuesRight(Ui.kv());
        if (on) {
            kv.row(lang.ref("player.health"), WorldActions.fmt(Math.ceil(online.getHealth())) + " / " + WorldActions.fmt(Math.round(pm.maxHealth(online))))
                    .row(lang.ref("player.food"), online.getFoodLevel() + " / 20")
                    .row(lang.ref("player.level"), ctx.text("player.level-value", "level", online.getLevel(), "percent", Math.round(online.getExp() * 100)))
                    .row(lang.ref("player.position"), PlayerActions.at(online.getLocation()))
                    .row(lang.ref("player.world"), online.getWorld().getName());
            Location spawn = PlayerActions.respawn(online);
            kv.row(lang.ref("player.spawn"), spawn == null ? ctx.text("player.spawn-world")
                    : PlayerActions.at(spawn) + (spawn.getWorld() != null && !spawn.getWorld().equals(online.getWorld()) ? " " + spawn.getWorld().getName() : ""));
            kv.row(lang.ref("player.first"), first(online));
            kv.row(lang.ref("player.effects"), PlayerMenu.effects(ctx, online));
        } else {
            kv.row(lang.ref("player.last-seen"), seen(off)).row(lang.ref("player.first"), first(off))
                    .row(lang.ref("player.banned"), pm.plugin.playerActions().banState(ctx.player(), off))
                    .row(lang.ref("player.whitelisted"), ctx.text(off.isWhitelisted() ? "value.is-on" : "value.is-off"));
        }
        card.child(kv);
        // the two 0.4.0 forms that have no place in the mock-up's tile groups sit in the card: attributes belong to the
        // values above, summon is "at me" or "at this player"
        List<Ui.Element<?>> more = new ArrayList<>();
        Player viewer = ctx.player();
        if (on && pm.shown(viewer, PlayerAction.ATTRIBUTE, true)) more.add(pm.formTile(v, PlayerAction.ATTRIBUTE, lang.ref("items.attributes")).grow(1));
        if (on && pm.shown(viewer, PlayerAction.SUMMON, true) && Look.picker(CorePicks.Kind.ENTITY)) more.add(pm.formTile(v, PlayerAction.SUMMON, lang.ref("items.summon")).grow(1));
        if (!more.isEmpty()) card.child(Ui.row().gap(4).children(more.toArray(Ui.Element[]::new)));
        if (viewer.hasPermission(InventoryCopies.NODE) && (on || pm.plugin.inventoryCopies().load(off.getUniqueId()) != null)) {
            UUID target = off.getUniqueId();
            card.child(Ui.button("inventory").label(lang.ref("player.inventory")).onClick(a -> {
                a.closeAndThen(q -> pm.plugin.inventoryCopies().open(q, target, name, false));
                return Result.ok();
            }));
        }
        card.child(Ui.button("other").label(lang.ref("player.other")).onClick(a -> { pm.pick(a.player(), a, true); return Result.ok(); }));
        card.child(Look.small(Ui.text(ctx.text("player.other-hint")).style(Ui.TextStyle.MUTED)));
    }

    private String first(OfflinePlayer off) {
        long first = off.getFirstPlayed();
        return first <= 0 ? "-" : PlayerMenu.DAY.format(Instant.ofEpochMilli(first));
    }

    String seen(OfflinePlayer off) {
        long last = 0;
        try { last = pm.plugin.core().data().knownPlayers().get(off.getUniqueId()).map(k -> k.lastSeen()).orElse(0L); } catch (RuntimeException | LinkageError none) { /* below */ }
        if (last <= 0) last = off.getLastPlayed();
        return last <= 0 ? "-" : PlayerMenu.DAY.format(Instant.ofEpochMilli(last)) + " " + PlayerMenu.CLOCK.format(Instant.ofEpochMilli(last));
    }

    /** Minutes since the join Core saw (its known-player store keeps the last join of an online player). */
    long minutesOnline(UUID id) {
        try {
            long since = pm.plugin.core().data().knownPlayers().get(id).map(k -> k.lastSeen()).orElse(0L);
            return since <= 0 ? 0 : Math.max(0, (System.currentTimeMillis() - since) / 60_000);
        } catch (RuntimeException | LinkageError none) { return 0; }
    }

    void groups(PanelContext ctx, Ui.Box right, ControlState.View v, OfflinePlayer off, Player online, String name) {
        Lang lang = pm.plugin.lang();
        Player viewer = ctx.player();
        boolean on = online != null && online.isOnline();
        UUID id = off.getUniqueId();

        if (on && pm.shown(viewer, PlayerAction.GAMEMODE, true)) {
            Ui.Grid g = Ui.grid(4).gap(4);
            for (GameMode m : PlayerMenu.MODES) {
                Ui.Button b = pm.tile("gm-" + PlayerActions.mode(m), lang.ref("mode." + PlayerActions.mode(m)));
                if (online.getGameMode() == m) Look.chosen(b);
                g.child(b.onClick(a -> {
                    Player t = PlayerMenu.online(id);
                    return t == null ? pm.answer(a, ActionResult.failed(lang.plain(a.player(), "player.refused.offline", "player", name)))
                            : pm.answer(a, pm.plugin.playerActions().gameMode(a.player(), t, m));
                }));
            }
            right.child(pm.group(ctx, "player.group-mode")).child(g);
        }

        List<Ui.Element<?>> move = new ArrayList<>();
        if (on && pm.shown(viewer, PlayerAction.GOTO, true))
            move.add(pm.tile("goto", ctx.text("player.goto", "player", name)).onClick(a -> pm.moveAway(a, id, (p, t) -> pm.plugin.playerActions().goTo(p, t))));
        if (on && pm.shown(viewer, PlayerAction.BRING, true))
            move.add(pm.tile("bring", lang.ref("player.bring")).disabled(viewer.getUniqueId().equals(id))
                    .onClick(a -> pm.withOnline(a, id, t -> pm.answer(a, pm.plugin.playerActions().bring(a.player(), t)))));
        if (v.spectateOrigin != null && pm.shown(viewer, PlayerAction.SPECTATE, true))
            move.add(pm.tile("spectate", lang.ref("player.finish-spectating")).onClick(a -> pm.answer(a, pm.plugin.playerActions().finishSpectating(a.player()))));
        else if (on && pm.shown(viewer, PlayerAction.SPECTATE, true))
            move.add(pm.tile("spectate", lang.ref("player.spectate")).disabled(viewer.getUniqueId().equals(id))
                    .onClick(a -> pm.moveAway(a, id, (p, t) -> pm.plugin.playerActions().spectate(p, t))));
        if (on && pm.shown(viewer, PlayerAction.SPAWNPOINT, true)) move.add(pm.formTile(v, PlayerAction.SPAWNPOINT, lang.ref("player.set-spawn")));
        if (on && pm.shown(viewer, PlayerAction.TP_SPOT, true)) move.add(pm.formTile(v, PlayerAction.TP_SPOT, lang.ref("entries.spot")));
        if (on && pm.shown(viewer, PlayerAction.TP_SPAWN, true))
            move.add(pm.tile("tp-spawn", lang.ref("entries.tp-spawn")).onClick(a -> pm.withOnline(a, id, t -> pm.answer(a, pm.plugin.moveActions().toSpawn(a.player(), t)))));
        if (on && pm.shown(viewer, PlayerAction.SPREAD, true)) move.add(pm.formTile(v, PlayerAction.SPREAD, lang.ref("entries.spread")));
        if (!move.isEmpty()) right.child(pm.group(ctx, "player.group-move")).child(Ui.grid(4).gap(4).children(move.toArray(Ui.Element[]::new)));

        List<Ui.Element<?>> items = new ArrayList<>();
        if (on && pm.shown(viewer, PlayerAction.GIVE, true) && Look.picker(CorePicks.Kind.ITEM)) items.add(pm.formTile(v, PlayerAction.GIVE, lang.ref("items.give")));
        if (on && pm.shown(viewer, PlayerAction.EFFECT, true)) items.add(pm.formTile(v, PlayerAction.EFFECT, lang.ref("items.effects")));
        if (on && pm.shown(viewer, PlayerAction.ENCHANT, true)) items.add(pm.formTile(v, PlayerAction.ENCHANT, lang.ref("items.enchant")));
        if (on && pm.shown(viewer, PlayerAction.XP, true)) items.add(pm.formTile(v, PlayerAction.XP, lang.ref("player.xp")));
        if (on && id.equals(v.recipeTarget) && pm.shown(viewer, PlayerAction.RECIPES, true))
            items.add(pm.tile("restore-recipes", lang.ref("player.restore-recipes")).onClick(a -> pm.withOnline(a, id, t -> pm.answer(a, pm.plugin.playerActions().restoreRecipes(a.player(), t)))));
        if (on && pm.shown(viewer, PlayerAction.RECIPES, true)) items.add(pm.formTile(v, PlayerAction.RECIPES, lang.ref("player.recipes")));
        if (on && pm.shown(viewer, PlayerAction.ADVANCEMENTS, true)) items.add(pm.formTile(v, PlayerAction.ADVANCEMENTS, lang.ref("player.advancements")));
        if (on && pm.shown(viewer, PlayerAction.CLEAR, true)) items.add(pm.formTile(v, PlayerAction.CLEAR, lang.ref("player.clear")));
        if (on && pm.shown(viewer, PlayerAction.KILL, true)) items.add(pm.formTile(v, PlayerAction.KILL, lang.ref("player.kill")));
        if (!items.isEmpty()) right.child(pm.group(ctx, "player.group-items")).child(Ui.grid(4).gap(4).children(items.toArray(Ui.Element[]::new)));

        List<Ui.Element<?>> mod = new ArrayList<>();
        if (on && pm.shown(viewer, PlayerAction.KICK, true)) mod.add(pm.formTile(v, PlayerAction.KICK, lang.ref("player.kick")).disabled(viewer.getUniqueId().equals(id)));
        boolean banned = off.isBanned();
        if (!banned && pm.shown(viewer, PlayerAction.BAN, on)) mod.add(pm.formTile(v, PlayerAction.BAN, lang.ref("player.ban")).disabled(viewer.getUniqueId().equals(id)));
        if (banned && pm.shown(viewer, PlayerAction.UNBAN, on))
            mod.add(pm.tile("unban", lang.ref("player.unban")).onClick(a -> pm.answer(a, pm.plugin.playerActions().unban(a.player(), Bukkit.getOfflinePlayer(id), name))));
        if (pm.shown(viewer, PlayerAction.WHITELIST, on)) {
            boolean listed = off.isWhitelisted();
            mod.add(pm.tile("whitelist", lang.ref(listed ? "player.whitelist-on" : "player.whitelist-off"))
                    .onClick(a -> pm.answer(a, pm.plugin.playerActions().whitelist(a.player(), Bukkit.getOfflinePlayer(id), name, !Bukkit.getOfflinePlayer(id).isWhitelisted()))));
        }
        if (on && pm.shown(viewer, PlayerAction.TRANSFER, true) && pm.plugin.moveForms().transferAvailable())
            mod.add(pm.formTile(v, PlayerAction.TRANSFER, lang.ref("entries.transfer")));
        if (pm.plugin.chatMute(viewer))
            mod.add(pm.tile("mute", lang.ref("player.mute")).tooltip(lang.ref("player.mute-hint"))
                    .onClick(a -> { a.closeAndThen(p -> p.performCommand("mute")); return Result.ok(); }));
        if (!mod.isEmpty()) right.child(pm.group(ctx, "player.group-moderation")).child(Ui.grid(4).gap(4).children(mod.toArray(Ui.Element[]::new)));

        right.child(Look.small(Ui.text(ctx.text(on ? "player.note" : "player.offline-note", "player", name)).style(Ui.TextStyle.MUTED).maxLines(2)));
        if (move.isEmpty() && items.isEmpty() && mod.isEmpty() && !(on && pm.shown(viewer, PlayerAction.GAMEMODE, true)))
            right.child(Ui.text(ctx.text("menu.nothing")).style(Ui.TextStyle.MUTED));
    }
}
