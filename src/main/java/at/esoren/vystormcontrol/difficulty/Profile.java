package at.esoren.vystormcontrol.difficulty;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * One difficulty profile: an id, how it is shown and a value for every {@link Setting}. Immutable; {@link #with}
 * returns a changed copy. A setting the profile does not set has its vanilla value.
 */
final class Profile {
    static final String VANILLA = "vanilla";
    static final Pattern ID = Pattern.compile("[a-z0-9_-]{1,32}");
    /** The level the shipped presets give an ordinary profile. */
    static final int NORMAL_LEVEL = 2;

    final String id;
    /** Shown name; null = the language file's {@code profiles.<id>.name}, else the id. */
    final String name;
    final int order, level;
    final String icon;
    private final EnumMap<Setting, Double> values;

    Profile(String id, String name, int order, int level, String icon, Map<Setting, Double> values) {
        if (id == null || !ID.matcher(id).matches()) throw new IllegalArgumentException("profile id must match " + ID.pattern() + ": " + id);
        this.id = id;
        this.name = name == null || name.isBlank() ? null : name;
        this.order = order;
        this.level = level;
        this.icon = icon == null || icon.isBlank() ? "minecraft:paper" : icon;
        this.values = new EnumMap<>(Setting.class);
        if (values != null) for (Map.Entry<Setting, Double> e : values.entrySet()) {
            double v = e.getKey().clamp(e.getValue());
            if (v != e.getKey().vanilla) this.values.put(e.getKey(), v);
        }
    }

    /** The neutral profile: changes nothing. */
    static Profile vanilla() { return new Profile(VANILLA, null, 0, NORMAL_LEVEL, "minecraft:grass_block", Map.of()); }

    static boolean validId(String id) { return id != null && ID.matcher(id.toLowerCase(Locale.ROOT)).matches(); }

    double get(Setting setting) { return values.getOrDefault(setting, setting.vanilla); }

    boolean flag(Setting setting) { return get(setting) >= 0.5; }

    /** Only the values that differ from vanilla. */
    Map<Setting, Double> changed() { return Collections.unmodifiableMap(values); }

    /** True when nothing differs from vanilla. */
    boolean neutral() { return values.isEmpty(); }

    Profile with(Setting setting, double value) {
        EnumMap<Setting, Double> copy = new EnumMap<>(Setting.class);
        copy.putAll(values);
        copy.put(setting, value);
        return new Profile(id, name, order, level, icon, copy);
    }

    Profile withId(String newId, String newName) { return new Profile(newId, newName, order, level, icon, values); }

    Profile withMeta(String newName, int newOrder, int newLevel, String newIcon) { return new Profile(id, newName, newOrder, newLevel, newIcon, values); }

    /** True when this profile counts as easier than {@code other} for the switching rules. */
    boolean easierThan(Profile other) { return other != null && level < other.level; }

    /**
     * The stamp part of the mob factors: changes exactly when a value that sets a mob attribute changes, so a reload
     * without a change keeps every stamped mob as it is.
     */
    String mobHash() {
        StringBuilder text = new StringBuilder();
        for (Setting s : new Setting[]{Setting.MOB_HEALTH, Setting.MOB_SPEED, Setting.MOB_FOLLOW_RANGE, Setting.MOB_KNOCKBACK_BONUS})
            text.append(s.key).append('=').append(get(s)).append(';');
        return Integer.toHexString(text.toString().hashCode());
    }

    /** The PDC stamp of a mob scaled by this profile. */
    String stamp() { return id + "@" + mobHash(); }

    @Override public boolean equals(Object o) {
        return o instanceof Profile p && p.id.equals(id) && java.util.Objects.equals(p.name, name) && p.order == order && p.level == level
                && p.icon.equals(icon) && p.values.equals(values);
    }

    @Override public int hashCode() { return id.hashCode() * 31 + values.hashCode(); }

    @Override public String toString() { return "Profile[" + id + " " + values + "]"; }
}
