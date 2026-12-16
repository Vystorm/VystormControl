package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.schedule.TaskGroup;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerBedLeaveEvent;
import org.bukkit.plugin.Plugin;

/**
 * Day length per world (0.5.0): the admin sets the real minutes of the day part and of the night part separately. While
 * a world has a length other than vanilla's 10 + 10 minutes, this keeps the game rule {@code advance_time}
 * ({@code doDaylightCycle} on 1.20.6) off through Core's game-rule part, claims it there, and advances the time itself
 * every server tick by a fractional step ({@link DayClock#advance}, the remainder is carried, so nothing drifts). The
 * same on Paper 1.20.6, Spigot 26.x and Paper/Purpur 26.x; no 26.x {@code time rate} command.
 * <p>
 * The admin's own clock stop is kept as {@code stopped}: "stop the clock" stops the driver, "run" continues at the
 * chosen speed, and a {@code /gamerule advance_time true} typed by someone counts as "run" (the rule is set back off).
 * With the rule off vanilla wakes sleepers but does not skip the night, so the driver makes the same decision
 * ({@link DayClock#skipNight}, {@code players_sleeping_percentage}) one step before vanilla in the same tick: it fires
 * the NIGHT_SKIP TimeSkipEvent where the server has it ({@link #nightSkipEvent}), sets the next morning, wakes the sleepers and resets rain like vanilla.
 * <p>
 * Settings live in {@code data/day-length.yml} (per world name). On plugin disable, on the config switch
 * {@code day-length: false} and on "vanilla speed" the rule gets back the admin's choice ({@code !stopped}) and the
 * claim is released; the settings stay for the next start. Server thread.
 */
final class DayLength implements Listener {
    static final String ADVANCE = "advance_time", WEATHER_CYCLE = "advance_weather", SLEEP_PERCENT = "players_sleeping_percentage";
    static final String INSOMNIA = "VystormInsomnia";
    /** Vanilla wakes and skips once the sleepers lay this long. */
    static final int DEEP_SLEEP_TICKS = 100;

    /** One world's setting. */
    static final class Setting {
        int day = DayClock.VANILLA_MINUTES, night = DayClock.VANILLA_MINUTES;
        boolean stopped;

        boolean custom() { return DayClock.custom(day, night); }

        Setting copy() { Setting s = new Setting(); s.day = day; s.night = night; s.stopped = stopped; return s; }
    }

    /** Runtime state of a driven world. */
    private static final class Run {
        double carry;
        boolean applied, broken, checked;
        long skippedAt = -1;
        String owner;
    }

    private final FullMode plugin;
    private final Map<String, Setting> settings = new LinkedHashMap<>();
    private final Map<String, Run> runs = new java.util.concurrent.ConcurrentHashMap<>();
    private TaskGroup tasks;
    private boolean enabled = true;
    private long ticks;

    DayLength(FullMode plugin) { this.plugin = plugin; }

    // ---- life cycle

    void start() {
        load();
        tasks = plugin.core().tasks().of(plugin.owner(), "day-length");
        tasks.timer(1L, 1L, this::tick);
        plugin.owner().getServer().getPluginManager().registerEvents(this, plugin.owner());
    }

    /** Plugin disable: every driven world gets the admin's own clock choice back; the settings stay saved. */
    synchronized void stop() {
        releaseAll();
        if (tasks != null) tasks.cancel();
        tasks = null;
    }

    /** The config switch {@code day-length}; off restores vanilla clocks at once, on drives again from the next tick. */
    synchronized void enabled(boolean on) {
        if (enabled && !on) releaseAll();
        enabled = on;
    }

    boolean enabled() { return enabled; }

    private void releaseAll() {
        for (Map.Entry<String, Run> e : List.copyOf(runs.entrySet())) {
            World w = Bukkit.getWorld(e.getKey());
            Setting s = settings.get(e.getKey());
            if (w != null && e.getValue().applied && s != null) restore(w, s);
        }
        runs.clear();
    }

    // ---- reading

    /** The world's setting (a copy; vanilla 10 + 10 when none is set). */
    synchronized Setting setting(World w) {
        Setting s = settings.get(w.getName());
        if (s != null) return s.copy();
        Setting fresh = new Setting();
        fresh.stopped = !Boolean.TRUE.equals(rule(w, ADVANCE));
        return fresh;
    }

