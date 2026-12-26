package at.esoren.vystormcontrol.difficulty;

import Vystorm.vystorm_core.config.YamlFilesInterface;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;
import org.bukkit.configuration.InvalidConfigurationException;

/**
 * The profiles in {@code profiles/<id>.yml}. The shipped presets are written once, when the folder does not exist yet,
 * so an admin can delete or change them. {@code vanilla} always exists (rewritten when its file is missing) and cannot
 * be deleted. A file with a YAML error is skipped and named in the console; its profile is not offered until it is
 * fixed, and the plugin never writes over it.
 */
final class ProfileRegistry {
    interface Writer { void write(Path file, byte[] bytes) throws IOException; }

    private final Path folder;
    private final Writer writer;
    private final YamlFilesInterface yaml;
    private final Logger log;
    private final Map<String, Profile> profiles = new LinkedHashMap<>();
    private final List<String> broken = new ArrayList<>();
    private int revision;

    ProfileRegistry(Path folder, Writer writer, YamlFilesInterface yaml, Logger log) {
        this.folder = folder; this.writer = writer; this.yaml = yaml; this.log = log;
    }

    /**
     * Why a file could not be read: Core's "line L, column C: problem" for a YAML error, else the reader's message
     * (Control's own checks, such as an unknown flag, or an IO failure).
     */
    static String why(YamlFilesInterface yaml, Path file, Exception failure) {
        String syntax = yaml.problem(file.toFile());
        return syntax != null ? syntax : String.valueOf(failure.getMessage()).strip();
    }

    void load() throws IOException {
        Map<String, Profile> previous = new LinkedHashMap<>(profiles);
        if (!Files.isDirectory(folder)) {
            Files.createDirectories(folder);
            for (Profile p : ProfileFiles.presets()) writer.write(file(p.id), ProfileFiles.preset(p.id).getBytes(StandardCharsets.UTF_8));
        }
        List<Path> files = new ArrayList<>();
        try (DirectoryStream<Path> dir = Files.newDirectoryStream(folder, "*.yml")) { for (Path f : dir) files.add(f); }
        files.sort(Comparator.comparing(Path::toString));
        profiles.clear();
        broken.clear();
        for (Path f : files) {
            String name = f.getFileName().toString();
            String id = name.substring(0, name.length() - 4).toLowerCase(Locale.ROOT);
            if (!Profile.validId(id)) { log.warning("profiles/" + name + ": the file name is no profile id (a-z, 0-9, _ and -, at most 32), skipped"); continue; }
            List<String> problems = new ArrayList<>();
            try {
                Profile p = ProfileFiles.read(id, Files.readString(f, StandardCharsets.UTF_8), problems);
                profiles.put(id, p);
                for (String problem : problems) log.warning("profiles/" + name + ": " + problem);
            } catch (InvalidConfigurationException | IOException unreadable) {
                broken.add(id);
                if (previous.containsKey(id)) profiles.put(id, previous.get(id));
                log.severe("profiles/" + name + " could not be read; keeping the last working version if available: " + why(yaml, f, unreadable));
            }
        }
        if (!profiles.containsKey(Profile.VANILLA) && !broken.contains(Profile.VANILLA)) save(Profile.vanilla());
        else if (!profiles.containsKey(Profile.VANILLA)) profiles.put(Profile.VANILLA, Profile.vanilla());
        revision++;
    }

    Path file(String id) { return folder.resolve(id + ".yml"); }

    Profile get(String id) { return id == null ? null : profiles.get(id.toLowerCase(Locale.ROOT)); }

    /** Never null: an unknown id is vanilla. */
    Profile orVanilla(String id) { Profile p = get(id); return p == null ? profiles.getOrDefault(Profile.VANILLA, Profile.vanilla()) : p; }

    /** Every profile in menu order (order, then id). */
    List<Profile> all() {
        List<Profile> out = new ArrayList<>(profiles.values());
        out.sort(Comparator.comparingInt((Profile p) -> p.order).thenComparing(p -> p.id));
        return out;
    }

    List<String> ids() { return all().stream().map(p -> p.id).toList(); }

    List<String> broken() { return List.copyOf(broken); }

    int revision() { return revision; }

    /** Writes the profile (atomic) and uses it at once. */
    void save(Profile p) throws IOException {
        if (broken.contains(p.id)) throw new IOException("profiles/" + p.id + ".yml has a YAML error; fix the file first");
        Profile previous = profiles.get(p.id);
        String yaml = previous != null && Files.exists(file(p.id))
                ? ProfileFiles.edit(Files.readString(file(p.id)), previous, p) : ProfileFiles.write(p);
        writer.write(file(p.id), yaml.getBytes(StandardCharsets.UTF_8));
        profiles.put(p.id, p);
        revision++;
    }

    /** Moves the file to {@code profiles/deleted/}; vanilla cannot be deleted. */
    boolean delete(String id) throws IOException {
        if (broken.contains(id)) throw new IOException("Repair the profile before deleting it: " + id);
        if (Profile.VANILLA.equals(id) || !profiles.containsKey(id)) return false;
        Path deleted = folder.resolve("deleted");
        Files.createDirectories(deleted);
        if (Files.exists(file(id))) Files.move(file(id), deleted.resolve(id + "-" + System.currentTimeMillis() + ".yml"), StandardCopyOption.REPLACE_EXISTING);
        profiles.remove(id);
        revision++;
        return true;
    }
}
