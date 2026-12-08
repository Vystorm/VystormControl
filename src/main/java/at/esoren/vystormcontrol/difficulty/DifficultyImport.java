package at.esoren.vystormcontrol.difficulty;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * The one-time import of the standalone plugin's folder ({@code plugins/VystormDifficulty/}) into Control's
 * {@code plugins/VystormControl/difficulty/}. It only ever COPIES: the old folder is never changed, moved or deleted, and
 * nothing that already exists in Control's folder is overwritten. A marker file makes it run once.
 *
 * <p>Rules: no marker and an old folder: when Control's folder holds none of the part's data yet (worlds.yml, profiles/,
 * data/), worlds.yml, profiles/ and data/ are copied and the old config.yml's values are handed back for Control's
 * config.yml; when it already holds data (the part ran before the old folder appeared) nothing is copied, so newer
 * data is never replaced. Both write the marker. No old folder: nothing happens and no marker is written.
 */
public final class DifficultyImport {
    public static final String MARKER = "imported-from-VystormDifficulty.txt";
    /** What is copied from the old folder (config.yml goes into Control's config.yml, lang/ is left: Control has its own texts). */
    static final List<String> COPIED = List.of("worlds.yml", "profiles", "data");

    /** What happened. {@code settings}: the old config.yml's values by their key in Control's config.yml (empty when none). */
    public record Outcome(Kind kind, List<String> files, Map<String, Object> settings, String note) {
        public boolean imported() { return kind == Kind.IMPORTED; }
    }

    public enum Kind { NOTHING, ALREADY, IMPORTED, SKIPPED_HAS_DATA }

    private DifficultyImport() {}

    /** True when the marker is absent, the old folder exists and Control's folder has none of the part's data. */
    static boolean hasData(Path target) {
        for (String name : COPIED) if (Files.exists(target.resolve(name))) return true;
        return false;
    }

    public static Outcome run(Path oldFolder, Path target) throws IOException {
        Path marker = target.resolve(MARKER);
        if (Files.exists(marker)) return new Outcome(Kind.ALREADY, List.of(), Map.of(), null);
        if (!Files.isDirectory(oldFolder)) return new Outcome(Kind.NOTHING, List.of(), Map.of(), null);
        Files.createDirectories(target);
        // An import that broke off (disk full, locked file) left RUNNING behind: it is continued (missing files only).
        Path running = target.resolve(RUNNING);
        if (hasData(target) && !Files.exists(running)) {
            writeMarker(marker, oldFolder, List.of(), "Not imported: this folder already had difficulty data, which is newer and was kept.");
            return new Outcome(Kind.SKIPPED_HAS_DATA, List.of(), Map.of(), "already had data");
        }
        Files.writeString(running, "The import from " + oldFolder.getFileName() + "/ started at " + Instant.now() + " and has not finished yet.\n", StandardCharsets.UTF_8);
        List<String> files = new ArrayList<>();
        for (String name : COPIED) {
            Path from = oldFolder.resolve(name);
            if (Files.exists(from)) copyTree(from, target.resolve(name), target, files);
        }
        Map<String, Object> settings = Map.of();
        String note = null;
        Path config = oldFolder.resolve("config.yml");
        if (Files.isRegularFile(config)) {
            try { settings = settings(Files.readString(config, StandardCharsets.UTF_8)); }
            catch (InvalidConfigurationException broken) { note = "the old config.yml has a YAML error; its settings were not taken over"; }
        }
        return new Outcome(Kind.IMPORTED, List.copyOf(files), settings, note);
    }

    /**
     * Ends an import once its settings are saved in Control's config.yml: writes the marker and removes the RUNNING
     * note. Until then a restart continues the import (missing files only, settings again).
     */
    public static void finish(Path oldFolder, Path target, Outcome o, String settingsLine) throws IOException {
        writeMarker(target.resolve(MARKER), oldFolder, o.files(), settingsLine);
        Files.deleteIfExists(target.resolve(RUNNING));
    }

    /** Equal as config values (YAML reads 1.0 as a double, an int setter may write 1). */
    public static boolean same(Object a, Object b) {
        if (a instanceof Number x && b instanceof Number y) return Double.compare(x.doubleValue(), y.doubleValue()) == 0;
        return java.util.Objects.equals(a, b);
    }

    /** Present while an import has copied files but not finished. */
    static final String RUNNING = "import-from-VystormDifficulty.running";

    /** The old config.yml's values by their key in Control's config.yml: {@code difficulty.enabled} stays, every other key gets {@code difficulty.} in front. */
    static Map<String, Object> settings(String yaml) throws InvalidConfigurationException {
        YamlConfiguration old = new YamlConfiguration();
        old.loadFromString(yaml);
        Map<String, Object> out = new LinkedHashMap<>();
        for (String key : old.getKeys(true)) {
            if (old.isConfigurationSection(key)) continue;
            out.put(controlKey(key), old.get(key));
        }
        return out;
    }

    static String controlKey(String oldKey) {
        return oldKey.equals("difficulty.enabled") ? DifficultyPart.SECTION + ".enabled" : DifficultyPart.SECTION + "." + oldKey;
    }

    private static void copyTree(Path from, Path to, Path base, List<String> files) throws IOException {
        Files.walkFileTree(from, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                Files.createDirectories(to.resolve(from.relativize(dir).toString()));
                return FileVisitResult.CONTINUE;
            }

            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Path dest = from.equals(file) ? to : to.resolve(from.relativize(file).toString());
                if (!Files.exists(dest)) {
                    Files.copy(file, dest, StandardCopyOption.COPY_ATTRIBUTES);
                    files.add(base.relativize(dest).toString().replace('\\', '/'));
                }
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static void writeMarker(Path marker, Path oldFolder, List<String> files, String line) throws IOException {
        StringBuilder b = new StringBuilder();
        b.append("Vystorm Control: one-time import from ").append(oldFolder.getFileName()).append("/ at ").append(Instant.now()).append('\n');
        b.append("The old folder was only read (nothing there was changed, moved or deleted). This file makes the import run once;\n");
        b.append("files that already exist here are never overwritten.\n");
        b.append(line).append('\n');
        b.append("Copied files: ").append(files.size()).append('\n');
        for (String f : files) b.append("  ").append(f).append('\n');
        Files.writeString(marker, b.toString(), StandardCharsets.UTF_8);
    }
}
