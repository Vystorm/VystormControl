package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.actions.ActionLogEntry;
import Vystorm.vystorm_core.actions.ActionPreview;
import Vystorm.vystorm_core.actions.ActionResult;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.panel.PanelAction;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import Vystorm.vystorm_core.picker.PickKind;
import Vystorm.vystorm_core.picker.Picked;
import Vystorm.vystorm_core.picker.WorldPick;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.entity.Player;

/** The time, weather, difficulty, border, spawn and log tabs of {@link WorldMenu}. Server thread only. */
final class WorldTabs {
    private final WorldMenu wm;

    WorldTabs(WorldMenu wm) { this.wm = wm; }

    Ui.Element<?>[] time(PanelContext ctx, World w) {
        Lang lang = wm.plugin.lang();
        String managed = wm.plugin.worlds().managed(w.getName()).get(WorldsLink.Aspect.TIME);
        if (managed != null) return wm.withLast(ctx, w, new ArrayList<>(List.of(wm.managedBox(ctx, w, WorldsLink.Aspect.TIME, managed))));
        Ui.Box tiles = Ui.row().gap(4);
        for (String t : List.of("day", "noon", "sunset", "night", "midnight"))
            tiles.child(Ui.button("time-" + t).label(lang.ref("time." + t)).onClick(a -> wm.answer(a, wm.plugin.actions().time(a.player(), w, wm.TIMES.get(t)))));
        long now = w.getTime();
        // with an own day length the rule stays off and the driver's own stop is shown (0.5.0)
        Object clock = wm.plugin.dayLength() != null ? wm.plugin.dayLength().clockRuns(w) : wm.plugin.core().compat().gameRules().value(w, "advance_time").orElse(Boolean.TRUE);
        Ui.Section s = Ui.section(lang.ref("time.title")).list()
                .child(Ui.text(ctx.text("time.now", "ticks", now, "clock", WorldActions.fmt(now / 1000.0 + 6 >= 24 ? now / 1000.0 - 18 : now / 1000.0 + 6))))
                .child(tiles)
                .child(Ui.slider("time-exact", lang.ref("time.exact")).range(0, 23900, 100).value(now / 100 * 100).format("{v}")
                        .onChange((a, value) -> wm.answer(a, wm.plugin.actions().time(a.player(), w, Math.round(value)))))
                .child(Look.asSwitch(Ui.toggle("clock", lang.ref("time.clock"))).description(lang.ref("time.clock-desc")).value(Boolean.TRUE.equals(clock))
                        .disabled(!wm.may(ctx.player(), Section.CLOCK))
                        .onChange((a, value) -> wm.answer(a, wm.plugin.actions().clock(a.player(), w, value))));
        Ui.Section length = wm.durations.dayLength(ctx, w);
        Ui.Section dayMoon = wm.sky.dayMoon(ctx, w), sleep = wm.sky.sleep(ctx, w), all = wm.sky.allWorlds(ctx, w);
        // two columns: time + day and moon | day length + sleep + all worlds; the cards scroll, the page does not (0.5.0)
        if (Look.on()) return wm.withLast(ctx, w, new ArrayList<>(List.of(WorldMenu.columns("time-cards", List.of(s, dayMoon), List.of(length, sleep, all)))));
        return wm.withLast(ctx, w, new ArrayList<>(List.of(s, dayMoon, length, sleep, all)));
    }

