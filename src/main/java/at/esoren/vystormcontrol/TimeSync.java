package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.schedule.TaskGroup;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * "Keep normal worlds in step with this world" (0.5.0, one source per server): at the start of every server tick the
 * full time of the source world is copied to every other NORMAL world. The Nether and the End have no clock; worlds
 * whose time Vystorm Worlds locks and worlds with an own day length (Control drives those) are left out. A source that is
 * not loaded or no NORMAL world pauses the sync. Saved in {@code data/time-sync.yml}. Server thread.
 */
final class TimeSync {
    private final FullMode plugin;
    private volatile String source;
    private TaskGroup tasks;

    TimeSync(FullMode plugin) { this.plugin = plugin; }

    void start() {
        load();
        tasks = plugin.core().tasks().of(plugin.owner(), "time-sync");
        tasks.timer(1L, 1L, this::tick);
        plugin.core().priority().stages().handle(plugin.owner(), org.bukkit.event.world.TimeSkipEvent.class,
                Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage.OBSERVE, this::nightSkip);
    }

    void stop() {
        if (tasks != null) tasks.cancel();
        tasks = null;
    }

    /** The source world's name, or null when the sync is off. */
    String source() { return source; }

    void source(String world) {
        String previous = source;
        source = world;
        try { save(); } catch (java.io.UncheckedIOException failure) { source = previous; throw failure; }
    }

    /** Why this world is not kept in step with the source (see {@link Sky#syncSkip}), or null. */
    String skip(World w, String from) {
        DayLength dl = plugin.dayLength();
        return Sky.syncSkip(w.getEnvironment() == World.Environment.NORMAL, w.getName().equals(from),
                plugin.worlds().managed(w.getName()).containsKey(WorldsLink.Aspect.TIME), dl != null && dl.custom(w));
    }

    /** The worlds the sync copies to from {@code from}. */
    List<World> targets(String from) {
        List<World> out = new ArrayList<>();
        for (World w : Bukkit.getWorlds()) if (skip(w, from) == null) out.add(w);
        return out;
    }

    World clockWorld(World world) {
        if (source == null || skip(world, source) != null) return world;
        World clock = Bukkit.getWorld(source);
        return clock != null && clock.getEnvironment() == World.Environment.NORMAL ? clock : world;
    }

    private void nightSkip(org.bukkit.event.world.TimeSkipEvent event) {
        if (event.isCancelled()) return;
        // The reason's return type changed in 26.3. Reading it by name works on both APIs.
        try {
            if (!"NIGHT_SKIP".equals(String.valueOf(event.getClass().getMethod("getSkipReason").invoke(event)))) return;
        } catch (ReflectiveOperationException | LinkageError unavailable) { return; }
        World follower = event.getWorld(), clock = clockWorld(follower);
        if (clock == follower || plugin.worlds().managed(clock.getName()).containsKey(WorldsLink.Aspect.TIME)) return;
        long before = clock.getFullTime(), proposed = follower.getFullTime() + event.getSkipAmount();
        DayLength driver = plugin.dayLength();
        boolean running = driver != null && driver.custom(clock) ? driver.clockRuns(clock)
                : Boolean.TRUE.equals(plugin.core().compat().gameRules().value(clock, DayLength.ADVANCE).orElse(true));
        if (proposed <= before || !running || driver != null && driver.owner(clock) != null) return;
        long accepted = DayLength.nightSkipEvent(clock, proposed - before);
        if (accepted > 0) clock.setFullTime(before + accepted);
    }

    private long ticks;

    private void tick() {
        String from = source;
        if (from == null) return;
        World src = Bukkit.getWorld(from);
        if (src == null || src.getEnvironment() != World.Environment.NORMAL) return;
        long time = src.getFullTime();
        // the target list is re-read once a second (Worlds locks, day lengths, loaded worlds)
        if (ticks++ % 20 == 0 || cached == null) cached = targets(from);
        for (World w : cached) {
            try { if (w.getFullTime() != time) w.setFullTime(time); }
            catch (RuntimeException failure) { plugin.owner().getLogger().fine("Time sync to " + w.getName() + ": " + failure); }
        }
    }

    private volatile List<World> cached;

    // ---- data/time-sync.yml

    private Path file() { return plugin.owner().getDataFolder().toPath().resolve("data").resolve("time-sync.yml"); }

    private void load() {
        YamlConfiguration y = plugin.core().data().files().readYaml(file(), plugin.owner().getLogger());
        String s = y == null ? null : y.getString("source");
        source = s == null || s.isBlank() ? null : s;
    }

    private void save() {
        cached = null;
        YamlConfiguration y = new YamlConfiguration();
        y.options().setHeader(List.of("Time sync (Vystorm Control): every other normal world runs with the time of this world.",
                "Empty = off. Change it in /vcontrol world > Time."));
        y.set("source", source == null ? "" : source);
        try { plugin.core().data().files().write(file(), y.saveToString().getBytes(StandardCharsets.UTF_8)); }
        catch (IOException failure) { plugin.owner().getLogger().warning("Cannot save the time sync: " + failure.getMessage()); throw new java.io.UncheckedIOException(failure); }
    }
}
