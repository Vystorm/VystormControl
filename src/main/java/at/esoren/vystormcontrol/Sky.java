package at.esoren.vystormcontrol;

import java.util.List;
import java.util.Map;
import java.util.function.LongUnaryOperator;

/**
 * Pure math of the 0.5.0 Time and Weather page additions (no Bukkit calls, unit tested): day number and moon phase,
 * the hour steps, the own weather lengths (minute ranges and the random draw inside them) and which worlds the time
 * sync copies to.
 * <p>
 * Vanilla: the day number is {@code fullTime / 24000} (shown from 1), the moon phase is that number modulo 8 with 0 = full
 * moon, 4 = new moon. One in-game hour is 1000 ticks.
 */
final class Sky {
    static final long DAY = 24_000L, HOUR = 1_000L;
    /** The quick steps of the Time page in hours. */
    static final List<Integer> STEPS = List.of(-6, -1, 1, 6);
    /** Moon phase keys in vanilla order (0 = full moon). */
    static final List<String> PHASES = List.of("full", "waning-gibbous", "last-quarter", "waning-crescent", "new", "waxing-crescent", "first-quarter", "waxing-gibbous");
    /** Highest day number the "set day" field takes (about 245,000 years of game days). */
    static final int MAX_DAY = 1_000_000_000 / 10;

    /** The three weathers with own lengths. */
    enum Kind { CLEAR, RAIN, THUNDER;
        String key() { return name().toLowerCase(java.util.Locale.ROOT); }
    }

    /** A range of whole minutes, min <= max. */
    record Range(int min, int max) {
        Range { if (min < MIN_MINUTES || max > MAX_MINUTES || min > max) throw new IllegalArgumentException(min + ".." + max); }

        long minTicks() { return min * 1200L; }
        long maxTicks() { return max * 1200L; }
    }

    static final int MIN_MINUTES = 1, MAX_MINUTES = 1440;
    /**
     * Vanilla's lengths in minutes (ServerLevel: rain delay 12,000..180,000 ticks, rain 12,000..24,000, thunder
     * 3,600..15,600).
     */
    static final Map<Kind, Range> VANILLA = Map.of(Kind.CLEAR, new Range(10, 150), Kind.RAIN, new Range(10, 20), Kind.THUNDER, new Range(3, 13));

    private Sky() {}

    // ---- day and moon

    /** Day number as shown (the first day is 1). */
    static long dayNumber(long fullTime) { return Math.floorDiv(Math.max(0, fullTime), DAY) + 1; }

    /** Moon phase 0..7 (0 = full moon). */
    static int phase(long fullTime) { return (int) Math.floorMod(Math.floorDiv(Math.max(0, fullTime), DAY), 8L); }

    /** Full time of day number {@code day} (1-based) at the same time of day. */
    static long withDay(long fullTime, long day) {
        long d = Math.clamp(day, 1L, MAX_DAY);
        return (d - 1) * DAY + Math.floorMod(Math.max(0, fullTime), DAY);
    }

    /**
     * Full time of the next day (this one included) with moon phase {@code phase}, same time of day: the clock never
     * runs backwards, at most 7 days forward.
     */
    static long withPhase(long fullTime, int phase) {
        long now = Math.max(0, fullTime);
        int p = Math.floorMod(phase, 8);
        long ahead = Math.floorMod(p - phase(now), 8);
        return now + ahead * DAY;
    }

    /** The game clock of a full time, "18:30" (tick 0 = 6:00, 1000 ticks = 1 hour). */
    static String clock(long fullTime) {
        long t = Math.floorMod(fullTime, DAY);
        long h = (t / HOUR + 6) % 24, m = t % HOUR * 60 / HOUR;
        return h + ":" + (m < 10 ? "0" : "") + m;
    }

    /** Full time after a step of {@code hours} (never below 0). */
    static long step(long fullTime, int hours) { return Math.max(0, fullTime + hours * HOUR); }

    // ---- sleep

    /** players_sleeping_percentage above 100 means vanilla never skips the night. */
    static final int NEVER_SKIPS = 101;

    static boolean skips(int percentage) { return percentage <= 100; }

    /** The number field shows 0..100 (101 = "never" is the switch). */
    static int shownPercentage(int percentage) { return Math.clamp(percentage, 0, 100); }

    // ---- weather lengths

    /** A typed minute value inside the allowed range, or -1. */
    static int minutes(double typed) {
        long m = Math.round(typed);
        return m < MIN_MINUTES || m > MAX_MINUTES ? -1 : (int) m;
    }

    /**
     * The range after one of its ends changed: the other end follows when they would cross.
     *
     * @param lower true = the minimum changed
     */
    static Range change(Range now, boolean lower, int minutes) {
        int m = Math.clamp(minutes, MIN_MINUTES, MAX_MINUTES);
        return lower ? new Range(m, Math.max(m, now.max())) : new Range(Math.min(m, now.min()), m);
    }

    /** A random length in ticks within the range (both ends included), from a source giving 0 <= x < bound. */
    static int draw(Range r, LongUnaryOperator below) {
        long span = r.maxTicks() - r.minTicks() + 1;
        return (int) (r.minTicks() + Math.clamp(below.applyAsLong(span), 0, span - 1));
    }

    /** "10-150 min" */
    static String show(Range r) { return r.min() == r.max() ? r.min() + " min" : r.min() + "-" + r.max() + " min"; }

    // ---- time sync

    /** Why a world is not kept in step, or null when it is: other environments have no clock, locked ones are refused. */
    static String syncSkip(boolean normal, boolean source, boolean timeLocked, boolean ownLength) {
        if (source) return "source";
        if (!normal) return "no-clock";
        if (timeLocked) return "locked";
        if (ownLength) return "own-length";
        return null;
    }
}
