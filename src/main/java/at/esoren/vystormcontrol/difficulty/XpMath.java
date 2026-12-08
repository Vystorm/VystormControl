package at.esoren.vystormcontrol.difficulty;

/** Vanilla experience curve: points needed for a level and the level of a point total. */
final class XpMath {
    private XpMath() {}

    /** Total points needed to reach {@code level} from 0. */
    static int pointsForLevel(int level) {
        if (level <= 0) return 0;
        if (level <= 16) return level * level + 6 * level;
        if (level <= 31) return (int) (2.5 * level * level - 40.5 * level + 360);
        return (int) (4.5 * level * level - 162.5 * level + 2220);
    }

    /** Points of the level after {@code level} (the bar length). */
    static int pointsToNext(int level) {
        if (level <= 15) return 2 * level + 7;
        if (level <= 30) return 5 * level - 38;
        return 9 * level - 158;
    }

    /** The level a point total reaches. */
    static int level(int total) {
        int level = 0;
        while (pointsForLevel(level + 1) <= total) level++;
        return level;
    }

    /** Progress of the bar (0..1) for a point total. */
    static float progress(int total) {
        int level = level(total);
        return Math.min(0.999f, (total - pointsForLevel(level)) / (float) pointsToNext(level));
    }

    /** The points kept with a percent of a total. */
    static int kept(int total, int percent) { return (int) Math.floor(Math.max(0, total) * Math.max(0, Math.min(100, percent)) / 100.0); }
}
