package at.esoren.vystormcontrol.difficulty;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Which players damaged a mob in the last {@link #WINDOW_MILLIS}, each with the XP factor they had at that hit and the
 * damage they dealt in total. The reward of a kill uses the lowest of these factors, so a brutal player cannot lift the
 * reward of a relaxed friend's kill. Server thread only.
 */
final class Contributors {
    static final long WINDOW_MILLIS = 30_000;

    private record Hit(long time, double factor, double damage) {}

    /** Hits from every region's damage events (Folia: several threads). */
    private final Map<UUID, Map<UUID, Hit>> hits = new java.util.concurrent.ConcurrentHashMap<>();

    /** A hit of {@code player} on {@code mob}; {@code damage} adds to what the player dealt before (negative counts as 0). */
    void hit(UUID mob, UUID player, double xpFactor, double damage, long now) {
        double dealt = Double.isFinite(damage) ? Math.max(0, damage) : 0;
        hits.computeIfAbsent(mob, k -> new java.util.concurrent.ConcurrentHashMap<>()).merge(player, new Hit(now, xpFactor, dealt),
                (old, hit) -> new Hit(hit.time(), hit.factor(), old.damage() + hit.damage()));
    }

    /** The XP factors of the players who hit the mob inside the window. */
    List<Double> factors(UUID mob, long now) {
        Map<UUID, Hit> m = hits.get(mob);
        List<Double> out = new ArrayList<>();
        if (m != null) for (Hit h : m.values()) if (now - h.time() <= WINDOW_MILLIS) out.add(h.factor());
        return out;
    }

    /** The damage the players who count (inside the window) dealt to the mob together. */
    double playerDamage(UUID mob, long now) {
        Map<UUID, Hit> m = hits.get(mob);
        double sum = 0;
        if (m != null) for (Hit h : m.values()) if (now - h.time() <= WINDOW_MILLIS) sum += h.damage();
        return sum;
    }

    /** The player with the lowest factor inside the window (the one whose factor decides the reward), or null. */
    UUID lowest(UUID mob, long now) {
        Map<UUID, Hit> m = hits.get(mob);
        UUID best = null;
        double lowest = Double.MAX_VALUE;
        if (m != null) for (Map.Entry<UUID, Hit> e : m.entrySet())
            if (now - e.getValue().time() <= WINDOW_MILLIS && e.getValue().factor() < lowest) { lowest = e.getValue().factor(); best = e.getKey(); }
        return best;
    }

    /** True when {@code player} counts for the mob inside the window. */
    boolean counts(UUID mob, UUID player, long now) {
        Map<UUID, Hit> m = hits.get(mob);
        Hit h = m == null || player == null ? null : m.get(player);
        return h != null && now - h.time() <= WINDOW_MILLIS;
    }

    void forget(UUID mob) { hits.remove(mob); }

    /** Drops every entry older than the window. */
    void purge(long now) {
        for (Iterator<Map<UUID, Hit>> it = hits.values().iterator(); it.hasNext(); ) {
            Map<UUID, Hit> m = it.next();
            m.values().removeIf(h -> now - h.time() > WINDOW_MILLIS);
            if (m.isEmpty()) it.remove();
        }
    }

    int size() { return hits.size(); }

    /**
     * The reward factor of a kill: the lowest factor among the contributors (1.0 when nobody counts, so a mob killed by
     * a skeleton gives vanilla XP); at most {@code maxFactor} (spawner mobs: 1.0).
     */
    static double reward(List<Double> factors, double maxFactor) {
        if (factors.isEmpty()) return Math.min(1.0, maxFactor);
        double lowest = Double.MAX_VALUE;
        for (double f : factors) lowest = Math.min(lowest, f);
        return Math.min(lowest, maxFactor);
    }

    /** The share (0..1) of a mob's max health that the players took off; damage above the max health counts as the max. */
    static double share(double playerDamage, double maxHealth) {
        if (!(maxHealth > 0) || !Double.isFinite(maxHealth)) return 1;
        if (!(playerDamage > 0)) return 0;
        return Math.min(1, playerDamage / maxHealth);
    }

    /**
     * A reward factor above 1 keeps only the part of its bonus that matches the players' share of the mob's health:
     * {@code 1 + (factor - 1) * share}. A factor of 1 or below stays as it is, so a penalty stays a penalty.
     */
    static double scaled(double factor, double share) {
        if (factor <= 1) return factor;
        return 1 + (factor - 1) * Math.max(0, Math.min(1, share));
    }
}
