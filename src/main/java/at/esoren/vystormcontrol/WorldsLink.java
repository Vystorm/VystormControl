package at.esoren.vystormcontrol;

import java.io.File;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * Soft link to Vystorm Worlds (no dependency, read only): which parts of a world Worlds manages, read from its own
 * {@code worlds.yml} and its live config switches, with the same rules Worlds applies them by (1.19.0):
 * <ul>
 * <li>{@code world-rules.enabled} (default on) gates time lock, weather lock, spawn, difficulty and game mode;</li>
 * <li>{@code border.enabled} (default on) gates the border; a border size of 0 means Worlds leaves the border alone.</li>
 * </ul>
 * Control never writes what Worlds manages; the tile opens Worlds' world editor ({@code /worlds edit <world>}, run as
 * the admin, so Worlds checks its own permissions).
 */
final class WorldsLink {
    enum Aspect { TIME, WEATHER, BORDER, SPAWN, DIFFICULTY, GAME_MODE }

    static final String PLUGIN = "VystormWorlds";
    private File file;
    private long stamp = -1;
    private YamlConfiguration cached;
    private boolean enabled = true;

    void enabled(boolean on) { enabled = on; }

    Plugin plugin() {
        if (!enabled) return null;
        Plugin p = Bukkit.getPluginManager().getPlugin(PLUGIN);
        return p != null && p.isEnabled() ? p : null;
    }

    /** What Worlds manages in this world: aspect -> the value Worlds sets. Empty without Worlds or for worlds it does not know. */
    Map<Aspect, String> managed(String world) {
        Plugin p = plugin();
        if (p == null || world == null) return Map.of();
        YamlConfiguration yaml = worldsFile(p);
        if (yaml == null) return Map.of();
        return managed(section(yaml, world), p.getConfig());
    }

    /** The world's section of a Worlds {@code worlds.yml}, found without regard to case. */
    static ConfigurationSection section(YamlConfiguration yaml, String world) {
        ConfigurationSection worlds = yaml.getConfigurationSection("worlds");
        if (worlds == null) return null;
        for (String key : worlds.getKeys(false)) if (key.equalsIgnoreCase(world)) return worlds.getConfigurationSection(key);
        return null;
    }

    /** Pure: the managed aspects of one world entry under Worlds' switches. */
    static Map<Aspect, String> managed(ConfigurationSection w, ConfigurationSection config) {
        Map<Aspect, String> out = new EnumMap<>(Aspect.class);
        if (w == null) return out;
        boolean rules = config == null || config.getBoolean("world-rules.enabled", true);
        boolean border = config == null || config.getBoolean("border.enabled", true);
        if (rules) {
            put(out, Aspect.TIME, w.getString("time-lock", "off"), "off");
            put(out, Aspect.WEATHER, w.getString("weather-lock", "off"), "off");
            put(out, Aspect.SPAWN, w.getString("spawn", ""), "");
            put(out, Aspect.DIFFICULTY, w.getString("difficulty", ""), "");
            put(out, Aspect.GAME_MODE, w.getString("game-mode", ""), "");
        }
        int size = w.getInt("border.size", 0);
        if (border && size > 0) out.put(Aspect.BORDER, Integer.toString(size));
        return out;
    }

    private static void put(Map<Aspect, String> out, Aspect a, String value, String none) {
        String v = value == null ? none : value.trim();
        if (!v.isEmpty() && !v.toLowerCase(Locale.ROOT).equals(none)) out.put(a, v);
    }

    private YamlConfiguration worldsFile(Plugin p) {
        File f = new File(p.getDataFolder(), "worlds.yml");
        long now = f.isFile() ? f.lastModified() : 0;
        if (cached != null && f.equals(file) && now == stamp) return cached;
        file = f;
        stamp = now;
        cached = now == 0 ? null : YamlConfiguration.loadConfiguration(f);
        return cached;
    }

    /** Worlds' world page (panel {@code world-settings}, 1.19.0 and 1.21.0) with the world name as argument. */
    static final String WORLD_PAGE = "world-settings";

    /**
     * Opens Worlds' page of this world as a Core panel of Worlds (its own access rule decides); when that does not
     * open (no panels, older Worlds), {@code /worlds edit <world>} runs as the admin. The page opens on its first tab:
     * Worlds keeps the chosen tab in its panel session, which cannot be set from outside.
     */
    void open(FullMode control, Player viewer, String world) {
        Plugin p = plugin();
        boolean opened = false;
        if (p != null) {
            try {
                var r = control.core().gui().panels().of(p).open(viewer, WORLD_PAGE, world);
                opened = r != null && r != Vystorm.vystorm_core.panel.PanelOpenResult.NONE;
            } catch (RuntimeException | LinkageError failure) { opened = false; }
        }
        if (!opened) viewer.performCommand("worlds edit " + world);
    }
}
