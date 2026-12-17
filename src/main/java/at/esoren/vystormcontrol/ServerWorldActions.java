package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.actions.ActionPreview;
import Vystorm.vystorm_core.actions.ActionResult;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.ServerTickManager;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** Save, datapack, tick and forceload actions of {@link ServerActions}. Server thread only. */
final class ServerWorldActions {
    private final ServerActions sa;

    ServerWorldActions(ServerActions sa) { this.sa = sa; }

    private volatile Datapacks packs;

    ActionPreview savePreview(CommandSender viewer) {
        return sa.preview(ServerAction.SAVE_ALL).text(sa.t(viewer, "server.saves.action-save", "count", Bukkit.getWorlds().size()))
                .apiCall("Bukkit.savePlayers(); world.save() for each world").command("/save-all").build();
    }

    ActionResult save(CommandSender actor) {
        return sa.run(actor, sa.savePreview(actor), false, "", () -> {
            Bukkit.savePlayers();
            int n = 0;
            for (World w : Bukkit.getWorlds()) { w.save(); n++; }
            return ActionResult.ok(sa.t(actor, "server.saves.saved", "count", n), "", n + " worlds");
        });
    }

    ActionPreview autosavePreview(CommandSender viewer, World w, boolean on) {
        return sa.preview(on ? ServerAction.AUTOSAVE_ON : ServerAction.AUTOSAVE_OFF).world(w.getName())
                .text(sa.t(viewer, "server.saves.action-auto", "world", w.getName(), "before", sa.onOff(viewer, w.isAutoSave()), "after", sa.onOff(viewer, on)))
                .apiCall(w.getName() + ".setAutoSave(" + on + ")").command(on ? "/save-on" : "/save-off").commandNote(sa.t(viewer, "server.saves.auto-note"))
                .change(sa.onOff(viewer, w.isAutoSave()), sa.onOff(viewer, on)).build();
    }

    ActionPreview pausePreview(Player actor, World world) {
        return sa.preview(ServerAction.AUTOSAVE_OFF).world(world.getName()).confirm(true)
                .text(sa.t(actor, "server.saves.pause", "world", world.getName())).change(true, false).build();
    }

    ActionResult pause(Player actor, World world, boolean confirmed) {
        if (!world.isAutoSave()) return ActionResult.failed(sa.t(actor, "server.whitelist.same"));
        return sa.run(actor, sa.pausePreview(actor, world), confirmed, world.getName(), () -> {
            Object token = new Object();
            UUID id = world.getUID();
            sa.plugin.core().tasks().of(sa.plugin.owner(), "autosave").later(5 * 60 * 20L, () -> {
                if (sa.pauses.remove(id, token)) resume(id);
            });
            sa.pauses.put(id, token);
            world.setAutoSave(false);
            return sa.done(actor, true, false);
        });
    }

    private void resume(UUID id) {
        World world = Bukkit.getWorld(id);
        if (world != null && !world.isAutoSave()) world.setAutoSave(true);
    }

    void restorePauses() {
        for (UUID id : sa.pauses.keySet()) resume(id);
        sa.pauses.clear();
    }

    ActionResult autosave(CommandSender actor, World w, boolean on) {
        boolean before = w.isAutoSave();
        if (before == on) return ActionResult.failed(sa.t(actor, "server.whitelist.same"));
        return sa.run(actor, sa.autosavePreview(actor, w, on), false, w.getName(), () -> {
            sa.pauses.remove(w.getUID());
            w.setAutoSave(on);
            return w.isAutoSave() == on ? sa.done(actor, sa.onOff(actor, before), sa.onOff(actor, on)) : ActionResult.failed(sa.t(actor, "player.refused.server"));
        });
    }

    Datapacks packs() {
        Datapacks d = packs;
        if (d == null) packs = d = Datapacks.detect();
        return d;
    }

    /** Tests and server checks: a stand-in pack list. */
    void packs(Datapacks d) { packs = d; }

    Datapacks.Pack pack(String id) {
        for (Datapacks.Pack p : sa.packs().list()) if (p.id().equals(id)) return p;
        return null;
    }

