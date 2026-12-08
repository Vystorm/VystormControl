package at.esoren.vystormcontrol.difficulty;

import org.bukkit.configuration.ConfigurationSection;

/**
 * Upper bounds for the factors of the plugin (config.yml {@code caps}), so a profile and other plugins' own scaling
 * stay bounded together. A cap below 1 counts as 1.
 */
record Caps(double mobHealth, double mobDamage, double playerDamageTaken, double xp) {
    static final Caps DEFAULT = new Caps(4, 4, 3, 2.5);

    Caps {
        mobHealth = fix(mobHealth, 4); mobDamage = fix(mobDamage, 4); playerDamageTaken = fix(playerDamageTaken, 3); xp = fix(xp, 2.5);
    }

    private static double fix(double v, double fallback) { return !Double.isFinite(v) ? fallback : Math.max(1, v); }

    static Caps read(ConfigurationSection config) {
        if (config == null) return DEFAULT;
        return new Caps(config.getDouble("caps.mob-health", 4), config.getDouble("caps.mob-damage", 4),
                config.getDouble("caps.player-damage-taken", 3), config.getDouble("caps.xp", 2.5));
    }

    /** {@code factor} limited to at most {@code cap}. */
    static double upTo(double factor, double cap) { return Math.min(Math.max(0, factor), cap); }

    /** {@code factor} limited to {@code [1/cap, cap]}. */
    static double within(double factor, double cap) { return Math.max(1 / cap, Math.min(cap, factor)); }
}