    Ui.Element<?>[] weather(PanelContext ctx, ControlState.View v, World w) {
        Lang lang = wm.plugin.lang();
        String managed = wm.plugin.worlds().managed(w.getName()).get(WorldsLink.Aspect.WEATHER);
        if (managed != null) return wm.withLast(ctx, w, new ArrayList<>(List.of(wm.managedBox(ctx, w, WorldsLink.Aspect.WEATHER, managed))));
        String now = DurationActions.weather(w);
        Ui.Select duration = Ui.select("duration", lang.ref("weather.duration")).segmented();
        for (int d : WorldMenu.DURATIONS) duration.option(Integer.toString(d), ctx.text("weather.minutes", "minutes", d / 60));
        duration.value(Integer.toString(v.weatherSeconds)).onChange((a, value) -> {
            int secs;
            try { secs = Integer.parseInt(value); } catch (NumberFormatException bad) { return Result.error("?"); }
            if (!WorldMenu.DURATIONS.contains(secs)) return Result.error("?");
            wm.plugin.state().of(a.player().getUniqueId()).weatherSeconds = secs;
            a.refresh();
            return Result.ok();
        });
        Ui.Box tiles = Ui.row().gap(4);
        for (String t : WorldActions.WEATHERS)
            tiles.child(Ui.button("weather-" + t).label(lang.ref("weather." + t)).onClick(a -> wm.answer(a,
                    wm.plugin.actions().weather(a.player(), w, t, wm.plugin.state().of(a.player().getUniqueId()).weatherSeconds))));
        int left = DurationActions.remaining(w);
        Ui.Section set = Ui.section(lang.ref("weather.title")).list()
                .child(Ui.text(ctx.text("weather.now", "weather", ctx.text("weather." + now), "seconds", left / 20)))
                .child(duration).child(tiles);
        Ui.Section remaining = wm.durations.weatherTime(ctx, w);
        Ui.Section cycle = wm.sky.cycle(ctx, v, w), lengths = wm.sky.lengths(ctx, w), lightning = wm.sky.lightning(ctx, v, w);
        // two columns: set the weather + cycle and thunder | remaining time + lengths + lightning; the cards scroll (0.5.0)
        if (Look.on()) return wm.withLast(ctx, w, new ArrayList<>(List.of(WorldMenu.columns("weather-cards", List.of(set, cycle), List.of(remaining, lengths, lightning)))));
        return wm.withLast(ctx, w, new ArrayList<>(List.of(set, cycle, remaining, lengths, lightning)));
    }

    Ui.Element<?>[] difficulty(PanelContext ctx, World w) {
        Lang lang = wm.plugin.lang();
        List<Ui.Element<?>> out = new ArrayList<>();
        String managed = wm.plugin.worlds().managed(w.getName()).get(WorldsLink.Aspect.DIFFICULTY);
        if (managed != null) out.add(wm.managedBox(ctx, w, WorldsLink.Aspect.DIFFICULTY, managed));
        else {
            Ui.Select d = Ui.select("difficulty", lang.ref("vanilla-difficulty.label")).segmented();
            for (Difficulty x : Difficulty.values()) d.option(x.name().toLowerCase(Locale.ROOT), lang.ref("vanilla-difficulty." + x.name().toLowerCase(Locale.ROOT)));
            d.value(w.getDifficulty().name().toLowerCase(Locale.ROOT)).onChange((a, value) -> {
                Difficulty chosen = WorldMenu.parse(Difficulty.class, value);
                return chosen == null ? Result.error("?") : wm.answer(a, wm.plugin.actions().difficulty(a.player(), w, chosen));
            });
            out.add(WorldMenu.card(Ui.section(lang.ref("vanilla-difficulty.title")).list().child(d)
                    .child(Ui.text(ctx.text(w.isHardcore() ? "vanilla-difficulty.hardcore-on" : "vanilla-difficulty.hardcore-off")).style(Ui.TextStyle.MUTED))
                    .child(Ui.text(ctx.text("vanilla-difficulty.command-note")).style(Ui.TextStyle.MUTED))));
        }
        Ui.Element<?> perPlayer = perPlayer(ctx, w);
        if (perPlayer != null) out.add(WorldMenu.card(perPlayer));
        return wm.withLast(ctx, w, out);
    }