    /** The driver runs this world's clock (custom length, feature on). */
    synchronized boolean custom(World w) {
        Setting s = settings.get(w.getName());
        Run run = runs.get(w.getName());
        return enabled && s != null && s.custom() && (run == null || !run.broken);
    }

    /** Whether the clock of this world runs (the admin's choice while the driver owns it, else the game rule). */
    synchronized boolean clockRuns(World w) {
        if (custom(w)) return !settings.get(w.getName()).stopped;
        return Boolean.TRUE.equals(rule(w, ADVANCE));
    }

    /** Day length makes sense only where the sun moves (not in the Nether or the End). */
    static boolean hasDayCycle(World w) { return w.getEnvironment() == World.Environment.NORMAL; }

    /**
     * Another plugin that drives this world's clock, or null: a Vystorm Worlds time lock, Vystorm Insomnia's sleep
     * acceleration (it replaces the night skip and moves the time itself) or a Core rule claim on advance_time.
     */
    String owner(World w) {
        if (plugin.worlds().managed(w.getName()).containsKey(WorldsLink.Aspect.TIME)) return "Vystorm Worlds";
        if (insomnia(w)) return "Vystorm Insomnia";
        try {
            for (var c : plugin.core().compat().gameRules().claims().claims(w.getName(), ADVANCE))
                if (!c.plugin().equalsIgnoreCase(plugin.owner().getName())) return c.plugin();
        } catch (RuntimeException | LinkageError none) { /* no claims on this Core */ }
        return null;
    }

    /** Insomnia (enabled, sleep and acceleration on) accelerates time in this world. */
    static boolean insomnia(World w) {
        Plugin p = Bukkit.getPluginManager().getPlugin(INSOMNIA);
        if (p == null || !p.isEnabled() || w.getEnvironment() != World.Environment.NORMAL) return false;
        var c = p.getConfig();
        if (!c.getBoolean("sleep.enabled", true) || !c.getBoolean("sleep.acceleration.enabled", true)) return false;
        List<String> worlds = c.getStringList("sleep.acceleration.worlds");
        return worlds.isEmpty() || worlds.stream().anyMatch(n -> n.equalsIgnoreCase(w.getName()));
    }

    // ---- writing (called by DurationActions inside Core's action runner)

    /** Sets the lengths; 10 + 10 is the same as {@link #reset}. */
    synchronized void set(World w, int day, int night) {
        String name = w.getName();
        Setting original = settings.get(name);
        Setting s = original == null ? null : original.copy();
        if (!DayClock.custom(day, night)) { reset(w); return; }
        if (s == null || !s.custom()) {
            s = new Setting();
            s.stopped = !Boolean.TRUE.equals(rule(w, ADVANCE));   // the admin's clock stop before the change is kept
        }
        s.day = DayClock.clampMinutes(day);
        s.night = DayClock.clampMinutes(night);
        settings.put(name, s);
        try { save(); }
        catch (java.io.UncheckedIOException failure) {
            if (original == null) settings.remove(name); else settings.put(name, original);
            throw failure;
        }
        Run r = runs.computeIfAbsent(name, k -> new Run());
        r.broken = false;
        if (enabled && !r.applied) { apply(w); r.applied = true; }
    }

    /** Vanilla speed: the rule gets the admin's clock choice back, the claim is released, the setting removed. */
    synchronized void reset(World w) {
        String name = w.getName();
        Setting s = settings.remove(name);
        try { save(); }
        catch (java.io.UncheckedIOException failure) {
            if (s != null) settings.put(name, s);
            throw failure;
        }
        Run r = runs.remove(name);
        if (s != null && r != null && r.applied) restore(w, s);
    }

    /** The clock stop of a driven world (the rule stays off; the driver stops or runs). */
    synchronized void clock(World w, boolean runs) {
        Setting s = settings.get(w.getName());
        if (s == null) return;
        boolean previous = s.stopped;
        s.stopped = !runs;
        try { save(); } catch (java.io.UncheckedIOException failure) { s.stopped = previous; throw failure; }
    }

    private void apply(World w) {
        plugin.core().compat().gameRules().set(w, ADVANCE, false);
        try { plugin.core().compat().gameRules().claims().claim(plugin.owner(), w.getName(), ADVANCE, "day length"); }
        catch (RuntimeException | LinkageError none) { /* older Core */ }
    }

