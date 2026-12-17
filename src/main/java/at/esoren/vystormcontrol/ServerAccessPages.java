package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.actions.ActionPreview;
import Vystorm.vystorm_core.actions.ActionResult;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.panel.PanelAction;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import Vystorm.vystorm_core.picker.PickReturn;
import Vystorm.vystorm_core.picker.PickedPlayer;
import Vystorm.vystorm_core.picker.PlayerPick;
import Vystorm.vystorm_core.picker.PlayerSource;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

/** Whitelist and ban pages of {@link ServerMenu}. Server thread only. */
final class ServerAccessPages {
    private final ServerMenu sm;

    ServerAccessPages(ServerMenu sm) { this.sm = sm; }

    Ui.Element<?>[] whitelist(PanelContext ctx, ControlState.View v) {
        Lang lang = sm.plugin.lang();
        Player viewer = ctx.player();
        ServerActions actions = sm.plugin.serverActions();
        boolean on = Bukkit.hasWhitelist(), enforced = Bukkit.isWhitelistEnforced();
        int unlisted = ServerActions.unlisted().size();
        Ui.Toggle sw = Look.asSwitch(Ui.toggle("wl-on", lang.ref("server.whitelist.switch")).description(lang.ref("server.whitelist.switch-desc")).value(on))
                .tooltip(on ? "/whitelist off" : "/whitelist on")
                .onChange((a, value) -> sm.confirmed(a, actions.whitelistSwitchPreview(a.player(), value), (pl, ok) -> actions.whitelistSwitch(pl, value, ok)));
        Ui.Toggle en = Look.asSwitch(Ui.toggle("wl-enforce", lang.ref("server.whitelist.enforce")).description(lang.ref("server.whitelist.enforce-desc")).value(enforced))
                .onChange((a, value) -> sm.confirmed(a, actions.enforcePreview(a.player(), value), (pl, ok) -> actions.enforce(pl, value, ok)));
        Ui.Box state = ServerMenu.card(Ui.col().gap(3)).child(sm.group(ctx, "server.whitelist.state")).child(sw).child(en)
                .child(Ui.text(ctx.text(unlisted == 0 ? "server.whitelist.all-listed" : "server.whitelist.unlisted", "count", unlisted))
                        .style(unlisted > 0 && on && enforced ? Ui.TextStyle.WARN : Ui.TextStyle.MUTED).maxLines(2))
                .child(Ui.button("wl-add").label(lang.ref("server.whitelist.add")).primary().onClick(this::pickForWhitelist))
                .child(Look.small(Ui.text(ctx.text("server.whitelist.note")).style(Ui.TextStyle.MUTED).maxLines(3)));

        List<OfflinePlayer> listed = ServerActions.whitelisted(v.serverSearch);
        Ui.Box list = Ui.col().id("wl-list").gap(2).scrollY(Look.on() ? ServerMenu.LIST_PX : 300);
        if (listed.isEmpty()) list.child(Ui.text(ctx.text(v.serverSearch.isBlank() ? "server.whitelist.empty" : "home.none")).style(Ui.TextStyle.MUTED));
        for (OfflinePlayer o : listed.subList(0, Math.min(ServerMenu.MAX_ROWS, listed.size()))) {
            String name = ServerActions.name(o);
            UUID id = o.getUniqueId();
            Player online = PlayerMenu.online(id);
            String under = online != null && online.isOnline() ? ctx.text("server.whitelist.online") : ctx.text("server.whitelist.offline") + (o.isOp() ? "  |  op" : "");
            list.child(sm.row(Look.head(id, name), name, under, Ui.button("wl-rm-" + id).label(lang.ref("server.whitelist.remove")).tooltip("/whitelist remove " + name)
                    .onClick(a -> sm.answer(a, actions.whitelistAdd(a.player(), id, name, false)))));
        }
        sm.more(ctx, list, listed.size());
        Ui.Box people = ServerMenu.card(Ui.col().gap(2).grow(2)).child(sm.group(ctx, "server.whitelist.list", "count", Bukkit.getWhitelistedPlayers().size())).child(list);
        if (Look.on()) return new Ui.Element<?>[]{Ui.row().gap(8).children(state.grow(1), people)};
        return new Ui.Element<?>[]{state, people};
    }

