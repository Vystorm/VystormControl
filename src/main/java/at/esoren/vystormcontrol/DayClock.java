package at.esoren.vystormcontrol;

/**
 * Pure math of the own clock driver ({@link DayLength}) and of the duration buttons (weather remaining time, effect
 * durations). No Bukkit calls, so every rule here is unit tested.
 * <p>
 * Day part = ticks 0..12000 of the 24000-tick day, night part = 12000..24000. Vanilla runs each part in 10 real minutes
 * (12000 ticks at 20 ticks per second). A day of {@code d} minutes advances {@code 10 / d} game ticks per server tick;
 * the driver adds whole ticks only and keeps the fraction for the next tick, so nothing drifts.
 */
final class DayClock {
    static final int VANILLA_MINUTES = 10, MIN_MINUTES = 1, MAX_MINUTES = 120;
    static final long DAY = 24_000L, HALF = 12_000L;
    /** Quick choices of the day length page (minutes). */
    static final java.util.List<Integer> QUICK = java.util.List.of(5, 10, 20, 30, 60);
    /** Effects and weather: never more than this many seconds (vanilla commands allow 1,000,000). */
    static final int MAX_SECONDS = 1_000_000;
    /** Effect duration: infinite. */
    static final int INFINITE = -1;

    private DayClock() {}

    static int clampMinutes(int minutes) { return Math.clamp(minutes, MIN_MINUTES, MAX_MINUTES); }

    static boolean valid(int minutes) { return minutes >= MIN_MINUTES && minutes <= MAX_MINUTES; }

    /** A length other than vanilla's 10 + 10 minutes needs the own driver. */
    static boolean custom(int dayMinutes, int nightMinutes) { return dayMinutes != VANILLA_MINUTES || nightMinutes != VANILLA_MINUTES; }

    /** Game ticks per server tick in a part of this many real minutes. */
    static double rate(int minutes) { return (double) VANILLA_MINUTES / clampMinutes(minutes); }

    /** Whole ticks to add this server tick and the fraction carried to the next one. */
    record Step(long ticks, double carry) {}

    /**
     * One server tick of the driver: from {@code fullTime} (plus the carried fraction {@code carry}, 0 <= carry < 1)
     * the clock runs at the day rate inside the day part and at the night rate inside the night part; a tick that
     * crosses a border spends the rest of its time at the other part's rate.
     */
    static Step advance(long fullTime, double carry, int dayMinutes, int nightMinutes) {
        double budget = 1.0;   // one real server tick
        double moved = 0;
        double pos = Math.floorMod(fullTime, DAY) + carry;
        for (int guard = 0; budget > 1e-12 && guard < 4; guard++) {
            boolean day = pos < HALF;
            double rate = rate(day ? dayMinutes : nightMinutes);
            double border = day ? HALF : DAY;
            double needed = (border - pos) / rate;   // server ticks until the border
            if (needed >= budget) { moved += rate * budget; break; }
            moved += border - pos;
            budget -= needed;
            pos = border >= DAY ? 0 : border;
        }
        double total = carry + moved;
        long whole = (long) Math.floor(total);
        return new Step(whole, total - whole);
    }

    /** Real minutes a full day takes (for the page text). */
    static int fullDayMinutes(int dayMinutes, int nightMinutes) { return clampMinutes(dayMinutes) + clampMinutes(nightMinutes); }

    // ---- sleeping

    /**
     * Vanilla's night-skip decision (SleepStatus, as CraftBukkit counts it): spectators do not count, players marked
     * "sleeping ignored" count as sleeping and deeply sleeping, but only when at least one player really sleeps.
     *
     * @param active          non-spectator players of the world
     * @param sleeping        of them sleeping or ignored
     * @param realSleeper     at least one of them really lies in a bed
     * @param deep            players sleeping for 100 ticks or more, or ignored
     * @param percentage      game rule players_sleeping_percentage
     */
    static boolean skipNight(int active, int sleeping, boolean realSleeper, int deep, int percentage) {
        if (!realSleeper) return false;
        int needed = sleepersNeeded(active, percentage);
        return sleeping >= needed && deep >= needed;
    }

    static int sleepersNeeded(int active, int percentage) {
        return Math.max(1, (int) Math.ceil(active * (double) percentage / 100.0));
    }

    /** The full time of the next morning as vanilla's skip computes it (next multiple of 24000). */
    static long morning(long fullTime) {
        long l = fullTime + DAY;
        return l - Math.floorMod(l, DAY);
    }

    // ---- weather and effect durations

    /**
     * Remaining weather after a change: {@code ticks + deltaSeconds * 20}; at or below 0 the weather ends (returns 0),
     * otherwise at least 1 second and at most {@link #MAX_SECONDS}.
     */
    static int weatherAfter(int remainingTicks, int deltaSeconds) {
        long next = (long) Math.max(0, remainingTicks) + deltaSeconds * 20L;
        if (next <= 0) return 0;
        return (int) Math.clamp(next, 20L, MAX_SECONDS * 20L);
    }

    /** "Set remaining to" in seconds: 0 ends the weather, else 1 s .. {@link #MAX_SECONDS}; negative = refused (-1). */
    static int weatherSetTo(long seconds) {
        if (seconds < 0) return -1;
        if (seconds == 0) return 0;
        return (int) Math.min(seconds, MAX_SECONDS) * 20;
    }

    /**
     * An effect's duration in ticks after a change of {@code deltaSeconds} ({@link #INFINITE} = make it infinite):
     * a positive step replaces an infinite duration; a negative step on infinity has no base. At or below 0 the
     * effect is removed (returns 0); otherwise at most {@link #MAX_SECONDS}.
     */
    static Integer effectAfter(int ticks, int deltaSeconds, boolean makeInfinite) {
        if (makeInfinite) return ticks < 0 ? null : INFINITE;
        if (ticks < 0) return deltaSeconds > 0 ? weatherSetTo(deltaSeconds) : null;
        long next = (long) ticks + deltaSeconds * 20L;
        if (next <= 0) return 0;
        return (int) Math.min(next, MAX_SECONDS * 20L);
    }

    /** "7:30", "1:02:05" from ticks (rounded down to seconds). */
    static String clock(long ticks) {
        long s = Math.max(0, ticks) / 20;
        long h = s / 3600, m = s / 60 % 60, sec = s % 60;
        return h > 0 ? h + ":" + String.format(java.util.Locale.ROOT, "%02d:%02d", m, sec) : m + ":" + String.format(java.util.Locale.ROOT, "%02d", sec);
    }
}
