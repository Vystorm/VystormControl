package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.actions.ActionPreview;
import Vystorm.vystorm_core.actions.ActionResult;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import org.bukkit.BanEntry;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** Kick, whitelist, ban and pardon actions of {@link ServerActions}. Server thread only. */
final class ServerAccessActions {
    private final ServerActions sa;

    ServerAccessActions(ServerActions sa) { this.sa = sa; }

    /** Kicks those of {@code targets} who are still online (the server may have kicked them itself); returns how many had to go. */
    private int kick(List<Player> targets) {
        for (Player p : targets) if (p.isOnline()) FullMode.runFor(sa.plugin, p, () -> { if (p.isOnline()) p.kickPlayer(sa.t(p, "server.whitelist.kicked")); });
        return targets.size();
    }

    ActionPreview whitelistSwitchPreview(CommandSender viewer, boolean on) {
        boolean enforced = Bukkit.isWhitelistEnforced();
        int kicked = on && enforced ? ServerActions.unlisted().size() : 0;
        String text = on ? (enforced ? sa.t(viewer, "server.whitelist.action-on-enforce", "count", kicked) : sa.t(viewer, "server.whitelist.action-on"))
                : sa.t(viewer, "server.whitelist.action-off");
        return sa.preview(ServerAction.WHITELIST_SWITCH).text(text).confirm(on && enforced)
                .apiCall("Bukkit.setWhitelist(" + on + ")" + (on && enforced ? "; kick " + kicked : "")).command("/whitelist " + (on ? "on" : "off"))
                .change(sa.onOff(viewer, Bukkit.hasWhitelist()), sa.onOff(viewer, on)).build();
    }

    ActionResult whitelistSwitch(CommandSender actor, boolean on, boolean confirmed) {
        boolean before = Bukkit.hasWhitelist();
        if (before == on) return ActionResult.failed(sa.t(actor, on ? "server.whitelist.already-on" : "server.whitelist.already-off"));
        return sa.run(actor, sa.whitelistSwitchPreview(actor, on), confirmed, "", () -> {
            List<Player> leave = on && Bukkit.isWhitelistEnforced() ? ServerActions.unlisted() : List.of();
            Bukkit.setWhitelist(on);
            int kicked = kick(leave);
            return Bukkit.hasWhitelist() == on ? ActionResult.ok(sa.t(actor, "server.whitelist.done", "count", kicked), sa.onOff(actor, before), sa.onOff(actor, on))
                    : ActionResult.failed(sa.t(actor, "player.refused.server"));
        });
    }

    ActionPreview enforcePreview(CommandSender viewer, boolean on) {
        boolean active = Bukkit.hasWhitelist();
        int kicked = on && active ? ServerActions.unlisted().size() : 0;
        return sa.preview(ServerAction.WHITELIST_ENFORCE)
                .text(on ? (active ? sa.t(viewer, "server.whitelist.action-enforce-kick", "count", kicked) : sa.t(viewer, "server.whitelist.action-enforce-on"))
                        : sa.t(viewer, "server.whitelist.action-enforce-off"))
                .confirm(on && active).apiCall("Bukkit.setWhitelistEnforced(" + on + ")").commandNote(sa.t(viewer, "server.whitelist.enforce-note"))
                .change(sa.onOff(viewer, Bukkit.isWhitelistEnforced()), sa.onOff(viewer, on)).build();
    }

    ActionResult enforce(CommandSender actor, boolean on, boolean confirmed) {
        boolean before = Bukkit.isWhitelistEnforced();
        if (before == on) return ActionResult.failed(sa.t(actor, "server.whitelist.same"));
        return sa.run(actor, sa.enforcePreview(actor, on), confirmed, "", () -> {
            List<Player> leave = on && Bukkit.hasWhitelist() ? ServerActions.unlisted() : List.of();
            Bukkit.setWhitelistEnforced(on);
            int kicked = kick(leave);
            return Bukkit.isWhitelistEnforced() == on ? ActionResult.ok(sa.t(actor, "server.whitelist.done", "count", kicked), sa.onOff(actor, before), sa.onOff(actor, on))
                    : ActionResult.failed(sa.t(actor, "player.refused.server"));
        });
    }

    ActionPreview whitelistAddPreview(CommandSender viewer, String name, boolean add) {
        ServerAction a = add ? ServerAction.WHITELIST_ADD : ServerAction.WHITELIST_REMOVE;
        return sa.preview(a).text(sa.t(viewer, add ? "player.action.whitelist-on" : "player.action.whitelist-off", "player", name)).target(name)
                .apiCall(name + ".setWhitelisted(" + add + ")").command("/whitelist " + (add ? "add " : "remove ") + name)
                .change(!add, add).build();
    }