    /**
     * "Difficulty per player": the part's own page and, for holders of vystormdifficulty.admin, its settings and the
     * online players with their choice (read only; the later player menu hooks in at {@link PerPlayer#rows}). While the
     * standalone plugin still runs, the old hint that opens its /difficulty.
     */
    private Ui.Element<?> perPlayer(PanelContext ctx, World w) {
        Lang lang = wm.plugin.lang();
        Player viewer = ctx.player();
        var part = wm.plugin.difficulty();
        if (part == null) {
            if (!wm.plugin.standaloneDifficulty()) return null;
            return Ui.section(lang.ref("vanilla-difficulty.per-player")).list().child(Ui.text(ctx.text("vanilla-difficulty.plugin-hint")))
                    .child(Ui.button("difficulty-plugin").label(lang.ref("vanilla-difficulty.open-plugin")).onClick(a -> { a.closeAndThen(pl -> pl.performCommand("difficulty")); return Result.ok(); }));
        }
        var section = Ui.section(lang.ref("vanilla-difficulty.per-player")).list();
        if (!part.switchedOn()) return section.child(Ui.text(ctx.text("vanilla-difficulty.part-off")).style(Ui.TextStyle.MUTED));
        section.child(Ui.text(ctx.text("vanilla-difficulty.part-hint")).style(Ui.TextStyle.MUTED))
                .child(Ui.button("difficulty-page").label(lang.ref("vanilla-difficulty.open-plugin")).primary()
                        .onClick(a -> { a.closeAndThen(part::openPage); return Result.ok(); }));
        if (!PerPlayer.admin(viewer)) return section;
        section.child(Ui.button("difficulty-admin").label(lang.ref("vanilla-difficulty.open-admin"))
                .onClick(a -> { a.closeAndThen(pl -> part.openAdminPage(pl, w.getName())); return Result.ok(); }));
        var rows = PerPlayer.rows(wm.plugin, viewer);
        if (rows.isEmpty()) section.child(Ui.text(ctx.text("vanilla-difficulty.nobody")).style(Ui.TextStyle.MUTED));
        else {
            Ui.Kv kv = Look.valuesRight(Ui.kv());
            for (String[] r : rows) kv.row(r[0], r[1]);
            section.child(Ui.text(ctx.text("vanilla-difficulty.players"))).child(kv);
        }
        return section;
    }