    ActionPreview datapackPreview(CommandSender viewer, Datapacks.Pack p, boolean on) {
        return sa.preview(ServerAction.DATAPACK).target(p.id())
                .text(sa.t(viewer, on ? "server.datapacks.action-on" : "server.datapacks.action-off", "pack", p.id()))
                .apiCall("Bukkit.getDatapackManager().getPack(" + p.id() + ").setEnabled(" + on + ")")
                .command("/datapack " + (on ? "enable " : "disable ") + Datapacks.quoted(p.id()))
                .change(sa.onOff(viewer, p.enabled()), sa.onOff(viewer, on)).build();
    }

    ActionResult datapack(CommandSender actor, String id, boolean on, boolean confirmed) {
        Datapacks d = sa.packs();
        Datapacks.Pack p = sa.pack(id);
        if (p == null) return ActionResult.failed(sa.t(actor, "server.datapacks.unknown", "pack", id));
        if (!d.canToggle()) return ActionResult.failed(sa.t(actor, "server.datapacks.no-toggle"));
        if (p.enabled() == on) return ActionResult.failed(sa.t(actor, "server.whitelist.same"));
        if (!on && p.locked()) return ActionResult.failed(sa.t(actor, "server.datapacks.required", "pack", id));
        return sa.run(actor, sa.datapackPreview(actor, p, on), confirmed, "", () -> {
            if (!d.set(id, on)) return ActionResult.failed(sa.t(actor, "player.refused.server"));
            ServerTools.forget();
            return sa.done(actor, sa.onOff(actor, !on), sa.onOff(actor, on));
        });
    }

    ActionPreview freezePreview(CommandSender viewer, boolean on) {
        ServerTickManager tm = ServerActions.ticks();
        return sa.preview(ServerAction.TICK_FREEZE).text(sa.t(viewer, on ? "server.tick.action-freeze" : "server.tick.action-unfreeze"))
                .apiCall("Bukkit.getServerTickManager().setFrozen(" + on + ")").command(on ? "/tick freeze" : "/tick unfreeze")
                .change(tm == null ? "" : sa.onOff(viewer, tm.isFrozen()), sa.onOff(viewer, on)).build();
    }

    ActionResult freeze(CommandSender actor, boolean on) {
        ServerTickManager tm = ServerActions.ticks();
        if (tm == null) return ActionResult.failed(sa.t(actor, "server.tick.missing"));
        if (tm.isFrozen() == on) return ActionResult.failed(sa.t(actor, "server.whitelist.same"));
        return sa.run(actor, sa.freezePreview(actor, on), false, "", () -> {
            tm.setFrozen(on);
            return tm.isFrozen() == on ? sa.done(actor, sa.onOff(actor, !on), sa.onOff(actor, on)) : ActionResult.failed(sa.t(actor, "player.refused.server"));
        });
    }

    /** {@code steps} 0 stops a running step. */
    ActionPreview stepPreview(CommandSender viewer, int steps) {
        return sa.preview(ServerAction.TICK_STEP).text(steps == 0 ? sa.t(viewer, "server.tick.action-step-stop") : sa.t(viewer, "server.tick.action-step", "count", steps))
                .apiCall(steps == 0 ? "Bukkit.getServerTickManager().stopStepping()" : "Bukkit.getServerTickManager().stepGameIfFrozen(" + steps + ")")
                .command(steps == 0 ? "/tick step stop" : "/tick step " + steps).change("", steps).build();
    }

    ActionResult step(CommandSender actor, int steps) {
        ServerTickManager tm = ServerActions.ticks();
        if (tm == null) return ActionResult.failed(sa.t(actor, "server.tick.missing"));
        if (steps < 0 || steps > sa.MAX_STEPS) return ActionResult.failed(sa.t(actor, "server.tick.bad-steps", "max", sa.MAX_STEPS));
        if (steps > 0 && !tm.isFrozen()) return ActionResult.failed(sa.t(actor, "server.tick.not-frozen"));
        return sa.run(actor, sa.stepPreview(actor, steps), false, "", () -> {
            boolean ok = steps == 0 ? tm.stopStepping() : tm.stepGameIfFrozen(steps);
            return ok ? sa.done(actor, "", steps) : ActionResult.failed(sa.t(actor, steps == 0 ? "server.tick.not-stepping" : "server.tick.not-frozen"));
        });
    }