    /** Core's player picker (online, recent, search: also players who are offline now); the choice goes on the whitelist. */
    private Result pickForWhitelist(PanelAction from) {
        PlayerPick pick = sm.whitelistPick();
        PickReturn after = FullMode.back(sm.plugin, sm::open);
        from.closeAndThen(p -> sm.plugin.core().gui().pickers().players(sm.plugin.owner(), p, pick, after));
        return Result.ok();
    }

    /** The pick of the whitelist's Add (screen and chest): players not on the list yet. */
    PlayerPick whitelistPick() {
        return PlayerPick.builder(sm.plugin.lang().ref("server.whitelist.pick-title"))
                .sources(PlayerSource.ONLINE, PlayerSource.RECENT, PlayerSource.SEARCH).includeSelf(true)
                .filter((viewer, c) -> !Bukkit.getOfflinePlayer(c.id()).isWhitelisted())
                .onPick((admin, picks) -> {
                    if (picks.chosen().isEmpty()) return Result.ok();
                    PickedPlayer c = picks.chosen().getFirst();
                    ActionResult r = sm.plugin.serverActions().whitelistAdd(admin, c.id(), c.name(), true);
                    ControlState.View view = sm.plugin.state().of(admin.getUniqueId());
                    view.notice = r.isOk() ? sm.plugin.lang().plain(admin, "server.whitelist.added", "player", c.name())
                            : r.message().isEmpty() ? sm.plugin.lang().plain(admin, "result." + r.code()) : r.message();
                    return Result.ok();
                }).build();
    }

    Ui.Element<?>[] bans(PanelContext ctx, ControlState.View v) {
        Lang lang = sm.plugin.lang();
        Player viewer = ctx.player();
        ServerActions actions = sm.plugin.serverActions();
        List<Ui.Element<?>> out = new ArrayList<>();
        if (sm.may(viewer, ServerAction.BANLIST)) {
            List<ServerActions.Ban> bans = ServerActions.bans(false, v.serverSearch);
            Ui.Box list = Ui.col().id("ban-list").gap(2).scrollY(Look.on() ? ServerMenu.LIST_PX : 300);
            if (bans.isEmpty()) list.child(Ui.text(ctx.text(v.serverSearch.isBlank() ? "server.bans.empty" : "home.none")).style(Ui.TextStyle.MUTED));
            for (ServerActions.Ban b : bans.subList(0, Math.min(ServerMenu.MAX_ROWS, bans.size()))) list.child(banRow(ctx, v, b));
            sm.more(ctx, list, bans.size());
            out.add(ServerMenu.card(Ui.col().gap(2)).child(sm.group(ctx, "server.bans.players", "count", ServerActions.bans(false, "").size())).child(list));
        }
        if (sm.may(viewer, ServerAction.IP_LIST)) {
            List<ServerActions.Ban> ips = ServerActions.bans(true, v.serverSearch);
            Ui.Box list = Ui.col().id("ip-list").gap(2).scrollY(Look.on() ? 90 : 200);
            if (ips.isEmpty()) list.child(Ui.text(ctx.text("server.bans.ip-empty")).style(Ui.TextStyle.MUTED));
            for (ServerActions.Ban b : ips.subList(0, Math.min(ServerMenu.MAX_ROWS, ips.size()))) list.child(banRow(ctx, v, b));
            sm.more(ctx, list, ips.size());
            out.add(ServerMenu.card(Ui.col().gap(2)).child(sm.group(ctx, "server.bans.ips", "count", ServerActions.bans(true, "").size())).child(list)
                    .child(Look.small(Ui.text(ctx.text("server.bans.ip-masked")).style(Ui.TextStyle.MUTED).maxLines(2))));
        }
        if (("expiry".equals(v.serverForm) || "ip-expiry".equals(v.serverForm))) {
            ServerActions.Ban b = ServerActions.banByKey(v.formKey, "ip-expiry".equals(v.serverForm));
            ActionPreview preview = b == null ? null : actions.expiryPreview(viewer, b, v.expiry);
            if (preview == null) v.serverForm = null;
            else {
                Ui.Select d = Look.inlineChips(Ui.select("expiry-duration", lang.ref("server.bans.new-expiry")));
                for (String k : PlayerActions.DURATIONS) d.option(k, lang.ref(PlayerActions.durationKey(k)));
                d.value(v.expiry).onChange((x, value) -> {
                    if (!PlayerActions.DURATIONS.contains(value)) return Result.error("?");
                    sm.plugin.state().of(x.player().getUniqueId()).expiry = value;
                    x.refresh();
                    return Result.ok();
                });
                Ui.Element<?> form = sm.formCard(ctx, ctx.text("server.bans.form-expiry", "player", b.shown()), b.ip(), preview, d);
                // screen layout: the lists on the left, the form on the right, so the form needs no scrolling
                if (Look.on() && !out.isEmpty())
                    return new Ui.Element<?>[]{Ui.row().gap(8).children(Ui.col().gap(4).grow(3).children(out.toArray(Ui.Element[]::new)), Ui.col().grow(2).child(form))};
                out.add(form);
            }
        }
        if (out.isEmpty()) out.add(Ui.text(ctx.text("menu.nothing")).style(Ui.TextStyle.MUTED));
        return out.toArray(Ui.Element[]::new);
    }