    Ui.Element<?>[] border(PanelContext ctx, ControlState.View v, World w) {
        Lang lang = wm.plugin.lang();
        String managed = wm.plugin.worlds().managed(w.getName()).get(WorldsLink.Aspect.BORDER);
        if (managed != null) return wm.withLast(ctx, w, new ArrayList<>(List.of(wm.managedBox(ctx, w, WorldsLink.Aspect.BORDER, managed))));
        WorldBorder b = w.getWorldBorder();
        double size = v.borderSize > 0 ? v.borderSize : Math.round(b.getSize());
        Ui.Kv now = Look.valuesRight(Ui.kv()).row(lang.ref("border.size"), WorldActions.fmt(Math.round(b.getSize())))
                .row(lang.ref("border.center"), WorldActions.fmt(b.getCenter().getX()) + " " + WorldActions.fmt(b.getCenter().getZ()))
                .row(lang.ref("border.warning"), b.getWarningDistance() + " / " + b.getWarningTime() + " s")
                .row(lang.ref("border.damage"), WorldActions.fmt(b.getDamageAmount()) + " / " + WorldActions.fmt(b.getDamageBuffer()));
        ActionPreview preview = wm.plugin.actions().borderSizePreview(ctx.player(), w, size, v.borderSeconds);
        long secs = v.borderSeconds;
        Ui.Button apply = Ui.button("border-apply").label(lang.ref("border.apply"))
                .onClick(a -> wm.confirmed(a, (pl, ok) -> wm.plugin.actions().borderSize(pl, w, size, secs, ok)));
        if (preview.confirm()) Look.danger(apply); else apply.primary();
        // the size reaches 59,999,968: a number field would have more steps than Core's schema allows, so it is typed
        Ui.Section resize = Ui.section(lang.ref("border.resize")).list()
                .child(Ui.input("border-size", lang.ref("border.new-size")).chars(Ui.Chars.INTEGER).maxLength(8).value(WorldActions.fmt(size))
                        .onChange((a, value) -> {
                            double typed;
                            try { typed = Double.parseDouble(value == null ? "" : value.trim()); } catch (NumberFormatException bad) { return Result.error(lang.plain(a.player(), "border.bad-size")); }
                            if (!(typed >= 1 && typed <= WorldActions.MAX_BORDER)) return Result.error(lang.plain(a.player(), "border.bad-size"));
                            wm.plugin.state().of(a.player().getUniqueId()).borderSize = typed;
                            a.refresh();
                            return Result.ok();
                        }))
                .child(Ui.number("border-seconds", lang.ref("border.over")).range(0, 86_400, 1).value(v.borderSeconds)
                        .onChange((a, value) -> { wm.plugin.state().of(a.player().getUniqueId()).borderSeconds = Math.round(value); a.refresh(); return Result.ok(); }))
                .child(Ui.text(preview.text()).style(preview.confirm() ? Ui.TextStyle.WARN : Ui.TextStyle.MUTED))
                .child(apply);
        Ui.Section centre = Ui.section(lang.ref("border.center")).list()
                .child(Ui.buttons(
                        Ui.button("center-here").label(lang.ref("border.center-here")).onClick(a -> {
                            Location l = a.player().getLocation();
                            if (!w.equals(l.getWorld())) return Result.error(lang.plain(a.player(), "spawn.other-world"));
                            double x = l.getBlockX() + 0.5, z = l.getBlockZ() + 0.5;
                            return wm.confirmed(a, (pl, ok) -> wm.plugin.actions().borderCenter(pl, w, x, z, ok));
                        }),
                        Ui.button("center-pick").label(lang.ref("border.center-pick")).onClick(a -> pick(a, w, (pl, at) -> wm.plugin.actions().borderCenter(pl, w, at.getX(), at.getZ(), false),
                                (pl, at) -> wm.askConfirm(pl, (p2, ok) -> wm.plugin.actions().borderCenter(p2, w, at.getX(), at.getZ(), ok))))));
        double[] warn = WorldMenu.numberRange(0, Integer.MAX_VALUE, b.getWarningDistance());
        Ui.Section rest = Ui.section(lang.ref("border.more")).list()
                .child(Ui.number("warn-distance", lang.ref("border.warn-distance")).range(warn[0], warn[1], warn[2]).value(b.getWarningDistance())
                        .onChange((a, value) -> wm.answer(a, wm.plugin.actions().borderWarning(a.player(), w, (int) Math.round(value), b.getWarningTime()))))
                .child(Ui.number("warn-time", lang.ref("border.warn-time")).range(0, 86_400, 1).value(b.getWarningTime())
                        .onChange((a, value) -> wm.answer(a, wm.plugin.actions().borderWarning(a.player(), w, b.getWarningDistance(), (int) Math.round(value)))))
                .child(Ui.number("damage", lang.ref("border.damage-amount")).range(0, 100, 0.1).decimals(1).value(b.getDamageAmount())
                        .onChange((a, value) -> wm.answer(a, wm.plugin.actions().borderDamage(a.player(), w, value, b.getDamageBuffer()))))
                .child(Ui.number("buffer", lang.ref("border.damage-buffer")).range(0, 1000, 1).value(b.getDamageBuffer())
                        .onChange((a, value) -> wm.answer(a, wm.plugin.actions().borderDamage(a.player(), w, b.getDamageAmount(), value))));
        if (Look.on()) {   // two columns: now + resize | centre + more
            return wm.withLast(ctx, w, new ArrayList<>(List.of(Ui.row().gap(8).children(
                    Ui.col().gap(4).grow(1).children(WorldMenu.card(now), WorldMenu.card(resize)),
                    Ui.col().gap(4).grow(1).children(WorldMenu.card(centre), WorldMenu.card(rest))))));
        }
        return wm.withLast(ctx, w, new ArrayList<>(List.of(now, resize, centre, rest)));
    }

    Result pick(PanelAction a, World w, java.util.function.BiFunction<Player, Location, ActionResult> then) { return pick(a, w, then, null); }

    Result pick(PanelAction a, World w, java.util.function.BiFunction<Player, Location, ActionResult> then,
                        java.util.function.BiConsumer<Player, Location> needsConfirm) {
        WorldPick pick = WorldPick.builder(wm.plugin.lang().ref("pick.title")).target(PickKind.POSITION).reach(64)
                .worlds(x -> x.equals(w))
                .onPick((viewer, c) -> {
                    if (!(c.target() instanceof Picked.Position pos)) return Result.error(wm.plugin.lang().plain(viewer, "pick.wrong"));
                    Location at = new Location(w, pos.at().x(), pos.at().y(), pos.at().z(), pos.yaw(), 0);
                    ActionResult r = then.apply(viewer, at);
                    if (r.code().equals(ActionResult.NEEDS_CONFIRM) && needsConfirm != null) {
                        wm.plugin.tasks().entityLater(viewer, 2L, () -> { if (viewer.isOnline()) needsConfirm.accept(viewer, at); });
                        return Result.ok();
                    }
                    wm.plugin.state().of(viewer.getUniqueId()).notice = r.isOk() ? null : r.message();
                    return r.isOk() ? Result.ok(r.message()) : Result.error(r.message());
                }).build();
        return wm.plugin.core().gui().pickers().world(a, pick);
    }

