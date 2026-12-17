package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.actions.ActionPreview;
import Vystorm.vystorm_core.actions.ActionResult;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.panel.PanelAction;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import java.util.UUID;
import java.util.function.BiFunction;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

/** The action forms of {@link PlayerMenu}: form tiles, the open form and its reason field. Server thread only. */
final class PlayerForms {
    private final PlayerMenu pm;

    PlayerForms(PlayerMenu pm) { this.pm = pm; }

    /** A tile that opens its form; danger tiles are red, the open one is highlighted. */
    Ui.Button formTile(ControlState.View v, PlayerAction a, Object label) {
        Ui.Button b = pm.tile("tile-" + a.form, label);
        // as in the mock-up: danger tiles stay red-outlined also while their form is open; the open one of the others is gold
        if (a.danger) Look.danger(b); else if (a.form.equals(v.form)) Look.chosen(b);
        return b.onClick(x -> {
            ControlState.View view = pm.plugin.state().of(x.player().getUniqueId());
            view.form = a.form.equals(view.form) ? null : a.form;
            view.notice = null;
            x.refresh();
            return Result.ok();
        });
    }

    Result withOnline(PanelAction a, UUID id, java.util.function.Function<Player, Result> then) {
        Player t = PlayerMenu.online(id);
        if (t == null || !t.isOnline()) return pm.answer(a, ActionResult.failed(pm.plugin.lang().plain(a.player(), "player.refused.offline", "player", pm.plugin.state().of(a.player().getUniqueId()).targetName)));
        return then.apply(t);
    }

    /** Go to and Spectate move the admin away: the screen closes first; the result goes to chat. */
    Result moveAway(PanelAction a, UUID id, BiFunction<Player, Player, ActionResult> action) {
        return pm.withOnline(a, id, t -> {
            a.closeAndThen(p -> {
                Player target = PlayerMenu.online(id);
                ActionResult r = target == null ? ActionResult.failed(pm.plugin.lang().plain(p, "player.refused.offline", "player", pm.plugin.state().of(p.getUniqueId()).targetName))
                        : action.apply(p, target);
                if (!r.isOk()) {
                    p.sendMessage(LogLines.clean(r.message().isEmpty() ? pm.plugin.lang().plain(p, "result." + r.code()) : r.message()));
                    pm.reopen(p);
                } else pm.plugin.lang().send(p, "player.moved", "player", pm.plugin.state().of(p.getUniqueId()).targetName);
            });
            return Result.ok();
        });
    }

    Ui.Element<?> form(PanelContext ctx, ControlState.View v, OfflinePlayer off, Player online, String name, ActionPreview preview) {
        Lang lang = pm.plugin.lang();
        PlayerAction a = PlayerAction.ofForm(v.form);
        Ui.Section s = Look.framed(Ui.section(ctx.text(a.texts() + "form." + v.form, "player", name)).variant(a.danger ? Ui.Variant.ERROR : Ui.Variant.CARD));
        s.id("form");
        if (a.items()) {
            new ItemForms(pm.plugin).fill(ctx, s, a, v, online, name);
            if (preview == null) return s;
        }
        if (a.entries()) pm.plugin.moveForms().fill(ctx, s, a, v, online, name);
        switch (a) {
            case BAN -> {
                Ui.Select d = Look.inlineChips(Ui.select("ban-duration", lang.ref("player.duration")));
                for (String k : PlayerActions.DURATIONS) d.option(k, lang.ref(PlayerActions.durationKey(k)));
                d.value(v.banDuration).onChange((x, value) -> {
                    if (!PlayerActions.DURATIONS.contains(value)) return Result.error("?");
                    pm.plugin.state().of(x.player().getUniqueId()).banDuration = value;
                    x.refresh();
                    return Result.ok();
                });
                s.child(Ui.row().gap(8).children(Look.inline(reason("ban-reason", v.banReason, true)).grow(2), d.grow(3)));
            }
            case KICK -> s.child(Look.inline(reason("kick-reason", v.kickReason, false)));
            case XP -> {
                int level = v.xpLevels < 0 && online != null ? online.getLevel() : Math.max(0, v.xpLevels);
                s.child(Ui.number("xp-levels", lang.ref("player.levels")).range(0, PlayerActions.MAX_LEVEL, 1).value(Math.min(level, PlayerActions.MAX_LEVEL))
                        .onChange((x, value) -> { pm.plugin.state().of(x.player().getUniqueId()).xpLevels = (int) Math.round(value); x.refresh(); return Result.ok(); }));
            }
            case RECIPES, ADVANCEMENTS -> {
                Ui.Select g = Look.inlineChips(Ui.select("grant", lang.ref("player.grant")));
                g.option("all", lang.ref("player.grant-all")).option("none", lang.ref("player.grant-none"));
                g.value("none".equals(v.grant) ? "none" : "all").onChange((x, value) -> {
                    pm.plugin.state().of(x.player().getUniqueId()).grant = "none".equals(value) ? "none" : "all";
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
    Ui.Element<?> entryForm(PanelContext ctx, ControlState.View v, Player online, String name) {
        PlayerAction a = PlayerAction.ofForm(v.form);
        Ui.Section s = Look.framed(Ui.section(ctx.text(a.texts() + "form." + v.form, "player", name)).variant(a.danger ? Ui.Variant.ERROR : Ui.Variant.CARD));
        s.id("form");
        pm.plugin.moveForms().fill(ctx, s, a, v, online, name);
        return s;
    }

    private Ui.Input reason(String id, String value, boolean ban) {
        return Ui.input(id, pm.plugin.lang().ref("player.reason")).value(value).maxLength(100).placeholder(pm.plugin.lang().ref("player.reason-hint"))
                .onChange((x, typed) -> {
                    ControlState.View view = pm.plugin.state().of(x.player().getUniqueId());
                    String clean = LogLines.clean(typed == null ? "" : typed).trim();
                    if (ban) view.banReason = clean; else view.kickReason = clean;
                    x.refresh();
                    return Result.ok();
                });
    }
}