    ActionResult whitelistAdd(CommandSender actor, UUID id, String name, boolean add) {
        OfflinePlayer o = add ? sa.named(id, name) : Bukkit.getOfflinePlayer(id);
        if (o.isWhitelisted() == add) return ActionResult.failed(sa.t(actor, add ? "server.whitelist.listed" : "server.whitelist.not-listed", "player", name));
        return sa.run(actor, sa.whitelistAddPreview(actor, name, add), false, "", () -> {
            o.setWhitelisted(add);
            return o.isWhitelisted() == add ? sa.done(actor, !add, add) : ActionResult.failed(sa.t(actor, "player.refused.server"));
        });
    }

    ActionPreview pardonPreview(CommandSender viewer, ServerActions.Ban b) {
        ServerAction a = b.ip() ? ServerAction.IP_PARDON : ServerAction.BAN_PARDON;
        ActionPreview.Builder p = sa.preview(a).text(sa.t(viewer, b.ip() ? "server.bans.action-pardon-ip" : "player.action.unban", "player", b.shown(), "ip", b.shown()))
                .target(b.shown()).change(sa.until(viewer, b.expires()), sa.t(viewer, "player.banstate.none"));
        if (b.ip()) p.apiCall("ipBanEntry(" + b.shown() + ").remove()").commandNote(sa.t(viewer, "server.bans.ip-note"));
        else p.apiCall("banEntry(" + b.shown() + ").remove()").command("/pardon " + b.shown());
        return p.build();
    }

    ActionResult pardon(CommandSender actor, String key, boolean ip, boolean confirmed) {
        BanEntry<?> e = ServerActions.find(key, ip);
        if (e == null) return ActionResult.failed(sa.t(actor, "server.bans.gone"));
        ServerActions.Ban b = ServerActions.ban(e, ip);
        return sa.run(actor, sa.pardonPreview(actor, b), confirmed, "", () -> {
            e.remove();
            return ServerActions.find(key, ip) == null ? sa.done(actor, sa.until(actor, b.expires()), sa.t(actor, "player.banstate.none")) : ActionResult.failed(sa.t(actor, "player.refused.server"));
        });
    }

    ActionPreview expiryPreview(CommandSender viewer, ServerActions.Ban b, String duration) {
        Duration d = PlayerActions.duration(duration);
        Date to = d == null ? null : Date.from(Instant.now().plus(d));
        ServerAction a = b.ip() ? ServerAction.IP_EXPIRY : ServerAction.BAN_EXPIRY;
        return sa.preview(a).text(sa.t(viewer, "server.bans.action-expiry", "player", b.shown(), "before", sa.until(viewer, b.expires()), "after", sa.until(viewer, to)))
                .target(b.shown()).apiCall((b.ip() ? "ipBanEntry(" : "banEntry(") + b.shown() + ").setExpiration(" + (to == null ? "null" : PlayerActions.until(to.toInstant())) + "); save()")
                .commandNote(sa.t(viewer, b.ip() ? "server.bans.ip-note" : "player.cmd-note.ban-duration"))
                .change(sa.until(viewer, b.expires()), sa.until(viewer, to)).build();
    }

    ActionResult expiry(CommandSender actor, String key, boolean ip, String duration, boolean confirmed) {
        if (!PlayerActions.DURATIONS.contains(duration)) return ActionResult.failed(sa.t(actor, "player.refused.duration"));
        BanEntry<?> e = ServerActions.find(key, ip);
        if (e == null) return ActionResult.failed(sa.t(actor, "server.bans.gone"));
        ServerActions.Ban b = ServerActions.ban(e, ip);
        Duration d = PlayerActions.duration(duration);
        return sa.run(actor, sa.expiryPreview(actor, b, duration), confirmed, "", () -> {
            Date to = d == null ? null : Date.from(Instant.now().plus(d));
            e.setExpiration(to);
            e.save();
            BanEntry<?> after = ServerActions.find(key, ip);
            return after != null && java.util.Objects.equals(after.getExpiration() == null ? null : after.getExpiration().getTime() / 1000, to == null ? null : to.getTime() / 1000)
                    ? sa.done(actor, sa.until(actor, b.expires()), sa.until(actor, to)) : ActionResult.failed(sa.t(actor, "player.refused.server"));
        });
    }
}
