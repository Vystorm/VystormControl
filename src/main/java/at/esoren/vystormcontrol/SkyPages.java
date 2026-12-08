package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.actions.ActionResult;
import Vystorm.vystorm_core.compat.gamerule.RuleClaim;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.panel.PanelAction;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * The 0.5.0 cards that complete the Time and Weather pages, as screen elements in the approved look (cards, compact
 * number fields, switches at the right edge): on the Time page "Day and moon", "Sleep and phantoms" and "All worlds";
 * on the Weather page "Weather cycle" (with the lock and thunder on its own), "Weather lengths" and "Lightning and
 * fire". Every change goes through {@link SkyActions}; the chest rows are in {@link SkyChest}.
 */
final class SkyPages {
    private final FullMode plugin;

    SkyPages(FullMode plugin) { this.plugin = plugin; }

    private Result answer(PanelAction a, ActionResult r) {
        ControlState.View v = plugin.state().of(a.player().getUniqueId());
        v.notice = r.isOk() ? null : (r.message().isEmpty() ? plugin.lang().plain(a.player(), "result." + r.code()) : r.message());
        if (r.code().equals(ActionResult.NO_PERMISSION)) v.notice = plugin.lang().plain(a.player(), "result.no-permission-node", "node", r.message());
        a.refresh();
        return r.isOk() ? Result.ok(r.message()) : Result.error(v.notice == null ? r.code() : v.notice);
    }

    private boolean may(Player p, List<String> nodes) { return plugin.core().admin().actions().missing(p, nodes) == null; }

    private Ui.Text denied(PanelContext ctx, List<String> nodes) {
        return Ui.text(ctx.text("menu.denied", "node", plugin.core().admin().actions().missing(ctx.player(), nodes))).style(Ui.TextStyle.MUTED).maxLines(2);
    }

    private Optional<Object> rule(World w, String id) {
        try { return plugin.core().compat().gameRules().value(w, id); } catch (RuntimeException | LinkageError unreadable) { return Optional.empty(); }
    }

    /** A switch with its label on the left and the switch at the right edge (screen layout), or a plain toggle. */
    private static Ui.Toggle toggle(String id, Object label, boolean value) { return Look.asSwitch(Ui.toggle(id, label).value(value)); }

    /** "Owned by" badge: another plugin's Core claim on the rule, or Vystorm Insomnia where it runs sleeping. */
    private Ui.Badge owner(PanelContext ctx, World w, String rule, boolean insomniaOwns) {
        try {
            for (RuleClaim c : plugin.core().compat().gameRules().claims().claims(w.getName(), rule))
                if (!c.plugin().equalsIgnoreCase(plugin.owner().getName())) return Look.tinted(Ui.badge(ctx.text("badge.claimed", "plugin", c.plugin())).color(WorldMenu.BLUE));
        } catch (RuntimeException | LinkageError none) { /* older Core */ }
        return insomniaOwns ? Look.tinted(Ui.badge(ctx.text("badge.claimed", "plugin", "Vystorm Insomnia")).color(WorldMenu.BLUE)) : null;
    }

    private static Ui.Box head(Ui.Element<?> text, Ui.Badge badge) {
        Ui.Box row = Ui.row().gap(6).child(text.grow(3));
        if (badge != null) row.child(badge);
        return row;
    }

    // ---- Time page