    private Ui.Box banRow(PanelContext ctx, ControlState.View v, ServerActions.Ban b) {
        Lang lang = sm.plugin.lang();
        Player viewer = ctx.player();
        ServerActions actions = sm.plugin.serverActions();
        String key = b.key();
        boolean ip = b.ip();
        String under = ctx.text("server.bans.row", "until", actions.until(viewer, b.expires()), "source", b.source() == null || b.source().isBlank() ? "-" : b.source(),
                "reason", b.reason() == null || b.reason().isBlank() ? "-" : b.reason(), "day", b.created() == null ? "-" : ServerMenu.DAY.format(b.created().toInstant()));
        List<Ui.Element<?>> buttons = new ArrayList<>();
        ServerAction pardon = ip ? ServerAction.IP_PARDON : ServerAction.BAN_PARDON, expiry = ip ? ServerAction.IP_EXPIRY : ServerAction.BAN_EXPIRY;
        String form = ip ? "ip-expiry" : "expiry";
        if (!sm.plugin.hideDenied() || sm.may(viewer, expiry)) {
            Ui.Button e = Ui.button((ip ? "ipx-" : "bx-") + key).label(lang.ref("server.bans.expiry")).disabled(!sm.may(viewer, expiry)).onClick(a -> {
                ControlState.View view = sm.plugin.state().of(a.player().getUniqueId());
                view.serverForm(form, key);
                view.notice = null;
                a.refresh();
                return Result.ok();
            });
            if (form.equals(v.serverForm) && key.equals(v.formKey)) Look.chosen(e);
            buttons.add(e);
        }
        if (!sm.plugin.hideDenied() || sm.may(viewer, pardon)) {
            Ui.Button u = Ui.button((ip ? "ipu-" : "bu-") + key).label(lang.ref("player.unban")).disabled(!sm.may(viewer, pardon))
                    .onClick(a -> sm.confirmed(a, actions.pardonPreview(a.player(), b), (pl, ok) -> actions.pardon(pl, key, ip, ok)));
            if (ip) Look.danger(u); else u.tooltip("/pardon " + b.shown());
            buttons.add(u);
        }
        return sm.row(ip || b.id() == null ? null : Look.head(b.id(), b.shown()), b.shown(), under, buttons.toArray(Ui.Element[]::new));
    }
}