    ActionPreview ratePreview(CommandSender viewer, double rate) {
        ServerTickManager tm = ServerActions.ticks();
        String before = tm == null ? "" : sa.rate(tm.getTickRate());
        return sa.preview(ServerAction.TICK_RATE).text(sa.t(viewer, "server.tick.action-rate", "before", before, "after", sa.rate(rate)))
                .apiCall("Bukkit.getServerTickManager().setTickRate(" + sa.rate(rate) + ")").command("/tick rate " + sa.rate(rate)).change(before, sa.rate(rate)).build();
    }

    /** {@code ticks} 0 stops a running sprint (that one does not ask). */
    ActionPreview sprintPreview(CommandSender viewer, int ticks) {
        return sa.preview(ServerAction.TICK_SPRINT).confirm(ticks > 0)
                .text(ticks == 0 ? sa.t(viewer, "server.tick.action-sprint-stop") : sa.t(viewer, "server.tick.action-sprint", "count", ticks, "seconds", ticks / 20))
                .apiCall(ticks == 0 ? "Bukkit.getServerTickManager().stopSprinting()" : "Bukkit.getServerTickManager().requestGameToSprint(" + ticks + ")")
                .command(ticks == 0 ? "/tick sprint stop" : "/tick sprint " + ticks).change("", ticks).build();
    }

    ActionResult sprint(CommandSender actor, int ticks, boolean confirmed) {
        ServerTickManager tm = ServerActions.ticks();
        if (tm == null) return ActionResult.failed(sa.t(actor, "server.tick.missing"));
        if (ticks < 0 || ticks > sa.MAX_SPRINT) return ActionResult.failed(sa.t(actor, "server.tick.bad-steps", "max", sa.MAX_SPRINT));
        return sa.run(actor, sa.sprintPreview(actor, ticks), confirmed, "", () -> {
            if (ticks == 0) return tm.stopSprinting() ? sa.done(actor, "", 0) : ActionResult.failed(sa.t(actor, "server.tick.not-sprinting"));
            tm.requestGameToSprint(ticks);
            return sa.done(actor, "", ticks);
        });
    }

    ActionPreview forceAddPreview(CommandSender viewer, World w, int cx, int cz, boolean add) {
        ServerAction a = add ? ServerAction.FORCELOAD_ADD : ServerAction.FORCELOAD_REMOVE;
        return sa.preview(a).world(w.getName())
                .text(sa.t(viewer, add ? "server.forceload.action-add" : "server.forceload.action-remove", "x", cx, "z", cz, "world", w.getName()))
                .apiCall(w.getName() + ".setChunkForceLoaded(" + cx + ", " + cz + ", " + add + ")")
                .command(sa.plugin.actions().in(w, "forceload " + (add ? "add " : "remove ") + cx * 16 + " " + cz * 16))
                .change(!add, add).build();
    }

    /** Folia: a chunk's force-load flag is set on the thread of its region. */
    private void force(World w, int cx, int cz, boolean add) {
        sa.plugin.tasks().region(w, cx, cz, () -> w.setChunkForceLoaded(cx, cz, add));
    }

    ActionResult forceAdd(CommandSender actor, World w, int cx, int cz, boolean add) {
        if (w.isChunkForceLoaded(cx, cz) == add) return ActionResult.failed(sa.t(actor, add ? "server.forceload.already" : "server.forceload.not-forced", "x", cx, "z", cz));
        return sa.run(actor, sa.forceAddPreview(actor, w, cx, cz, add), false, w.getName(), () -> {
            if (FullMode.folia()) { force(w, cx, cz, add); return sa.done(actor, !add, add); }
            w.setChunkForceLoaded(cx, cz, add);
            return w.isChunkForceLoaded(cx, cz) == add ? sa.done(actor, !add, add) : ActionResult.failed(sa.t(actor, "player.refused.server"));
        });
    }

    ActionPreview forceClearPreview(CommandSender viewer, World w) {
        int n = w.getForceLoadedChunks().size();
        return sa.preview(ServerAction.FORCELOAD_CLEAR).world(w.getName()).text(sa.t(viewer, "server.forceload.action-clear", "count", n, "world", w.getName()))
                .apiCall(w.getName() + ".setChunkForceLoaded(x, z, false) for each").command(sa.plugin.actions().in(w, "forceload remove all")).change(n, 0).build();
    }