    /** Day number, "set day", moon phase and the hour steps. */
    Ui.Section dayMoon(PanelContext ctx, World w) {
        Lang lang = plugin.lang();
        Ui.Section s = Ui.section(lang.ref("sky.day-title")).list();
        long full = w.getFullTime();
        Ui.Text now = Ui.text(plugin.sky().dayText(ctx.player(), full)).nowrap();
        if (!DayLength.hasDayCycle(w)) return s.child(now).child(Ui.text(ctx.text("durations.no-cycle", "world", w.getName())).style(Ui.TextStyle.MUTED));
        long day = Sky.dayNumber(full);
        double[] range = WorldMenu.numberRange(1, Sky.MAX_DAY, day);
        // "Day 21, New moon" with the day field at the right edge of the same line
        s.child(Ui.row().gap(6).child(now.grow(3))
                .child(Look.compact(Ui.number("sky-day", Look.on() ? "" : lang.ref("sky.set-day")).range(range[0], range[1], range[2]).value(day)
                        .tooltip(ctx.text("sky.set-day")).onChange((a, value) -> answer(a, plugin.sky().day(a.player(), w, Math.round(value))))).width(72)));
        Ui.Select moon = Ui.select("sky-moon", Look.on() ? "" : lang.ref("sky.moon-label"));
        for (int i = 0; i < Sky.PHASES.size(); i++) moon.option(Integer.toString(i), lang.ref("sky.moon." + Sky.PHASES.get(i)));
        moon.value(Integer.toString(Sky.phase(full))).onChange((a, value) -> {
            int phase;
            try { phase = Integer.parseInt(value); } catch (NumberFormatException bad) { return Result.error("?"); }
            return answer(a, plugin.sky().moon(a.player(), w, phase));
        });
        s.child(Look.on() ? Ui.row().gap(6).child(Ui.text(ctx.text("sky.moon-label")).style(Ui.TextStyle.MUTED).nowrap().width(40)).child(moon.grow(3)) : moon);
        Ui.Box steps = Ui.row().gap(4);
        for (int h : Sky.STEPS)
            steps.child(Ui.button("sky-step-" + (h < 0 ? "m" : "p") + Math.abs(h)).label(ctx.text(h < 0 ? "sky.minus-hours" : "sky.plus-hours", "hours", Math.abs(h)))
                    .tooltip(ctx.text("sky.step-hint")).grow(1).onClick(a -> answer(a, plugin.sky().step(a.player(), w, h))));
        s.child(steps);
        return s;
    }

    /** players_sleeping_percentage, "sleeping skips the night" and phantoms. */
    Ui.Section sleep(PanelContext ctx, World w) {
        Lang lang = plugin.lang();
        Player p = ctx.player();
        Ui.Section s = Ui.section(lang.ref("sky.sleep-title")).list();
        boolean allowed = may(p, SkyActions.TIME_RULES);
        Optional<Object> pct = rule(w, DayLength.SLEEP_PERCENT);
        if (pct.isPresent()) {
            int percentage = pct.get() instanceof Number n ? n.intValue() : 100;
            boolean skips = Sky.skips(percentage);
            Ui.Badge badge = owner(ctx, w, DayLength.SLEEP_PERCENT, DayLength.insomnia(w));
            s.child(head(Ui.text(ctx.text(skips ? "sky.sleep-now" : "sky.sleep-never", "percent", percentage)).maxLines(2), badge));
            s.child(toggle("sky-skips", lang.ref("sky.skips"), skips).disabled(!allowed)
                    .onChange((a, value) -> answer(a, plugin.sky().sleepSkips(a.player(), w, value))));
            Ui.Box row = Ui.row().gap(6).child(Ui.text(ctx.text("sky.percent")).style(Ui.TextStyle.MUTED).maxLines(2).grow(3))
                    .child(Look.compact(Ui.number("sky-sleep-percent", Look.on() ? "" : lang.ref("sky.percent")).range(0, 100, 1).value(Sky.shownPercentage(percentage))
                            .disabled(!allowed || !skips).onChange((a, value) -> answer(a, plugin.sky().sleepPercent(a.player(), w, (int) Math.round(value))))).width(64));
            s.child(row);
        }
        Optional<Object> phantoms = rule(w, SkyActions.SPAWN_PHANTOMS);
        if (phantoms.isPresent()) {
            Ui.Badge badge = owner(ctx, w, SkyActions.SPAWN_PHANTOMS, false);
            Ui.Toggle t = toggle("sky-phantoms", lang.ref("sky.phantoms"), Boolean.TRUE.equals(phantoms.get())).tooltip(lang.ref("sky.phantoms-desc")).disabled(!allowed)
                    .onChange((a, value) -> answer(a, plugin.sky().phantoms(a.player(), w, value)));
            s.child(badge == null ? t : Ui.row().gap(6).child(t.grow(3)).child(badge));
        }
        if (!allowed) s.child(denied(ctx, SkyActions.TIME_RULES));
        return s;
    }

