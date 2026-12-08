package at.esoren.vystormcontrol;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;

/**
 * Chest rows of the 0.5.0 Time and Weather additions ({@link ControlChest#time}, {@link ControlChest#weather}): the same
 * actions as {@link SkyPages}, a click changes at once. Slots are listed in {@link #TIME_SLOTS} and
 * {@link #WEATHER_SLOTS}.
 */
final class SkyChest {
    /** Time chest: hour steps 15-16, day 18, moon phases 19-26, sleep 28-30, all worlds 32-34. */
    static final List<Integer> TIME_SLOTS = List.of(15, 16, 18, 19, 20, 21, 22, 23, 24, 25, 26, 28, 29, 30, 32, 33, 34);
    /** Weather chest: cycle 6, lock 10-12, thunder 14-16, lengths 19-21 and 23, lightning 37-39, fire 41. */
    static final List<Integer> WEATHER_SLOTS = List.of(6, 10, 11, 12, 14, 15, 16, 19, 20, 21, 23, 37, 38, 39, 41);

    private SkyChest() {}

    private static boolean may(FullMode plugin, Player p, List<String> nodes) { return plugin.core().admin().actions().missing(p, nodes) == null; }

    private static Optional<Object> rule(FullMode plugin, World w, String id) {
        try { return plugin.core().compat().gameRules().value(w, id); } catch (RuntimeException | LinkageError unreadable) { return Optional.empty(); }
    }

    private static Material dye(boolean on) { return on ? Material.LIME_DYE : Material.GRAY_DYE; }

    /** Left +1, right -1, shift: times {@code big}. */
    static int delta(ClickType click, int big) {
        int by = click != null && click.isShiftClick() ? big : 1;
        return click != null && click.isRightClick() ? -by : by;
    }

    static void time(FullMode plugin, ControlChest c, Player p, World w, Runnable reopen) {
        SkyActions sky = plugin.sky();
        if (sky == null) return;
        long full = w.getFullTime();
        if (DayLength.hasDayCycle(w)) {
            c.put(15, Material.RED_DYE, c.t(p, "sky.minus-hours", "hours", 1), List.of(c.t(p, "sky.chest-step-back")),
                    (v, click) -> c.after(v, sky.step(v, w, click != null && click.isShiftClick() ? -6 : -1), reopen));
            c.put(16, Material.LIME_DYE, c.t(p, "sky.plus-hours", "hours", 1), List.of(c.t(p, "sky.chest-step-on")),
                    (v, click) -> c.after(v, sky.step(v, w, click != null && click.isShiftClick() ? 6 : 1), reopen));
            c.put(18, Material.PAPER, sky.dayText(p, full), List.of(c.t(p, "sky.chest-day")),
                    (v, click) -> c.after(v, sky.day(v, w, Sky.dayNumber(w.getFullTime()) + delta(click, 10)), reopen));
            int phase = Sky.phase(full);
            for (int i = 0; i < 8; i++) {
                int ph = i;
                c.put(19 + i, i == phase ? Material.ENDER_EYE : Material.ENDER_PEARL, c.t(p, "sky.moon." + Sky.PHASES.get(i)), List.of(c.t(p, "sky.chest-moon")),
                        (v, click) -> c.after(v, sky.moon(v, w, ph), reopen));
            }
        }
        if (may(plugin, p, SkyActions.TIME_RULES)) {
            Optional<Object> pct = rule(plugin, w, DayLength.SLEEP_PERCENT);
            if (pct.isPresent()) {
                int percentage = pct.get() instanceof Number n ? n.intValue() : 100;
                boolean skips = Sky.skips(percentage);
                c.put(28, skips ? Material.RED_BED : Material.GRAY_BED, c.t(p, "sky.skips"), List.of(c.t(p, skips ? "value.is-on" : "value.is-off")),
                        (v, click) -> c.after(v, sky.sleepSkips(v, w, !skips), reopen));
                if (skips) c.put(29, Material.PAPER, c.t(p, "sky.chest-percent", "percent", percentage), List.of(c.t(p, "sky.chest-percent-hint")),
                        (v, click) -> c.after(v, sky.sleepPercent(v, w, Math.clamp(percentage + delta(click, 5) * 5, 0, 100)), reopen));
            }
            rule(plugin, w, SkyActions.SPAWN_PHANTOMS).ifPresent(on -> c.put(30, Boolean.TRUE.equals(on) ? Material.PHANTOM_MEMBRANE : Material.GRAY_DYE, c.t(p, "sky.phantoms"),
                    List.of(c.t(p, Boolean.TRUE.equals(on) ? "value.is-on" : "value.is-off")), (v, click) -> c.after(v, sky.phantoms(v, w, !Boolean.TRUE.equals(on)), reopen)));
        }
        if (DayLength.hasDayCycle(w)) {
            c.put(32, Material.CLOCK, c.t(p, "sky.all-time"), List.of(c.t(p, "sky.all-time-hint", "world", w.getName())), (v, click) -> c.after(v, sky.allTime(v, w), reopen));
            if (plugin.dayLength() != null && may(plugin, p, DurationActions.DAY_LENGTH_NODES))
                c.put(33, Material.DAYLIGHT_DETECTOR, c.t(p, "sky.all-daylength"), List.of(c.t(p, "sky.all-daylength-hint", "world", w.getName())),
                        (v, click) -> c.after(v, sky.allDayLength(v, w), reopen));
            TimeSync sync = plugin.timeSync();
            if (sync != null) {
                boolean mine = w.getName().equals(sync.source());
                c.put(34, mine ? Material.REPEATER : Material.COMPARATOR, c.t(p, "sky.sync", "world", w.getName()),
                        List.of(c.t(p, mine ? "value.is-on" : "value.is-off"), sync.source() != null && !mine ? c.t(p, "sky.sync-other", "world", sync.source()) : c.t(p, "sky.sync-note")),
                        (v, click) -> c.after(v, sky.sync(v, w, !mine), reopen));
            }
        }
    }

