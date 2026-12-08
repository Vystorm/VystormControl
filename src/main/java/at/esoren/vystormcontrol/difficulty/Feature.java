package at.esoren.vystormcontrol.difficulty;

import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.bukkit.configuration.ConfigurationSection;

/**
 * Every feature with its on/off key in config.yml; command replacement defaults to off. {@code /vadmin features} shows the readable name
 * {@code switch-names.<id>} and the description {@code switches.<id>} in the admin's language.
 */
enum Feature {
    /** Master switch: nothing of the plugin applies (every factor counts as 1.0), /difficulty passes through to vanilla. */
    DIFFICULTY("enabled"),
    PLAYER_CHOICE("player-choice.enabled"),
    MOB_ATTRIBUTES("mob-attributes.enabled"),
    MOB_DAMAGE("mob-damage.enabled"),
    PLAYER_RULES("player-rules.enabled"),
    DEATH_RULES("death-rules.enabled"),
    KEEP_INVENTORY("keep-inventory.enabled"),
    REWARDS("rewards.enabled"),
    REGIONS("regions.enabled"),
    THREAT("threat.enabled"),
    /** Read once when the plugin starts. */
    REPLACE_COMMAND("replace-difficulty-command");

    /** The key inside the {@code difficulty:} section of Control's config.yml. */
    final String path;

    Feature(String path) { this.path = path; }

    /** The key in Control's config.yml ({@code difficulty.enabled}, {@code difficulty.player-choice.enabled}, ...). */
    String full() { return DifficultyPart.SECTION + "." + path; }

    String description() { return "switches." + name().toLowerCase(Locale.ROOT).replace('_', '-'); }

    String label() { return "switch-names." + name().toLowerCase(Locale.ROOT).replace('_', '-'); }

    boolean needsRestart() { return this == REPLACE_COMMAND; }

    static final class Switches {
        private final Set<Feature> off = EnumSet.noneOf(Feature.class);

        static Switches read(ConfigurationSection config) {
            Switches switches = new Switches();
            if (config != null) for (Feature feature : values()) if (!config.getBoolean(feature.path, feature != REPLACE_COMMAND)) switches.off.add(feature);
            return switches;
        }

        static Switches without(Feature... off) {
            Switches switches = new Switches();
            switches.off.addAll(List.of(off));
            return switches;
        }

        /** On when its own switch and difficulty.enabled are on (the command switch does not depend on it). */
        boolean on(Feature feature) {
            if (off.contains(feature)) return false;
            return feature == DIFFICULTY || feature == REPLACE_COMMAND || !off.contains(DIFFICULTY);
        }

        Set<Feature> off() { return off.isEmpty() ? EnumSet.noneOf(Feature.class) : EnumSet.copyOf(off); }

        @Override public boolean equals(Object other) { return other instanceof Switches s && s.off.equals(off); }

        @Override public int hashCode() { return off.hashCode(); }
    }
}