    /** Time and day length to all worlds, and the time sync with this world as source. */
    Ui.Section allWorlds(PanelContext ctx, World w) {
        Lang lang = plugin.lang();
        Player p = ctx.player();
        Ui.Section s = Ui.section(lang.ref("sky.all-title")).list();
        if (!DayLength.hasDayCycle(w)) return s.child(Ui.text(ctx.text("durations.no-cycle", "world", w.getName())).style(Ui.TextStyle.MUTED));
        s.child(Ui.row().gap(4).children(
                Ui.button("sky-all-time").label(lang.ref("sky.all-time")).tooltip(ctx.text("sky.all-time-hint", "world", w.getName())).grow(1)
                        .confirm(lang.ref("sky.all-time"), ctx.text("sky.all-time-hint", "world", w.getName()))
                        .onClick(a -> answer(a, plugin.sky().allTime(a.player(), w))),
                Ui.button("sky-all-daylength").label(lang.ref("sky.all-daylength")).grow(1).disabled(plugin.dayLength() == null || !may(p, DurationActions.DAY_LENGTH_NODES))
                        .confirm(lang.ref("sky.all-daylength"), ctx.text("sky.all-daylength-hint", "world", w.getName()))
                        .onClick(a -> answer(a, plugin.sky().allDayLength(a.player(), w)))));
        TimeSync sync = plugin.timeSync();
        if (sync != null) {
            String source = sync.source();
            boolean mine = w.getName().equals(source);
            s.child(toggle("sky-sync", ctx.text("sky.sync", "world", w.getName()), mine)
                    .onChange((a, value) -> answer(a, plugin.sky().sync(a.player(), w, value))));
            String note;
            if (source != null && !mine) note = ctx.text("sky.sync-other", "world", source);
            else {
                List<String> left = new ArrayList<>();
                for (World o : Bukkit.getWorlds()) {
                    String why = sync.skip(o, w.getName());
                    if (why != null && !why.equals("source") && !why.equals("no-clock")) left.add(o.getName());
                }
                note = left.isEmpty() ? ctx.text("sky.sync-note") : ctx.text("sky.sync-left", "worlds", String.join(", ", left));
            }
            s.child(Look.small(Ui.text(note).style(Ui.TextStyle.MUTED)).maxLines(3));
        }
        return s;
    }

    // ---- Weather page

    /** advance_weather, "lock this weather", thunder on its own with its remaining time. */
    Ui.Section cycle(PanelContext ctx, ControlState.View v, World w) {
        Lang lang = plugin.lang();
        Player p = ctx.player();
        Ui.Section s = Ui.section(lang.ref("sky.cycle-title")).list();
        boolean allowed = may(p, SkyActions.WEATHER_RULES);
        Optional<Object> cycle = rule(w, DayLength.WEATHER_CYCLE);
        if (cycle.isPresent()) {
            Ui.Badge badge = owner(ctx, w, DayLength.WEATHER_CYCLE, false);
            Ui.Toggle t = toggle("sky-cycle", lang.ref("sky.cycle"), Boolean.TRUE.equals(cycle.get())).tooltip(lang.ref("sky.cycle-desc")).disabled(!allowed)
                    .onChange((a, value) -> answer(a, plugin.sky().cycle(a.player(), w, value)));
            s.child(badge == null ? t : Ui.row().gap(6).child(t.grow(3)).child(badge));
        }
        Ui.Box lock = Ui.row().gap(4).child(Ui.text(ctx.text("sky.lock")).style(Ui.TextStyle.MUTED).nowrap().width(48));
        for (String k : WorldActions.WEATHERS)
            lock.child(Ui.button("sky-lock-" + k).label(lang.ref("weather." + k)).grow(1).disabled(!allowed).tooltip(ctx.text("sky.lock-hint"))
                    .onClick(a -> answer(a, plugin.sky().lock(a.player(), w, k, plugin.state().of(a.player().getUniqueId()).weatherSeconds))));
        s.child(lock);
        boolean thundering = w.isThundering();
        // one line: "Thunder for 2:30 more" with its switch, then -5 / +5 min of thunder's own time
        Ui.Box thunder = Ui.row().gap(4).child(toggle("sky-thunder", ctx.text(thundering ? "sky.thunder-left" : "sky.thunder-wait",
                        "time", DayClock.clock(w.getThunderDuration())), thundering).tooltip(lang.ref("sky.thunder"))
                .onChange((a, value) -> answer(a, plugin.sky().thunder(a.player(), w, value))).grow(3));
        for (int d : SkyActions.THUNDER_STEPS)
            thunder.child(Ui.button("sky-thunder" + (d < 0 ? "-m" : "-p") + Math.abs(d)).label(ctx.text(d < 0 ? "durations.minus" : "durations.plus", "minutes", Math.abs(d) / 60))
                    .tooltip(ctx.text("sky.thunder")).onClick(a -> answer(a, plugin.sky().thunderBy(a.player(), w, d))));
        s.child(thunder);
        if (!allowed) s.child(denied(ctx, SkyActions.WEATHER_RULES));
        return s;
    }

