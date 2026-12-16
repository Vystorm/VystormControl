package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.schedule.TaskGroup;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Own weather lengths per world (0.5.0): minute ranges for clear weather (the time until rain), rain and thunder. When the
 * game starts a new weather on its own it first sets the old counter to 0 (the tick of the WeatherChangeEvent or
 * ThunderChangeEvent) and draws the new length on the next tick. This task runs at the start of every server tick,
 * before the worlds tick: where a counter stands at 0 it draws the length from the world's own range instead, so
 * vanilla's draw never happens. The same covers the clear spell after sleeping (vanilla resets the counter to 0 without
 * an event) and works on Spigot, which has no change cause on the events. A /weather command or a plugin always sets a
 * length itself, so it is left alone; with advance_weather off nothing counts down and nothing is drawn.
 * <p>
 * Thunder: only the length of a thunderstorm is drawn; the wait until the next one stays vanilla's.
 * Settings live in {@code data/weather-lengths.yml}. Server thread.
 */
final class WeatherLengths {
    private final FullMode plugin;
    private final Map<String, Map<Sky.Kind, Sky.Range>> worlds = new LinkedHashMap<>();
    private TaskGroup tasks;
    /** Test seam: random 0 <= x < bound. */
    java.util.function.LongUnaryOperator random = bound -> ThreadLocalRandom.current().nextLong(bound);

    WeatherLengths(FullMode plugin) { this.plugin = plugin; }

    void start() {
        load();
        tasks = plugin.core().tasks().of(plugin.owner(), "weather-lengths");
        tasks.timer(1L, 1L, this::tick);
    }

    void stop() {
        if (tasks != null) tasks.cancel();
        tasks = null;
    }

    // ---- reading and writing

    /** The world's ranges (vanilla where none is set). */
    synchronized Map<Sky.Kind, Sky.Range> ranges(World w) {
        Map<Sky.Kind, Sky.Range> out = new EnumMap<>(Sky.VANILLA);
        Map<Sky.Kind, Sky.Range> own = worlds.get(w.getName());
        if (own != null) out.putAll(own);
        return out;
    }

    /** At least one range differs from vanilla's. */
    synchronized boolean custom(World w) {
        Map<Sky.Kind, Sky.Range> own = worlds.get(w.getName());
        return own != null && !own.isEmpty();
    }

    synchronized void set(World w, Sky.Kind kind, Sky.Range range) {
        Map<Sky.Kind, Sky.Range> previous = worlds.get(w.getName());
        Map<Sky.Kind, Sky.Range> own = new EnumMap<>(Sky.Kind.class);
        if (previous != null) own.putAll(previous);
        worlds.put(w.getName(), own);
        if (range.equals(Sky.VANILLA.get(kind))) own.remove(kind); else own.put(kind, range);
        if (own.isEmpty()) worlds.remove(w.getName());
        persist(w, previous);
    }

    private void persist(World w, Map<Sky.Kind, Sky.Range> previous) {
        try { save(); } catch (java.io.UncheckedIOException failure) {
            if (previous == null) worlds.remove(w.getName()); else worlds.put(w.getName(), previous);
            throw failure;
        }
    }

    /** "vanilla lengths" */
    synchronized void reset(World w) {
        var previous = worlds.remove(w.getName());
        if (previous != null) persist(w, previous);
    }

    // ---- the draw

    /** Commands (Folia: any player's thread) and the weather clock (global thread) take turns on the ranges. */
    private synchronized void tick() {
        if (worlds.isEmpty()) return;
        for (Map.Entry<String, Map<Sky.Kind, Sky.Range>> e : worlds.entrySet()) {
            World w = Bukkit.getWorld(e.getKey());
            if (w != null) apply(w, e.getValue());
        }
    }

    /** One world at the start of a tick: a counter at 0 is about to be drawn by vanilla, so it is drawn from the own range. */
    void apply(World w, Map<Sky.Kind, Sky.Range> own) {
        try {
            if (!Boolean.TRUE.equals(plugin.core().compat().gameRules().value(w, DayLength.WEATHER_CYCLE).orElse(Boolean.TRUE))) return;
            if (w.getClearWeatherDuration() > 0) return;   // /weather clear holds the counters
            if (w.getWeatherDuration() <= 0) {
                Sky.Kind kind = w.hasStorm() ? Sky.Kind.RAIN : Sky.Kind.CLEAR;
                Sky.Range r = own.get(kind);
                if (r != null) w.setWeatherDuration(Sky.draw(r, random));
            }
            if (w.isThundering() && w.getThunderDuration() <= 0) {
                Sky.Range r = own.get(Sky.Kind.THUNDER);
                if (r != null) w.setThunderDuration(Sky.draw(r, random));
            }
        } catch (RuntimeException | LinkageError failure) {
            plugin.owner().getLogger().fine("Weather lengths in " + w.getName() + ": " + failure);
        }
    }

    // ---- data/weather-lengths.yml

    private Path file() { return plugin.owner().getDataFolder().toPath().resolve("data").resolve("weather-lengths.yml"); }

    private synchronized void load() {
        worlds.clear();
        YamlConfiguration y = plugin.core().data().files().readYaml(file(), plugin.owner().getLogger());
        if (y == null) return;
        for (Map<?, ?> m : y.getMapList("worlds")) {
            if (!(m.get("world") instanceof String name) || name.isBlank()) continue;
            Map<Sky.Kind, Sky.Range> own = parse(m);
            if (!own.isEmpty()) worlds.put(name, own);
        }
    }

    /** One saved entry ({world, clear: [min, max], rain: [...], thunder: [...]}); broken or vanilla ranges are left out. */
    static Map<Sky.Kind, Sky.Range> parse(Map<?, ?> m) {
        Map<Sky.Kind, Sky.Range> out = new EnumMap<>(Sky.Kind.class);
        for (Sky.Kind k : Sky.Kind.values()) {
            if (!(m.get(k.key()) instanceof List<?> l) || l.size() != 2 || !(l.get(0) instanceof Number a) || !(l.get(1) instanceof Number b)) continue;
            try {
                Sky.Range r = new Sky.Range(a.intValue(), b.intValue());
                if (!r.equals(Sky.VANILLA.get(k))) out.put(k, r);
            } catch (IllegalArgumentException broken) { /* left out */ }
        }
        return out;
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.options().setHeader(List.of("Own weather lengths per world (Vystorm Control), in minutes [min, max]: clear = time until rain,",
                "rain and thunder = how long they last. Missing = vanilla. Change it in /vcontrol world > Weather."));
        List<Map<String, Object>> list = new ArrayList<>();
        for (Map.Entry<String, Map<Sky.Kind, Sky.Range>> e : worlds.entrySet()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("world", e.getKey());
            for (Map.Entry<Sky.Kind, Sky.Range> r : e.getValue().entrySet()) m.put(r.getKey().key(), List.of(r.getValue().min(), r.getValue().max()));
            list.add(m);
        }
        y.set("worlds", list);
        try { plugin.core().data().files().write(file(), y.saveToString().getBytes(StandardCharsets.UTF_8)); }
        catch (IOException failure) { plugin.owner().getLogger().warning("Cannot save the weather lengths: " + failure.getMessage()); throw new java.io.UncheckedIOException(failure); }
    }
}