    ActionResult forceClear(CommandSender actor, World w, boolean confirmed) {
        int n = w.getForceLoadedChunks().size();
        if (n == 0) return ActionResult.failed(sa.t(actor, "server.forceload.none", "world", w.getName()));
        return sa.run(actor, sa.forceClearPreview(actor, w), confirmed, w.getName(), () -> {
            if (FullMode.folia()) { for (int[] c : ServerActions.forced(w)) force(w, c[0], c[1], false); return sa.done(actor, n, 0); }
            for (int[] c : ServerActions.forced(w)) w.setChunkForceLoaded(c[0], c[1], false);
            int left = w.getForceLoadedChunks().size();
            return left == 0 ? sa.done(actor, n, 0) : ActionResult.failed(sa.t(actor, "player.refused.server"));
        });
    }

    ActionPreview forceAreaPreview(CommandSender viewer, World w, int x1, int z1, int x2, int z2) {
        long n = ServerActions.chunks(x1, z1, x2, z2);
        return sa.preview(ServerAction.FORCELOAD_AREA).world(w.getName())
                .text(sa.t(viewer, "server.forceload.action-area", "count", n, "world", w.getName(), "from", x1 + " " + z1, "to", x2 + " " + z2))
                .apiCall(w.getName() + ".setChunkForceLoaded(x, z, true) for " + n + " chunks")
                .command(sa.plugin.actions().in(w, "forceload add " + x1 + " " + z1 + " " + x2 + " " + z2)).change(w.getForceLoadedChunks().size(), "+" + n).build();
    }

    ActionResult forceArea(CommandSender actor, World w, int x1, int z1, int x2, int z2, boolean confirmed) {
        long n = ServerActions.chunks(x1, z1, x2, z2);
        if (n > ServerActions.MAX_FORCELOAD_AREA) return ActionResult.failed(sa.t(actor, "server.forceload.too-many", "count", n, "max", ServerActions.MAX_FORCELOAD_AREA));
        return sa.run(actor, sa.forceAreaPreview(actor, w, x1, z1, x2, z2), confirmed, w.getName(), () -> {
            int before = w.getForceLoadedChunks().size();
            if (FullMode.folia()) {
                int added = 0;
                for (int cx = Math.floorDiv(Math.min(x1, x2), 16); cx <= Math.floorDiv(Math.max(x1, x2), 16); cx++)
                    for (int cz = Math.floorDiv(Math.min(z1, z2), 16); cz <= Math.floorDiv(Math.max(z1, z2), 16); cz++) {
                        if (!w.isChunkForceLoaded(cx, cz)) added++;
                        force(w, cx, cz, true);
                    }
                return ActionResult.ok(sa.t(actor, "server.forceload.added", "count", added), before, before + added);
            }
            for (int cx = Math.floorDiv(Math.min(x1, x2), 16); cx <= Math.floorDiv(Math.max(x1, x2), 16); cx++)
                for (int cz = Math.floorDiv(Math.min(z1, z2), 16); cz <= Math.floorDiv(Math.max(z1, z2), 16); cz++) w.setChunkForceLoaded(cx, cz, true);
            int after = w.getForceLoadedChunks().size();
            return ActionResult.ok(sa.t(actor, "server.forceload.added", "count", after - before), before, after);
        });
    }

    ActionPreview idlePreview(CommandSender viewer, int minutes) {
        int now = Bukkit.getIdleTimeout();
        return sa.preview(ServerAction.IDLE).text(sa.t(viewer, "server.info.action-idle", "before", sa.idleText(viewer, now), "after", sa.idleText(viewer, minutes)))
                .apiCall("Bukkit.setIdleTimeout(" + minutes + ")").command("/setidletimeout " + minutes).change(now, minutes).build();
    }

    ActionResult idle(CommandSender actor, int minutes) {
        if (minutes < 0 || minutes > sa.MAX_IDLE) return ActionResult.failed(sa.t(actor, "server.info.bad-idle", "max", sa.MAX_IDLE));
        int before = Bukkit.getIdleTimeout();
        return sa.run(actor, sa.idlePreview(actor, minutes), false, "", () -> {
            Bukkit.setIdleTimeout(minutes);
            return Bukkit.getIdleTimeout() == minutes ? sa.done(actor, before, minutes) : ActionResult.failed(sa.t(actor, "player.refused.server"));
        });
    }
}