    /** Own min..max minutes for clear, rain and thunder; vanilla's shown beside them. */
    Ui.Section lengths(PanelContext ctx, World w) {
        Lang lang = plugin.lang();
        Ui.Section s = Ui.section(lang.ref("sky.lengths-title")).list();
        WeatherLengths wl = plugin.weatherLengths();
        if (wl == null) return s.child(Ui.text(ctx.text("result.failed")).style(Ui.TextStyle.MUTED));
        Map<Sky.Kind, Sky.Range> now = wl.ranges(w);
        for (Sky.Kind k : Sky.Kind.values()) {
            Sky.Range r = now.get(k);
            Ui.Box row = Ui.row().gap(4)
                    .child(Ui.text(ctx.text("weather." + k.key())).nowrap().width(52))
                    .child(field(w, k, true, r.min()))
                    .child(Ui.text("-").style(Ui.TextStyle.MUTED).nowrap().width(8))
                    .child(field(w, k, false, r.max()))
                    .child(Look.small(Ui.text(ctx.text("sky.vanilla-range", "range", Sky.show(Sky.VANILLA.get(k)))).style(Ui.TextStyle.MUTED)).nowrap().grow(2));
            s.child(row);
        }
        s.child(Ui.button("sky-len-vanilla").label(lang.ref("sky.lengths-vanilla")).disabled(!wl.custom(w))
                .onClick(a -> answer(a, plugin.sky().lengthsVanilla(a.player(), w))));
        s.child(Look.small(Ui.text(ctx.text("sky.lengths-note")).style(Ui.TextStyle.MUTED)).maxLines(3));
        return s;
    }

    private Ui.NumberField field(World w, Sky.Kind k, boolean lower, int value) {
        return Look.compact(Ui.number("sky-len-" + k.key() + (lower ? "-min" : "-max"), "").range(Sky.MIN_MINUTES, Sky.MAX_MINUTES, 1).value(value)
                .onChange((a, typed) -> answer(a, plugin.sky().length(a.player(), w, k, lower, typed)))).width(56);
    }

    /** Lightning at my position or a picked spot, with or without damage; fire from lightning and fire spread. */
    Ui.Section lightning(PanelContext ctx, ControlState.View v, World w) {
        Lang lang = plugin.lang();
        Player p = ctx.player();
        Ui.Section s = Ui.section(lang.ref("sky.lightning-title")).list();
        if (may(p, SkyActions.LIGHTNING_NODES)) {
            boolean damage = v.lightningDamage;
            s.child(toggle("sky-damage", lang.ref("sky.damage"), damage).tooltip(lang.ref("sky.damage-desc"))
                    .onChange((a, value) -> { plugin.state().of(a.player().getUniqueId()).lightningDamage = value; a.refresh(); return Result.ok(); }));
            s.child(Ui.row().gap(4).children(
                    Ui.button("sky-strike-me").label(lang.ref("sky.strike-me")).grow(1)
                            .onClick(a -> answer(a, plugin.sky().lightning(a.player(), w, a.player().getLocation(), plugin.state().of(a.player().getUniqueId()).lightningDamage))),
                    Ui.button("sky-strike-pick").label(lang.ref("sky.strike-pick")).grow(1)
                            .onClick(a -> plugin.menu().pick(a, w, (pl, at) -> plugin.sky().lightning(pl, w, at, plugin.state().of(pl.getUniqueId()).lightningDamage)))));
        } else s.child(denied(ctx, SkyActions.LIGHTNING_NODES));
        Optional<Object> fire = rule(w, SkyActions.FIRE);
        if (fire.isPresent()) {
            boolean allowed = may(p, SkyActions.WEATHER_RULES);
            Ui.Badge badge = owner(ctx, w, SkyActions.FIRE, false);
            Ui.Toggle t = toggle("sky-fire", lang.ref("sky.fire"), plugin.sky().fireOn(w)).tooltip(lang.ref("sky.fire-desc")).disabled(!allowed)
                    .onChange((a, value) -> answer(a, plugin.sky().fire(a.player(), w, value)));
            s.child(badge == null ? t : Ui.row().gap(6).child(t.grow(3)).child(badge));
        }
        return s;
    }

    /** Where the lightning would strike for "where I look" in the chest (the block in sight within 64 blocks, else my feet). */
    static Location aim(Player p) {
        var hit = p.getTargetBlockExact(64);
        return hit == null ? p.getLocation() : hit.getLocation().add(0.5, 1, 0.5);
    }
}