    static void weather(FullMode plugin, ControlChest c, Player p, World w, Runnable reopen) {
        SkyActions sky = plugin.sky();
        if (sky == null) return;
        boolean rules = may(plugin, p, SkyActions.WEATHER_RULES);
        if (rules) rule(plugin, w, DayLength.WEATHER_CYCLE).ifPresent(on -> c.put(6, dye(Boolean.TRUE.equals(on)), c.t(p, "sky.cycle"), List.of(c.t(p, "sky.cycle-desc")),
                (v, click) -> c.after(v, sky.cycle(v, w, !Boolean.TRUE.equals(on)), reopen)));
        if (rules) {
            Material[] icons = {Material.SUNFLOWER, Material.WATER_BUCKET, Material.TRIDENT};
            for (int i = 0; i < 3; i++) {
                String k = WorldActions.WEATHERS.get(i);
                c.put(10 + i, icons[i], c.t(p, "sky.chest-lock", "weather", c.t(p, "weather." + k)), List.of(c.t(p, "sky.lock-hint")),
                        (v, click) -> c.after(v, sky.lock(v, w, k, plugin.state().of(v.getUniqueId()).weatherSeconds), reopen));
            }
        }
        boolean thundering = w.isThundering();
        c.put(14, thundering ? Material.LIGHTNING_ROD : Material.GRAY_DYE, c.t(p, "sky.thunder"),
                List.of(c.t(p, thundering ? "sky.thunder-left" : "sky.thunder-wait", "time", DayClock.clock(w.getThunderDuration()))),
                (v, click) -> c.after(v, sky.thunder(v, w, !thundering), reopen));
        c.put(15, Material.RED_DYE, c.t(p, "durations.minus", "minutes", 5), List.of(c.t(p, "sky.thunder")), (v, click) -> c.after(v, sky.thunderBy(v, w, -300), reopen));
        c.put(16, Material.LIME_DYE, c.t(p, "durations.plus", "minutes", 5), List.of(c.t(p, "sky.thunder")), (v, click) -> c.after(v, sky.thunderBy(v, w, 300), reopen));
        WeatherLengths wl = plugin.weatherLengths();
        if (wl != null) {
            Map<Sky.Kind, Sky.Range> now = wl.ranges(w);
            Material[] icons = {Material.SUNFLOWER, Material.WATER_BUCKET, Material.TRIDENT};
            for (Sky.Kind k : Sky.Kind.values()) {
                Sky.Range r = now.get(k);
                c.put(19 + k.ordinal(), icons[k.ordinal()], c.t(p, "sky.chest-length", "weather", c.t(p, "weather." + k.key()), "range", Sky.show(r)),
                        List.of(c.t(p, "sky.vanilla-range", "range", Sky.show(Sky.VANILLA.get(k))), c.t(p, "sky.chest-length-hint")), (v, click) -> {
                            Sky.Range cur = wl.ranges(w).get(k);
                            boolean lower = click != null && click.isShiftClick();
                            int base = lower ? cur.min() : cur.max();
                            c.after(v, sky.length(v, w, k, lower, Math.clamp(base + (click != null && click.isRightClick() ? -1 : 1), Sky.MIN_MINUTES, Sky.MAX_MINUTES)), reopen);
                        });
            }
            if (wl.custom(w)) c.put(23, Material.BARRIER, c.t(p, "sky.lengths-vanilla"), List.of(sky.lengthsText(p, Sky.VANILLA)), (v, click) -> c.after(v, sky.lengthsVanilla(v, w), reopen));
        }
        if (may(plugin, p, SkyActions.LIGHTNING_NODES)) {
            c.put(37, Material.LIGHTNING_ROD, c.t(p, "sky.strike-me"), List.of(c.t(p, "sky.damage")), (v, click) -> c.after(v, sky.lightning(v, w, v.getLocation(), true), reopen));
            c.put(38, Material.GLOWSTONE_DUST, c.t(p, "sky.chest-flash"), List.of(c.t(p, "sky.damage-desc")), (v, click) -> c.after(v, sky.lightning(v, w, v.getLocation(), false), reopen));
            c.put(39, Material.SPYGLASS, c.t(p, "sky.chest-look"), List.of(c.t(p, "sky.chest-look-hint")),
                    (v, click) -> c.after(v, sky.lightning(v, w, SkyPages.aim(v), click == null || !click.isRightClick()), reopen));
        }
        if (rules && rule(plugin, w, SkyActions.FIRE).isPresent()) {
            boolean fire = sky.fireOn(w);
            c.put(41, fire ? Material.FLINT_AND_STEEL : Material.GRAY_DYE, c.t(p, "sky.fire"), List.of(c.t(p, "sky.fire-desc")), (v, click) -> c.after(v, sky.fire(v, w, !fire), reopen));
        }
    }
}