    private void restore(World w, Setting s) {
        plugin.core().compat().gameRules().set(w, ADVANCE, !s.stopped);
        try { plugin.core().compat().gameRules().claims().release(plugin.owner(), w.getName(), ADVANCE); }
        catch (RuntimeException | LinkageError none) { /* older Core */ }
    }

    private Object rule(World w, String id) {
        try { return plugin.core().compat().gameRules().value(w, id).orElse(null); }
        catch (RuntimeException | LinkageError unreadable) { return null; }
    }

    // ---- the driver

    /** Commands (Folia: any player's thread) and the clock (global thread) take turns on the settings. */
    private synchronized void tick() {
        if (!enabled || settings.isEmpty()) return;
        ticks++;
        for (Map.Entry<String, Setting> e : settings.entrySet()) {
            Setting s = e.getValue();
            if (!s.custom()) continue;
            World w = Bukkit.getWorld(e.getKey());
            if (w == null) { runs.remove(e.getKey()); continue; }
            Run r = runs.computeIfAbsent(e.getKey(), k -> new Run());
            if (r.broken) continue;
            if (!r.checked || ticks % 20 == 1) {
                r.checked = true;
                r.owner = owner(w);
                if (r.owner == null && !r.applied) { apply(w); r.applied = true; }
                else if (r.owner == null && Boolean.TRUE.equals(rule(w, ADVANCE))) {
                    // someone switched the vanilla clock on (/gamerule): "run", at the chosen speed
                    try { clock(w, true); } catch (java.io.UncheckedIOException failure) { continue; }
                    plugin.core().compat().gameRules().set(w, ADVANCE, false);
                }
            }
            if (r.owner != null || !r.applied || s.stopped) continue;
            try {
                if (sleep(w, r)) continue;   // the night was skipped: that was this tick's step
                DayClock.Step step = DayClock.advance(w.getFullTime(), r.carry, s.day, s.night);
                r.carry = step.carry();
                if (step.ticks() > 0) w.setFullTime(w.getFullTime() + step.ticks());
            } catch (RuntimeException failure) {
                restore(w, s);
                r.applied = false;
                r.broken = true;   // e.g. a world without a clock on 26.x
                plugin.owner().getLogger().warning("Day length: the clock of " + w.getName() + " cannot be driven (" + failure + "); the clock rule was restored. Apply the day length again to retry.");
            }
        }
    }

    /**
     * Vanilla's night skip, which vanilla leaves out while advance_time is off: checked at the start of every tick
     * (Paper 1.20.6 runs plugin tasks before the world's sleep check) and when vanilla wakes the sleepers
     * ({@link #woken}; Purpur 26.3 checks first, wakes everyone and leaves the time). Returns whether it skipped.
     */
    private boolean sleep(World w, Run r) {
        if (!enoughSleep(w)) return false;
        return skip(w, r, true);
    }

    /** Vanilla's decision ({@link DayClock#skipNight}) over the world's players right now. */
    private boolean enoughSleep(World w) {
        int active = 0, sleeping = 0, deep = 0;
        boolean real = false;
        for (Player p : w.getPlayers()) {
            if (p.getGameMode() == GameMode.SPECTATOR) continue;
            active++;
            boolean ignored = p.isSleepingIgnored();
            if (p.isSleeping()) real = true;
            if (p.isSleeping() || ignored) sleeping++;
            // vanilla isSleepingLongEnough: 100 ticks in bed (Player.isDeeplySleeping is missing on Spigot 26.2)
            if (p.isSleeping() && p.getSleepTicks() >= DEEP_SLEEP_TICKS || ignored) deep++;
        }
        if (!real) return false;
        Object pct = rule(w, SLEEP_PERCENT);
        return DayClock.skipNight(active, sleeping, true, deep, pct instanceof Number n ? n.intValue() : 100);
    }

    /** Next morning (after the NIGHT_SKIP event), rain reset like vanilla; {@code wake}: wake the sleepers ourselves. */
    private boolean skip(World w, Run r, boolean wake) {
        if (r.skippedAt == ticks) return false;   // once per tick, also when our own wake-up fires the bed events
        long now = w.getFullTime();
        long amount = nightSkipEvent(w, DayClock.morning(now) - now);
        if (amount < 0) return false;
        w.setFullTime(now + amount);
        r.carry = 0;
        r.skippedAt = ticks;
        // each sleeper on his own thread (Folia); at once on the main thread elsewhere
        if (wake) for (Player p : w.getPlayers()) FullMode.runFor(plugin, p, () -> { if (p.isSleeping()) p.wakeup(false); });
        if (Boolean.TRUE.equals(rule(w, WEATHER_CYCLE)) && w.hasStorm()) {
            w.setStorm(false);
            w.setThundering(false);
        }
        return true;
    }

