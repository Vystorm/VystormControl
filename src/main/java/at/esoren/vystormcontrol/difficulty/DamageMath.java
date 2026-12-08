package at.esoren.vystormcontrol.difficulty;

/** The numbers of every rule; pure, so the tests and {@code /difficulty simulate} use exactly what the events use. */
final class DamageMath {
    private DamageMath() {}

    /** Damage a mob deals to a player with profile {@code p}. */
    static double mobHitsPlayer(double damage, Profile p, Caps caps) {
        return damage * Caps.upTo(p.get(Setting.MOB_DAMAGE), caps.mobDamage());
    }

    /** The factor of the mob's real health that the player sees: the profile's health factor, capped. */
    static double playerHealthFactor(Profile p, Caps caps) {
        return Caps.within(p.get(Setting.MOB_HEALTH), caps.mobHealth());
    }

    /**
     * Damage a player deals to a mob whose entity carries the world factor {@code worldHealth} (1 = unscaled): scaled
     * by worldHealth / playerHealth, so the mob behaves as if it had the player's own health factor.
     */
    static double playerHitsMob(double damage, double worldHealth, Profile p, Caps caps) {
        double ratio = Caps.within(worldHealth, caps.mobHealth()) / playerHealthFactor(p, caps);
        return damage * Caps.within(ratio, caps.mobHealth());
    }

    /** The health the mob has for this player, for the info texts: real health x playerFactor / worldFactor. */
    static double effectiveHealth(double realHealth, double worldHealth, Profile p, Caps caps) {
        return realHealth * playerHealthFactor(p, caps) / Caps.within(worldHealth, caps.mobHealth());
    }

    /** Fall, fire or drowning damage with the profile's factor. */
    static double environment(double damage, Profile p, Setting factor, Caps caps) {
        return damage * Caps.upTo(p.get(factor), caps.playerDamageTaken());
    }

    /**
     * Starvation damage that keeps the player at the floor: with a floor of N hearts the health never falls below 2N
     * through starvation (0 = vanilla).
     */
    static double starvation(double damage, double health, Profile p) {
        double floor = p.get(Setting.STARVATION_FLOOR) * 2;
        if (floor <= 0) return damage;
        return Math.max(0, Math.min(damage, health - floor));
    }

    static double regen(double amount, Profile p) { return Math.max(0, amount * p.get(Setting.REGEN)); }

    static float exhaustion(float amount, Profile p) { return (float) Math.max(0, amount * p.get(Setting.HUNGER)); }

    /** The XP of a killed mob with the reward factor, capped; never negative. */
    static int xp(int exp, double factor, Caps caps) {
        if (exp <= 0) return exp;
        return (int) Math.round(exp * Caps.upTo(factor, caps.xp()));
    }
}
