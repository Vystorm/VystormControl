package at.esoren.vystormcontrol.difficulty;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * What the admin set per world ({@code worlds.yml}): the base profile that scales the mobs, which profiles players may
 * choose and whether they may switch keep inventory on. A world without its own entry uses {@code default}; a world
 * entry only needs the keys it changes.
 */
final class WorldSettings {
    static final Set<String> ALL = Set.of("*");
    static final String DEFAULT = "default";

    record World(String baseProfile, Set<String> allowed, boolean keepChoice, DeathLoss.KeepMode keepMode, int keepPercent) {
        static final World VANILLA = new World(Profile.VANILLA, ALL, true, DeathLoss.KeepMode.FULL, 50);
        World { allowed = Set.copyOf(allowed); keepPercent = Math.max(0, Math.min(100, keepPercent)); }
        World withBase(String id) { return new World(id, allowed, keepChoice, keepMode, keepPercent); }
        World withAllowed(Set<String> ids) { return new World(baseProfile, ids, keepChoice, keepMode, keepPercent); }
        World withKeep(boolean choice, DeathLoss.KeepMode mode, int percent) { return new World(baseProfile, allowed, choice, mode, percent); }
    }

    private World fallback = World.VANILLA;
    private final Map<String, World> worlds = new LinkedHashMap<>();

    private static final String BASE = "base-profile";
    private static final String ALLOWED = "allowed-profiles";
    private static final String CHOICE = "keep-inventory.player-choice";
    private static final String MODE = "keep-inventory.mode";
    private static final String PERCENT = "keep-inventory.percent";
    private static final List<String> FIELDS = List.of(BASE, ALLOWED, CHOICE, MODE, PERCENT);
    private final Map<String, Set<String>> fields = new LinkedHashMap<>();

    World of(String world) {
        if (world == null) return fallback;
        String name = world.toLowerCase(Locale.ROOT);
        World own = worlds.get(name);
        if (own == null) return fallback;
        Set<String> keys = fields.get(name);
        return new World(keys.contains(BASE) ? own.baseProfile() : fallback.baseProfile(),
                keys.contains(ALLOWED) ? own.allowed() : fallback.allowed(),
                keys.contains(CHOICE) ? own.keepChoice() : fallback.keepChoice(),
                keys.contains(MODE) ? own.keepMode() : fallback.keepMode(),
                keys.contains(PERCENT) ? own.keepPercent() : fallback.keepPercent());
    }

    World fallback() { return fallback; }

    Map<String, World> explicit() { return worlds; }

    WorldSettings copy() {
        WorldSettings copy = new WorldSettings();
        copy.fallback = fallback;
        copy.worlds.putAll(worlds);
        fields.forEach((name, keys) -> copy.fields.put(name, new LinkedHashSet<>(keys)));
        return copy;
    }

    void put(String world, World value) {
        if (world.equalsIgnoreCase(DEFAULT)) { fallback = value; return; }
        String name = world.toLowerCase(Locale.ROOT);
        World old = of(name);
        Set<String> keys = fields.computeIfAbsent(name, ignored -> new LinkedHashSet<>());
        if (!old.baseProfile().equals(value.baseProfile())) keys.add(BASE);
        if (!old.allowed().equals(value.allowed())) keys.add(ALLOWED);
        if (old.keepChoice() != value.keepChoice()) keys.add(CHOICE);
        if (old.keepMode() != value.keepMode()) keys.add(MODE);
        if (old.keepPercent() != value.keepPercent()) keys.add(PERCENT);
        worlds.put(name, value);
    }

    static WorldSettings read(String yaml, List<String> problems) throws InvalidConfigurationException {
        YamlConfiguration file = new YamlConfiguration();
        file.loadFromString(yaml == null ? "" : yaml);
        WorldSettings out = new WorldSettings();
        out.fallback = world(file.getConfigurationSection(DEFAULT), World.VANILLA, DEFAULT, problems);
        ConfigurationSection all = file.getConfigurationSection("worlds");
        if (all != null) for (String name : all.getKeys(false)) {
            ConfigurationSection section = all.getConfigurationSection(name);
            if (section == null) continue;
            String key = name.toLowerCase(Locale.ROOT);
            out.worlds.put(key, world(section, out.fallback, name, problems));
            Set<String> keys = new LinkedHashSet<>();
            for (String field : FIELDS) if (section.contains(field)) keys.add(field);
            out.fields.put(key, keys);
        }
        return out;
    }