    /**
     * Fires Bukkit's {@code TimeSkipEvent(NIGHT_SKIP)} as vanilla would and returns the skip amount, or -1 when a plugin
     * cancelled it. Reflective: Paper/Purpur 26.3 replaced the event's SkipReason with ClockTimeSkipEvent (LinkCheck),
     * so there the skip happens without the event.
     */
    static long nightSkipEvent(World w, long amount) {
        Object event;
        try {
            Class<?> reason = Class.forName("org.bukkit.event.world.TimeSkipEvent$SkipReason");
            Class<?> type = Class.forName("org.bukkit.event.world.TimeSkipEvent");
            @SuppressWarnings({"unchecked", "rawtypes"}) Object night = Enum.valueOf((Class) reason, "NIGHT_SKIP");
            event = type.getConstructor(World.class, reason, long.class).newInstance(w, night, amount);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException none) { return amount; }
        Bukkit.getPluginManager().callEvent((org.bukkit.event.Event) event);
        try {
            if ((Boolean) event.getClass().getMethod("isCancelled").invoke(event)) return -1;
            return (Long) event.getClass().getMethod("getSkipAmount").invoke(event);
        } catch (ReflectiveOperationException | RuntimeException unreadable) { return amount; }
    }

    /**
     * Vanilla wakes all sleepers when enough of them slept, also with advance_time off (then without the skip). The
     * first bed-leave event of that wake-up still sees everyone in bed: if the decision holds, the driver skips.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void woken(PlayerBedLeaveEvent event) {
        World w = event.getPlayer().getWorld();
        // the world clock belongs to the global thread (Folia); on Paper this is the main thread already
        FullMode.runGlobal(plugin, () -> wokenIn(w));
    }

    private synchronized void wokenIn(World w) {
        if (!custom(w)) return;
        Setting s = settings.get(w.getName());
        Run r = runs.get(w.getName());
        if (s == null || r == null || !r.applied || r.broken || r.owner != null || s.stopped) return;
        try { if (enoughSleep(w)) skip(w, r, false); }
        catch (RuntimeException failure) { plugin.owner().getLogger().warning("Day length: night skip in " + w.getName() + " failed: " + failure); }
    }

    // ---- data/day-length.yml

    private Path file() { return plugin.owner().getDataFolder().toPath().resolve("data").resolve("day-length.yml"); }

    private synchronized void load() {
        settings.clear();
        YamlConfiguration y = plugin.core().data().files().readYaml(file(), plugin.owner().getLogger());
        if (y == null) return;
        for (Map<?, ?> m : y.getMapList("worlds")) {
            Setting s = parse(m);
            if (s != null && m.get("world") instanceof String name && !name.isBlank()) settings.put(name, s);
        }
    }

    /** One saved entry ({world, day, night, stopped}); null when broken or vanilla. */
    static Setting parse(Map<?, ?> m) {
        if (!(m.get("day") instanceof Number d) || !(m.get("night") instanceof Number n)) return null;
        Setting s = new Setting();
        s.day = DayClock.clampMinutes(d.intValue());
        s.night = DayClock.clampMinutes(n.intValue());
        s.stopped = Boolean.TRUE.equals(m.get("stopped"));
        return s.custom() ? s : null;
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.options().setHeader(List.of("Day length per world (Vystorm Control). Minutes of the day part and of the night part (vanilla 10 + 10);",
                "stopped = the admin stopped the clock. Change it in /vcontrol world > Time."));
        // a list, not one section per world: a world name may contain the YAML path separator '.'
        List<Map<String, Object>> list = new java.util.ArrayList<>();
        for (Map.Entry<String, Setting> e : settings.entrySet()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("world", e.getKey());
            m.put("day", e.getValue().day);
            m.put("night", e.getValue().night);
            m.put("stopped", e.getValue().stopped);
            list.add(m);
        }
        y.set("worlds", list);
        try { plugin.core().data().files().write(file(), y.saveToString().getBytes(StandardCharsets.UTF_8)); }
        catch (IOException failure) { plugin.owner().getLogger().warning("Cannot save the day lengths: " + failure.getMessage()); throw new java.io.UncheckedIOException(failure); }
    }
}
