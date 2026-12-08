package at.esoren.vystormcontrol.difficulty;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * The file format of one profile ({@code profiles/<id>.yml}, format 1). Reading never throws for a bad value: the
 * value is clamped or left at vanilla and the problem is added to the list, so one typo does not lose the profile.
 */
final class ProfileFiles {
    static final int FORMAT = 1;
    /** The presets shipped in the jar under {@code profiles/}. */
    static final List<String> PRESETS = List.of("vanilla", "relaxed", "normal", "hard", "brutal");

    private ProfileFiles() {}

    /** The profile read from YAML text; {@code problems} receives one line per value that was not usable. */
    static Profile read(String id, String yaml, List<String> problems) throws InvalidConfigurationException {
        YamlConfiguration file = new YamlConfiguration();
        file.loadFromString(yaml == null ? "" : yaml);
        int format = file.getInt("format", FORMAT);
        if (format > FORMAT) throw new InvalidConfigurationException("format " + format + " is newer than this plugin (" + FORMAT + ")");
        EnumMap<Setting, Double> values = new EnumMap<>(Setting.class);
        for (Setting s : Setting.values()) {
            if (!file.contains(s.key)) continue;
            Object raw = file.get(s.key);
            double v;
            if (s.flag) {
                try { v = flag(String.valueOf(raw)); }
                catch (NumberFormatException invalid) { throw new InvalidConfigurationException(s.key + ": expected a boolean, got " + raw); }
            } else if (raw instanceof Boolean b) v = b ? 1 : 0;
            else if (raw instanceof Number n) v = n.doubleValue();
            else {
                try { v = Double.parseDouble(String.valueOf(raw).trim()); }
                catch (NumberFormatException bad) { problems.add(s.key + ": not a number (" + raw + "), vanilla value used"); continue; }
            }
            double clamped = s.clamp(v);
            if (clamped != v && !s.flag) problems.add(s.key + ": " + v + " is outside " + s.min + ".." + s.max + ", " + clamped + " used");
            values.put(s, clamped);
        }
        String name = file.getString("name", null);
        return new Profile(id, name, file.getInt("order", 10), file.getInt("level", Profile.NORMAL_LEVEL), file.getString("icon", null), values);
    }

    /** The YAML text of a profile; every setting is written so an admin sees all keys. */
    static String write(Profile profile) {
        StringBuilder out = new StringBuilder();
        out.append("# Vystorm Difficulty profile '").append(profile.id).append("'. Factors: 1.0 = what the server does without the plugin.\n");
        out.append("# Mob values (health, speed, follow range, knockback) apply to mobs through the world's base profile;\n");
        out.append("# every other value follows the player who chose this profile. Edit in /difficulty admin or here, then /difficulty reload.\n");
        out.append("format: ").append(FORMAT).append('\n');
        out.append("name: ").append(quote(profile.name == null ? "" : profile.name)).append('\n');
        out.append("order: ").append(profile.order).append('\n');
        out.append("level: ").append(profile.level).append('\n');
        out.append("icon: ").append(quote(profile.icon)).append('\n');
        for (Setting.Group group : Setting.Group.values()) {
            String section = null;
            for (Setting s : group.settings()) {
                String[] parts = s.key.split("\\.");
                if (!parts[0].equals(section)) { section = parts[0]; out.append(section).append(":\n"); }
                out.append("  ").append(parts[1]).append(": ").append(format(s, profile.get(s))).append('\n');
            }
        }
        return out.toString();
    }

    static String edit(String original, Profile before, Profile after) throws IOException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.options().parseComments(true);
        try { yaml.loadFromString(original); }
        catch (InvalidConfigurationException unreadable) { throw new IOException(unreadable); }
        if (!java.util.Objects.equals(before.name, after.name)) yaml.set("name", after.name);
        if (!before.icon.equals(after.icon)) yaml.set("icon", after.icon);
        if (before.level != after.level) yaml.set("level", after.level);
        if (before.order != after.order) yaml.set("order", after.order);
        for (Setting s : Setting.values()) if (before.get(s) != after.get(s))
            yaml.set(s.key, s.flag ? after.flag(s) : after.get(s));
        return yaml.saveToString();
    }

    static double flag(String text) {
        return switch (text.trim().toLowerCase(Locale.ROOT)) {
            case "true", "on", "yes", "1" -> 1;
            case "false", "off", "no", "0" -> 0;
            default -> throw new NumberFormatException(text);
        };
    }

    static String format(Setting s, double v) {
        if (s.flag) return v >= 0.5 ? "true" : "false";
        if (v == Math.rint(v) && (s == Setting.KEEP_PERCENT || s == Setting.XP_KEEP_PERCENT || s.step >= 1)) return String.valueOf((long) v);
        return String.valueOf(Math.round(v * 1000) / 1000.0);
    }

    private static String quote(String text) { return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\""; }

    /** The shipped preset text from the jar, null when there is none. */
    static String preset(String id) {
        try (InputStream in = ProfileFiles.class.getResourceAsStream("/difficulty/profiles/" + id.toLowerCase(Locale.ROOT) + ".yml")) {
            return in == null ? null : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException unreadable) { return null; }
    }

    /** All shipped presets, read; a broken preset throws (the build tests every one). */
    static List<Profile> presets() {
        List<Profile> out = new ArrayList<>();
        for (String id : PRESETS) {
            try { out.add(read(id, preset(id), new ArrayList<>())); }
            catch (InvalidConfigurationException broken) { throw new IllegalStateException("preset " + id + ": " + broken.getMessage(), broken); }
        }
        return out;
    }
}