    private static World world(ConfigurationSection s, World base, String name, List<String> problems) {
        if (s == null) return base;
        String profile = s.getString("base-profile", base.baseProfile()).toLowerCase(Locale.ROOT);
        if (!Profile.validId(profile)) { problems.add(name + ".base-profile: not a profile id (" + profile + "), vanilla used"); profile = Profile.VANILLA; }
        Set<String> allowed = new LinkedHashSet<>();
        if (s.isList("allowed-profiles")) {
            for (String id : s.getStringList("allowed-profiles")) allowed.add(id.toLowerCase(Locale.ROOT));
            if (allowed.isEmpty() && !s.getBoolean("deny-all-profiles")) allowed.addAll(ALL);
        }
        else allowed.addAll(base.allowed());
        boolean keep = s.getBoolean("keep-inventory.player-choice", base.keepChoice());
        DeathLoss.KeepMode mode = s.contains("keep-inventory.mode") ? DeathLoss.KeepMode.parse(s.getString("keep-inventory.mode")) : base.keepMode();
        int percent = s.getInt("keep-inventory.percent", base.keepPercent());
        return new World(profile, allowed, keep, mode, percent);
    }

    void validate(List<String> known, List<String> problems) {
        Map<String, World> entries = new LinkedHashMap<>();
        worlds.keySet().forEach(name -> entries.put(name, of(name)));
        entries.put(DEFAULT, fallback);
        entries.forEach((name, value) -> {
            if (!known.contains(value.baseProfile())) problems.add(name + ".base-profile: " + value.baseProfile());
            for (String id : value.allowed()) if (!id.equals("*") && !known.contains(id)) problems.add(name + ".allowed-profiles: " + id);
        });
    }

    String write() {
        StringBuilder out = new StringBuilder();
        out.append("# Vystorm Difficulty: settings per world, written by /vdifficulty world and /vdifficulty admin.\n");
        out.append("# base-profile scales the mobs of the world (vanilla = unchanged). allowed-profiles: what players may choose ([] = all unless deny-all-profiles is true).\n");
        out.append("# keep-inventory: player-choice lets players switch keep inventory on for themselves; mode full | hotbar-armour | percent.\n");
        out.append("format: 1\n");
        out.append(DEFAULT).append(":\n");
        write(out, "  ", fallback, Set.copyOf(FIELDS));
        out.append("worlds:");
        if (worlds.isEmpty()) out.append(" {}\n");
        else {
            out.append('\n');
            for (Map.Entry<String, World> e : worlds.entrySet()) {
                if (fields.get(e.getKey()).isEmpty()) continue;
                out.append("  \"").append(e.getKey().replace("\\", "\\\\").replace("\"", "\\\"")).append("\":\n");
                write(out, "    ", e.getValue(), fields.get(e.getKey()));
            }
        }
        return out.toString();
    }

    private static void write(StringBuilder out, String indent, World w, Set<String> keys) {
        if (keys.contains(BASE)) out.append(indent).append("base-profile: ").append(w.baseProfile()).append('\n');
        List<String> ids = new ArrayList<>(w.allowed().equals(ALL) ? Set.of() : w.allowed());
        if (keys.contains(ALLOWED)) out.append(indent).append("allowed-profiles: [").append(String.join(", ", ids)).append("]\n");
        if (keys.contains("allowed-profiles") && w.allowed().isEmpty()) out.append(indent).append("deny-all-profiles: true\n");
        if (keys.stream().anyMatch(key -> key.startsWith("keep-inventory."))) out.append(indent).append("keep-inventory:\n");
        if (keys.contains(CHOICE)) out.append(indent).append("  player-choice: ").append(w.keepChoice()).append('\n');
        if (keys.contains(MODE)) out.append(indent).append("  mode: ").append(w.keepMode().id()).append('\n');
        if (keys.contains(PERCENT)) out.append(indent).append("  percent: ").append(w.keepPercent()).append('\n');
    }
}
