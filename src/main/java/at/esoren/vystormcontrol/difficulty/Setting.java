package at.esoren.vystormcontrol.difficulty;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Every value a profile can hold, with its key in the profile file, its menu group, range and step. The default of
 * every setting is what the server does without the plugin, so a profile file without a key changes nothing there.
 */
enum Setting {
    MOB_HEALTH("mobs.health", Group.MOBS, 0.1, 10, 0.05, 1),
    MOB_DAMAGE("mobs.damage-dealt", Group.MOBS, 0, 10, 0.05, 1),
    MOB_SPEED("mobs.speed", Group.MOBS, 0.5, 2, 0.01, 1),
    MOB_FOLLOW_RANGE("mobs.follow-range", Group.MOBS, 0.25, 4, 0.05, 1),
    MOB_KNOCKBACK_BONUS("mobs.knockback-resistance-bonus", Group.MOBS, 0, 1, 0.05, 0),
    FALL("players.fall", Group.PLAYERS, 0, 5, 0.05, 1),
    FIRE("players.fire", Group.PLAYERS, 0, 5, 0.05, 1),
    DROWNING("players.drowning", Group.PLAYERS, 0, 5, 0.05, 1),
    HUNGER("players.hunger-drain", Group.PLAYERS, 0, 5, 0.05, 1),
    REGEN("players.regen-speed", Group.PLAYERS, 0, 5, 0.05, 1),
    STARVATION_FLOOR("players.starvation-floor-hearts", Group.PLAYERS, 0, 10, 0.5, 0),
    KEEP_HOTBAR("death.keep-hotbar", Group.DEATH, 0, 1, 1, 0, true),
    KEEP_ARMOUR("death.keep-armour", Group.DEATH, 0, 1, 1, 0, true),
    KEEP_PERCENT("death.keep-percent", Group.DEATH, 0, 100, 5, 0),
    XP_KEEP_PERCENT("death.xp-keep-percent", Group.DEATH, 0, 100, 5, 0),
    XP("rewards.xp", Group.REWARDS, 0, 10, 0.05, 1),
    THREAT("threat.multiplier", Group.REWARDS, 0, 5, 0.05, 1);

    enum Group { MOBS, PLAYERS, DEATH, REWARDS;
        String id() { return name().toLowerCase(Locale.ROOT); }
        List<Setting> settings() {
            List<Setting> out = new ArrayList<>();
            for (Setting s : Setting.values()) if (s.group == this) out.add(s);
            return out;
        }
    }

    final String key;
    final Group group;
    final double min, max, step, vanilla;
    final boolean flag;

    Setting(String key, Group group, double min, double max, double step, double vanilla) { this(key, group, min, max, step, vanilla, false); }

    Setting(String key, Group group, double min, double max, double step, double vanilla, boolean flag) {
        this.key = key; this.group = group; this.min = min; this.max = max; this.step = step; this.vanilla = vanilla; this.flag = flag;
    }

    /** The value forced into the range; NaN and infinities become the vanilla value. */
    double clamp(double value) {
        if (!Double.isFinite(value)) return vanilla;
        if (flag) return value >= 0.5 ? 1 : 0;
        return Math.max(min, Math.min(max, value));
    }

    /** Language key of the name shown in menus: {@code settings.mobs-health}. */
    String label() { return "settings." + key.replace('.', '-'); }

    /** Language key of the one-line description. */
    String description() { return "settings-desc." + key.replace('.', '-'); }

    /** The menu element id: {@code s-mobs-health}. */
    String elementId() { return "s-" + key.replace('.', '-'); }

    static Setting byKey(String key) {
        if (key == null) return null;
        String k = key.toLowerCase(Locale.ROOT);
        for (Setting s : values()) if (s.key.equals(k) || s.key.replace('.', '-').equals(k) || s.name().equalsIgnoreCase(k)) return s;
        return null;
    }
}
