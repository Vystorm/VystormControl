package at.esoren.vystormcontrol.difficulty;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * The fraction of an XP point that a player's kills earned but an orb could not pay, kept per player and added to the
 * next kill, so the XP over many kills is exactly the vanilla XP times the factor. Memory only, dropped on quit.
 * Server thread only.
 */
final class XpCarry {
    /** Below this a remainder counts as a whole point (floating point noise of factors like 0.8). */
    private static final double EPSILON = 1e-9;

    private final Map<UUID, Double> rest = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * The whole points a kill pays: {@code exp} times the factor (capped by {@code caps.xp}) plus the player's carried
     * remainder; the new remainder stays with the player. A mob with 0 XP pays 0 and leaves the remainder alone.
     * Without a player the result is rounded as before.
     */
    int pay(UUID player, int exp, double factor, Caps caps) {
        if (exp <= 0) return exp;
        double exact = exp * Caps.upTo(factor, caps.xp());
        if (player == null) return (int) Math.round(exact);
        double total = exact + rest.getOrDefault(player, 0.0);
        int whole = (int) Math.floor(total + EPSILON);
        double left = Math.max(0, total - whole);
        if (left < EPSILON) rest.remove(player); else rest.put(player, left);
        return whole;
    }

    /** The remainder a player carries (0 when none). */
    double rest(UUID player) { return rest.getOrDefault(player, 0.0); }

    void forget(UUID player) { rest.remove(player); }

    int size() { return rest.size(); }
}