    Ui.Element<?>[] spawn(PanelContext ctx, World w) {
        Lang lang = wm.plugin.lang();
        List<Ui.Element<?>> out = new ArrayList<>();
        if (wm.plugin.portalsSpawn()) out.add(WorldMenu.card(Ui.section(lang.ref("spawn.portals-title")).list().child(Ui.text(ctx.text("spawn.portals")).style(Ui.TextStyle.WARN))
                .child(Ui.button("portals-setspawn").label(lang.ref("spawn.portals-here")).onClick(a -> { a.closeAndThen(pl -> pl.performCommand("vportal setspawn")); return Result.ok(); }))));
        String managed = wm.plugin.worlds().managed(w.getName()).get(WorldsLink.Aspect.SPAWN);
        if (managed != null) out.add(wm.managedBox(ctx, w, WorldsLink.Aspect.SPAWN, managed));
        else {
            Location s = w.getSpawnLocation();
            out.add(WorldMenu.card(Ui.section(lang.ref("spawn.title")).list()
                    .child(Ui.text(ctx.text("spawn.now", "x", s.getBlockX(), "y", s.getBlockY(), "z", s.getBlockZ(), "world", w.getName())))
                    .child(Ui.buttons(
                            Ui.button("spawn-here").label(lang.ref("spawn.here")).primary().onClick(a -> wm.answer(a, wm.plugin.actions().spawn(a.player(), w, a.player().getLocation()))),
                            Ui.button("spawn-pick").label(lang.ref("spawn.pick")).onClick(a -> pick(a, w, (pl, at) -> wm.plugin.actions().spawn(pl, w, at)))))));
        }
        if (wm.may(ctx.player(), Section.DEFAULT_GAME_MODE)) {
            Ui.Select mode = Ui.select("default-mode", lang.ref("spawn.default-mode")).segmented();
            for (GameMode m : List.of(GameMode.SURVIVAL, GameMode.CREATIVE, GameMode.ADVENTURE, GameMode.SPECTATOR))
                mode.option(m.name().toLowerCase(Locale.ROOT), lang.ref("mode." + m.name().toLowerCase(Locale.ROOT)));
            mode.value(Bukkit.getDefaultGameMode().name().toLowerCase(Locale.ROOT))
                    .onChange((a, value) -> {
                        GameMode m = WorldMenu.parse(GameMode.class, value);
                        return m == null ? Result.error("?") : wm.answer(a, wm.plugin.actions().defaultGameMode(a.player(), m));
                    });
            Ui.Section ds = Ui.section(lang.ref("spawn.default-mode")).list().child(mode);
            String enforced = wm.plugin.worlds().managed(w.getName()).get(WorldsLink.Aspect.GAME_MODE);
            if (enforced != null) ds.child(Ui.text(ctx.text("spawn.worlds-mode", "mode", enforced, "world", w.getName())).style(Ui.TextStyle.WARN));
            out.add(WorldMenu.card(ds));
        }
        return wm.withLast(ctx, w, out);
    }

    Ui.Element<?>[] log(PanelContext ctx, World w) {
        List<ActionLogEntry> recent = wm.plugin.core().admin().actions().log(wm.plugin.owner()).recent(12);
        Ui.Table t = Ui.table("log").column("when", wm.plugin.lang().ref("log.when")).column("who", wm.plugin.lang().ref("log.who"))
                .column("what", wm.plugin.lang().ref("log.what")).column("result", wm.plugin.lang().ref("log.result")).empty(wm.plugin.lang().ref("log.empty"));
        int n = 0;
        for (ActionLogEntry e : recent)
            t.row(Ui.row("l" + n++).cell(LogLines.when(e)).cell(e.actorName()).cell(LogLines.what(e)).cell(e.result()));
        // the list scrolls inside its card, the page does not
        return new Ui.Element<?>[]{WorldMenu.card(Look.on() ? Ui.col().scrollY(170).child(t) : t), Ui.text(ctx.text("log.more")).style(Ui.TextStyle.MUTED)};
    }
}
