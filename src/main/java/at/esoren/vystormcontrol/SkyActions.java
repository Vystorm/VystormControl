package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.actions.ActionPreview;
import Vystorm.vystorm_core.actions.ActionResult;
import Vystorm.vystorm_core.compat.gamerule.GameRuleInfo;
import Vystorm.vystorm_core.compat.gamerule.GameRuleKind;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * The action layer of the 0.5.0 Time and Weather page additions: day number, moon phase and hour steps, sleep and
 * phantom rules, the same time or day length in all worlds and the time sync, the weather cycle and weather lock,
 * thunder on its own, own weather lengths, lightning and fire. Same path as every other Control action: an
 * {@link ActionPreview} run by Core's action runner (permissions again, log line with before and after, staff note),
 * then Recent. Game rules go through {@link WorldActions#rule} with this page's Recent entry. Server thread.
 */
final class SkyActions {
    static final String DAY = "time.day", MOON = "time.moon", STEP = "time.step", ALL_TIME = "time.all", SYNC = "time.sync",
            THUNDER = "weather.thunder", LOCK = "weather.lock", LENGTHS = "weather.lengths", LIGHTNING = "weather.lightning";
    static final String SPAWN_PHANTOMS = "spawn_phantoms", FIRE = "fire_spread_radius_around_player";
    /** Rules on the Time page: its node plus the vanilla gamerule node (as the clock stop). */
    static final List<String> TIME_RULES = Section.CLOCK;
    /** Rules on the Weather page. */
    static final List<String> WEATHER_RULES = List.of(Section.WEATHER.node, "minecraft.command.gamerule");
    /** Lightning: own node plus vanilla /summon (a lightning bolt is an entity). */
    static final List<String> LIGHTNING_NODES = List.of("vystormcontrol.world.lightning", "minecraft.command.summon");
    /** Fire spread radius 26.x when switched back on (vanilla default). */
    static final int FIRE_RADIUS = 128;
    /** Thunder steps of the Weather page (seconds). */
    static final List<Integer> THUNDER_STEPS = List.of(-300, 300);

    private final FullMode plugin;

    SkyActions(FullMode plugin) { this.plugin = plugin; }

    private String t(CommandSender viewer, String key, Object... args) { return plugin.lang().plain(viewer, key, args); }

    private ActionPreview.Builder preview(String id, World w, List<String> nodes) {
        ActionPreview.Builder b = ActionPreview.builder(id).world(w.getName());
        for (String n : nodes) b.permission(n);
        if (plugin.staffNote()) b.notify(Section.NOTIFY);
        return b;
    }

    private ActionResult run(CommandSender actor, ActionPreview p, String target, Supplier<ActionResult> action) {
        // world clocks and weather: on the global thread (Folia)
        ActionResult r = plugin.core().admin().actions().run(plugin.owner(), actor, p, false, () -> FullMode.global(plugin, actor, () -> {
            try { return action.get(); } catch (java.io.UncheckedIOException failure) { return ActionResult.failed(t(actor, "difficulty.save-failed")); }
        }));
        if (r.isOk() && actor instanceof Player admin) plugin.used(admin, Catalog.ofAction(p.id()), target, target);
        return r;
    }

    private ActionResult managed(CommandSender actor, World w, WorldsLink.Aspect aspect) {
        String v = plugin.worlds().managed(w.getName()).get(aspect);
        return v == null ? null : ActionResult.failed(t(actor, "managed.refused", "world", w.getName(), "value", v));
    }

    private ActionResult noClock(CommandSender actor, World w) {
        return DayLength.hasDayCycle(w) ? null : ActionResult.failed(t(actor, "durations.no-cycle", "world", w.getName()));
    }

    private ActionResult done(CommandSender actor, Object before, Object after) { return ActionResult.ok(t(actor, "action.done"), before, after); }

    // ---- day and moon

    /** "day 12 (waxing crescent)" */
    String dayText(CommandSender viewer, long fullTime) {
        return t(viewer, "sky.day-moon", "day", Sky.dayNumber(fullTime), "moon", t(viewer, "sky.moon." + Sky.PHASES.get(Sky.phase(fullTime))));
    }

    /** "Day 12, New moon, 18:30" for log lines and previews (the game clock: tick 0 = 6:00). */
    String when(CommandSender viewer, long fullTime) { return dayText(viewer, fullTime) + ", " + Sky.clock(fullTime); }

    private ActionResult fullTime(CommandSender actor, World requested, String id, long after, String text) {
        TimeSync sync = plugin.timeSync();
        World w = sync == null ? requested : sync.clockWorld(requested);
        ActionResult m = managed(actor, w, WorldsLink.Aspect.TIME);
        if (m == null) m = noClock(actor, w);
        if (m != null) return m;
        long before = w.getFullTime();
        String b = when(actor, before), a = when(actor, after);
        ActionPreview p = preview(id, w, Section.TIME.nodes()).text(t(actor, text, "before", b, "after", a, "world", w.getName()))
                .apiCall("world.setFullTime(" + after + ")").command(plugin.actions().in(w, "time set " + Math.floorMod(after, Sky.DAY)))
                .commandNote(t(actor, "sky.day-cmd-note")).target(id.equals(STEP) ? "time" : id.substring(id.indexOf('.') + 1)).change(b, a).build();
        return run(actor, p, w.getName(), () -> {
            w.setFullTime(after);
            return done(actor, b, when(actor, w.getFullTime()));
        });
    }

    /** Day number {@code day} (1-based), the time of day kept. */
    ActionResult day(CommandSender actor, World w, long day) {
        if (day < 1 || day > Sky.MAX_DAY) return ActionResult.failed(t(actor, "sky.bad-day", "max", Sky.MAX_DAY));
        return fullTime(actor, w, DAY, Sky.withDay(w.getFullTime(), day), "sky.action-day");
    }

    /** The next day with this moon phase (0 = full moon), the time of day kept. */
    ActionResult moon(CommandSender actor, World w, int phase) {
        if (phase < 0 || phase > 7) return ActionResult.failed("?");
        return fullTime(actor, w, MOON, Sky.withPhase(w.getFullTime(), phase), "sky.action-moon");
    }

    /** Clock forward or back by whole hours (1 h = 1000 ticks). */
    ActionResult step(CommandSender actor, World w, int hours) {
        return fullTime(actor, w, STEP, Sky.step(w.getFullTime(), hours), "sky.action-step");
    }

    // ---- all worlds

    /** Every other NORMAL world gets this world's full time (day and time of day); locked ones are left out. */
    ActionResult allTime(CommandSender actor, World from) {
        ActionResult m = noClock(actor, from);
        if (m != null) return m;
        long time = from.getFullTime();
        List<World> to = new ArrayList<>();
        List<String> left = new ArrayList<>();
        for (World o : Bukkit.getWorlds()) {
            if (o.equals(from) || o.getEnvironment() != World.Environment.NORMAL) continue;
            if (plugin.worlds().managed(o.getName()).containsKey(WorldsLink.Aspect.TIME)) left.add(o.getName()); else to.add(o);
        }
        if (to.isEmpty()) return ActionResult.failed(t(actor, "sky.no-other-worlds"));
        List<String> names = to.stream().map(World::getName).toList();
        ActionPreview p = preview(ALL_TIME, from, Section.TIME.nodes())
                .text(t(actor, "sky.action-all-time", "world", from.getName(), "worlds", String.join(", ", names), "time", when(actor, time)))
                .apiCall("other.setFullTime(" + time + ")").command(plugin.actions().in(from, "time set " + Math.floorMod(time, Sky.DAY)))
                .commandNote(t(actor, "sky.all-cmd-note")).target(String.join(",", names)).change("-", when(actor, time)).build();
        return run(actor, p, from.getName(), () -> {
            for (World o : to) o.setFullTime(time);
            return ActionResult.ok(left.isEmpty() ? t(actor, "sky.all-done", "count", to.size()) : t(actor, "sky.all-done-left", "count", to.size(), "left", String.join(", ", left)),
                    "-", String.join(", ", names));
        });
    }

    /** Every other NORMAL world gets this world's day length (each one its own action and log line). */
    ActionResult allDayLength(CommandSender actor, World from) {
        DayLength dl = plugin.dayLength();
        if (dl == null) return ActionResult.failed(t(actor, "durations.day-off"));
        DayLength.Setting s = dl.setting(from);
        List<World> targets = Bukkit.getWorlds().stream().filter(w -> !w.equals(from) && w.getEnvironment() == World.Environment.NORMAL).toList();
        if (targets.isEmpty()) return ActionResult.failed(t(actor, "sky.no-other-worlds"));
        String targetNames = String.join(", ", targets.stream().map(World::getName).toList());
        var preview = preview("time.daylength-all", from, DurationActions.DAY_LENGTH_NODES)
                .text(t(actor, "sky.all-daylength") + " (" + targetNames + ")").target(targetNames).build();
        return run(actor, preview, from.getName(), () -> {
            List<String> changed = new ArrayList<>(), problems = new ArrayList<>();
            for (World other : targets) {
                ActionResult r = plugin.durations().dayLength(actor, other, s.day, s.night, false);
                if (r.isOk()) changed.add(other.getName()); else problems.add(other.getName() + ": " + (r.message().isEmpty() ? r.code() : r.message()));
            }
            String worlds = String.join(", ", changed);
            String msg = t(actor, "sky.all-done", "count", changed.size()) + " " + worlds;
            return problems.isEmpty() ? ActionResult.ok(msg, "", worlds) : ActionResult.failed(msg + " " + String.join("; ", problems));
        });
    }

    /** Switches the time sync with this world as source on or off. */
    ActionResult sync(CommandSender actor, World w, boolean on) {
        TimeSync sync = plugin.timeSync();
        if (sync == null) return ActionResult.failed(t(actor, "result.failed"));
        if (on) {
            ActionResult m = managed(actor, w, WorldsLink.Aspect.TIME);
            if (m == null) m = noClock(actor, w);
            if (m != null) return m;
        }
        String before = sync.source() == null ? t(actor, "value.is-off") : sync.source();
        String after = on ? w.getName() : t(actor, "value.is-off");
        if (on == w.getName().equals(sync.source())) return ActionResult.ok(t(actor, "action.done"));
        List<String> targets = on ? sync.targets(w.getName()).stream().map(World::getName).toList() : List.of();
        ActionPreview p = preview(SYNC, w, Section.TIME.nodes())
                .text(t(actor, on ? "sky.action-sync-on" : "sky.action-sync-off", "world", w.getName(), "worlds", targets.isEmpty() ? "-" : String.join(", ", targets)))
                .apiCall("Control: other.setFullTime(" + w.getName() + ".getFullTime()) every tick").commandNote(t(actor, "durations.no-command"))
                .target("time-sync").change(before, after).build();
        return run(actor, p, w.getName(), () -> {
            sync.source(on ? w.getName() : null);
            return done(actor, before, after);
        });
    }

    // ---- sleep and phantoms

    /** players_sleeping_percentage 0..100 (101 = never, see {@link #sleepSkips}). */
    ActionResult sleepPercent(CommandSender actor, World w, int percentage) {
        if (percentage < 0 || percentage > 100) return ActionResult.failed(t(actor, "sky.bad-percent"));
        return plugin.actions().rule(actor, w, DayLength.SLEEP_PERCENT, percentage, TIME_RULES, "world-sleep");
    }

    /** Sleeping skips the night at all: off = 101 as vanilla does, on = 100. */
    private final Map<java.util.UUID, Integer> sleepThresholds = new java.util.HashMap<>();
    private final Map<java.util.UUID, Integer> fireRadii = new java.util.HashMap<>();

    ActionResult sleepSkips(CommandSender actor, World w, boolean skips) {
        Object previous = plugin.core().compat().gameRules().value(w, DayLength.SLEEP_PERCENT).orElse(100);
        int next = skips ? sleepThresholds.getOrDefault(w.getUID(), 100) : Sky.NEVER_SKIPS;
        ActionResult result = plugin.actions().rule(actor, w, DayLength.SLEEP_PERCENT, next, TIME_RULES, "world-sleep");
        if (result.isOk() && !skips && previous instanceof Number n && n.intValue() <= 100) sleepThresholds.put(w.getUID(), n.intValue());
        return result;
    }

    ActionResult phantoms(CommandSender actor, World w, boolean on) {
        return plugin.actions().rule(actor, w, SPAWN_PHANTOMS, on, TIME_RULES, "world-sleep");
    }

    // ---- weather cycle, lock, thunder

    ActionResult cycle(CommandSender actor, World w, boolean on) {
        return plugin.actions().rule(actor, w, DayLength.WEATHER_CYCLE, on, WEATHER_RULES, "world-weathercycle");
    }

    /** Sets the weather and switches the cycle off in one click (two log lines: the weather and the rule). */
    ActionResult lock(CommandSender actor, World w, String kind, int seconds) {
        ActionResult set = plugin.actions().weather(actor, w, kind, seconds);
        if (!set.isOk()) return set;
        Object cycle = plugin.core().compat().gameRules().value(w, DayLength.WEATHER_CYCLE).orElse(Boolean.TRUE);
        if (!Boolean.TRUE.equals(cycle)) return set;
        return cycle(actor, w, false);
    }

    /** Thunder on its own: on draws a thunderstorm length (own range or vanilla's), off waits as vanilla does. */
    ActionResult thunder(CommandSender actor, World w, boolean on) {
        ActionResult m = managed(actor, w, WorldsLink.Aspect.WEATHER);
        if (m != null) return m;
        boolean before = w.isThundering();
        if (before == on) return ActionResult.ok(t(actor, "action.done"));
        Sky.Range r = plugin.weatherLengths() == null ? Sky.VANILLA.get(Sky.Kind.THUNDER) : plugin.weatherLengths().ranges(w).get(Sky.Kind.THUNDER);
        int ticks = Sky.draw(r, b -> java.util.concurrent.ThreadLocalRandom.current().nextLong(b));
        ActionPreview p = preview(THUNDER, w, Section.WEATHER.nodes())
                .text(t(actor, on ? "sky.action-thunder-on" : "sky.action-thunder-off", "world", w.getName(), "time", DayClock.clock(ticks)))
                .apiCall(on ? "world.setThundering(true); setThunderDuration(" + ticks + ")" : "world.setThundering(false)")
                .commandNote(t(actor, "sky.thunder-cmd-note")).target("thunder")
                .change(plugin.actions().show(actor, before), plugin.actions().show(actor, on)).build();
        return run(actor, p, w.getName(), () -> {
            w.setThundering(on);
            if (on) w.setThunderDuration(ticks);
            return w.isThundering() == on ? done(actor, before, on) : ActionResult.failed(t(actor, "weather.refused"));
        });
    }

    /** Thunder's own remaining time (thundering: how long it lasts; else: until it starts); 0 flips it as vanilla would. */
    ActionResult thunderBy(CommandSender actor, World w, int deltaSeconds) {
        ActionResult m = managed(actor, w, WorldsLink.Aspect.WEATHER);
        if (m != null) return m;
        int before = w.getThunderDuration();
        int after = DayClock.weatherAfter(before, deltaSeconds);
        boolean on = w.isThundering();
        ActionPreview p = preview(THUNDER, w, Section.WEATHER.nodes())
                .text(t(actor, "sky.action-thunder-time", "world", w.getName(), "before", DayClock.clock(before), "after", after == 0 ? t(actor, "durations.ends") : DayClock.clock(after)))
                .apiCall(after == 0 ? "world.setThundering(" + !on + ")" : "world.setThunderDuration(" + after + ")")
                .commandNote(t(actor, "sky.thunder-cmd-note")).target("thunder").change(DayClock.clock(before), DayClock.clock(after)).build();
        return run(actor, p, w.getName(), () -> {
            if (after == 0) w.setThundering(!on); else w.setThunderDuration(after);
            return done(actor, DayClock.clock(before), DayClock.clock(w.getThunderDuration()));
        });
    }

    // ---- weather lengths

    ActionResult length(CommandSender actor, World w, Sky.Kind kind, boolean lower, double typed) {
        ActionResult m = managed(actor, w, WorldsLink.Aspect.WEATHER);
        if (m != null) return m;
        WeatherLengths wl = plugin.weatherLengths();
        if (wl == null) return ActionResult.failed(t(actor, "result.failed"));
        int minutes = Sky.minutes(typed);
        if (minutes < 0) return ActionResult.failed(t(actor, "sky.bad-length", "min", Sky.MIN_MINUTES, "max", Sky.MAX_MINUTES));
        Sky.Range before = wl.ranges(w).get(kind);
        Sky.Range after = Sky.change(before, lower, minutes);
        if (after.equals(before)) return ActionResult.ok(t(actor, "action.done"));
        String name = t(actor, "weather." + kind.key());
        ActionPreview p = preview(LENGTHS, w, Section.WEATHER.nodes())
                .text(t(actor, "sky.action-length", "weather", name, "world", w.getName(), "before", Sky.show(before), "after", Sky.show(after)))
                .apiCall("Control: world.set" + (kind == Sky.Kind.THUNDER ? "Thunder" : "Weather") + "Duration(random " + after.minTicks() + ".." + after.maxTicks() + ") when vanilla draws")
                .commandNote(t(actor, "sky.length-cmd-note")).target(kind.key()).change(Sky.show(before), Sky.show(after)).build();
        return run(actor, p, w.getName(), () -> {
            wl.set(w, kind, after);
            return done(actor, Sky.show(before), Sky.show(wl.ranges(w).get(kind)));
        });
    }

    ActionResult lengthsVanilla(CommandSender actor, World w) {
        WeatherLengths wl = plugin.weatherLengths();
        if (wl == null) return ActionResult.failed(t(actor, "result.failed"));
        if (!wl.custom(w)) return ActionResult.ok(t(actor, "action.done"));
        Map<Sky.Kind, Sky.Range> before = wl.ranges(w);
        String b = lengthsText(actor, before), a = lengthsText(actor, Sky.VANILLA);
        ActionPreview p = preview(LENGTHS, w, Section.WEATHER.nodes()).text(t(actor, "sky.action-lengths-vanilla", "world", w.getName(), "before", b))
                .apiCall("Control: vanilla weather lengths").commandNote(t(actor, "sky.length-cmd-note")).target("vanilla").change(b, a).build();
        return run(actor, p, w.getName(), () -> {
            wl.reset(w);
            return done(actor, b, a);
        });
    }

    String lengthsText(CommandSender viewer, Map<Sky.Kind, Sky.Range> ranges) {
        List<String> parts = new ArrayList<>();
        for (Sky.Kind k : Sky.Kind.values()) parts.add(t(viewer, "weather." + k.key()) + " " + Sky.show(ranges.get(k)));
        return String.join(", ", parts);
    }

    // ---- lightning and fire

    /** A lightning bolt at {@code at}: with damage and fire (strikeLightning) or only the flash and sound (strikeLightningEffect). */
    ActionResult lightning(CommandSender actor, World w, Location at, boolean damage) {
        if (at == null || !w.equals(at.getWorld())) return ActionResult.failed(t(actor, "spawn.other-world"));
        String pos = at.getBlockX() + " " + at.getBlockY() + " " + at.getBlockZ();
        ActionPreview p = preview(LIGHTNING, w, LIGHTNING_NODES)
                .text(t(actor, damage ? "sky.action-lightning" : "sky.action-flash", "world", w.getName(), "pos", pos))
                .apiCall("world." + (damage ? "strikeLightning" : "strikeLightningEffect") + "(" + pos + ")")
                .command(damage ? plugin.actions().in(w, "summon lightning_bolt " + pos) : null)
                .commandNote(damage ? null : t(actor, "sky.flash-cmd-note")).target(pos).change("-", pos).build();
        return run(actor, p, w.getName(), () -> {
            Location l = at.clone();
            if (damage) w.strikeLightning(l); else w.strikeLightningEffect(l);
            return done(actor, "-", pos);
        });
    }

    /** Fire from lightning and fire spread: 1.20.6 doFireTick, 26.x fire_spread_radius_around_player (0 = off). */
    ActionResult fire(CommandSender actor, World w, boolean on) {
        GameRuleInfo info = plugin.core().compat().gameRules().rule(w, FIRE).orElse(null);
        if (info == null) return ActionResult.failed(t(actor, "rules.unknown", "rule", FIRE));
        Object value = info.kind() == GameRuleKind.BOOLEAN ? (Object) on
                : on ? (Object) fireRadii.getOrDefault(w.getUID(), info.defaultValue() instanceof Number n && n.intValue() != 0 ? n.intValue() : FIRE_RADIUS) : (Object) 0;
        Object before = plugin.core().compat().gameRules().value(w, FIRE).orElse(null);
        ActionResult result = plugin.actions().rule(actor, w, FIRE, value, WEATHER_RULES, "world-lightning");
        if (result.isOk() && !on && before instanceof Number n && n.intValue() != 0) fireRadii.put(w.getUID(), n.intValue());
        return result;
    }

    /** Whether fire spreads (and lightning sets fire) in this world now. */
    boolean fireOn(World w) {
        Object v = plugin.core().compat().gameRules().value(w, FIRE).orElse(Boolean.TRUE);
        return v instanceof Number n ? n.intValue() != 0 : !Boolean.FALSE.equals(v);
    }
}
