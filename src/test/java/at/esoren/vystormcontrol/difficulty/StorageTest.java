package at.esoren.vystormcontrol.difficulty;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core.config.YamlFilesInterface;
import Vystorm.vystorm_core.storage.VersionedStore;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StorageTest {
    static final class Memory implements VersionedStore.Backend {
        String value;
        int writes;
        @Override public String read() { return value; }
        @Override public void write(String v) { value = v; writes++; }
    }

    @Test void givenAChoice_whenFlushedAndReadAgain_thenItIsKeptWithTheSchema() {
        Memory m = new Memory();
        PlayerStore store = new PlayerStore(m, Runnable::run, Logger.getAnonymousLogger());
        assertTrue(store.load());
        UUID id = UUID.randomUUID();
        PlayerState s = store.get(id);
        s.choice = "brutal"; s.keepInventory = true; s.lastChange = 123; s.lastCombat = 999;
        store.changed();
        store.flush();
        assertTrue(m.value.contains("\"schema\":1"), m.value);
        assertFalse(m.value.contains("lastCombat"), "combat time stays in memory");
        PlayerStore again = new PlayerStore(m, Runnable::run, Logger.getAnonymousLogger());
        assertTrue(again.load());
        assertEquals("brutal", again.peek(id).choice);
        assertTrue(again.peek(id).keepInventory);
        assertEquals(123, again.peek(id).lastChange);
        int writes = m.writes;
        again.flush();
        assertEquals(writes, m.writes, "nothing changed: nothing written");
    }

    @Test void givenAnUnreadableFile_whenLoaded_thenNothingIsEverWritten() {
        Memory m = new Memory();
        m.value = "{ not json";
        PlayerStore store = new PlayerStore(m, Runnable::run, Logger.getAnonymousLogger());
        assertFalse(store.load());
        store.get(UUID.randomUUID()).choice = "hard";
        store.changed();
        store.flush();
        store.close();
        assertEquals("{ not json", m.value);
    }

    @Test void givenAWorldsFile_whenWrittenAndRead_thenEqual() throws Exception {
        WorldSettings w = new WorldSettings();
        w.put("default", WorldSettings.World.VANILLA.withBase("normal"));
        w.put("World_Nether", WorldSettings.World.VANILLA.withBase("hard").withAllowed(Set.of("hard")).withKeep(false, DeathLoss.KeepMode.PERCENT, 30));
        List<String> problems = new ArrayList<>();
        WorldSettings back = WorldSettings.read(w.write(), problems);
        assertEquals(List.of(), problems);
        assertEquals("normal", back.of("unknown").baseProfile());
        assertEquals(w.of("world_nether"), back.of("WORLD_NETHER"));
        assertEquals(DeathLoss.KeepMode.PERCENT, back.of("world_nether").keepMode());
    }

    @Test void givenAWorldEntryWithOneKey_whenRead_thenTheRestComesFromDefault() throws Exception {
        WorldSettings w = WorldSettings.read("default:\n  base-profile: hard\n  keep-inventory:\n    player-choice: false\nworlds:\n  arena:\n    base-profile: brutal\n", new ArrayList<>());
        assertEquals("brutal", w.of("arena").baseProfile());
        assertFalse(w.of("arena").keepChoice());
        assertEquals("hard", w.of("world").baseProfile());
    }

    @Test void reloadKeepsPreviousRulesWhenAReplacementIsUnreadable(@TempDir Path dir) throws Exception {
        ProfileRegistry registry = new ProfileRegistry(dir.resolve("profiles"), Files::write, YamlFilesInterface.DEFAULT, Logger.getAnonymousLogger());
        registry.load();
        Profile previous = registry.get("relaxed");
        Files.writeString(registry.file("relaxed"), "mobs: [");
        registry.load();
        assertSame(previous, registry.get("relaxed"));
        assertTrue(registry.broken().contains("relaxed"));
    }

    @Test void givenABrokenProfile_whenLoaded_thenTheConsoleNamesLineAndColumnOrTheOwnProblem(@TempDir Path dir) throws Exception {
        List<String> severe = new ArrayList<>();
        Logger log = Logger.getAnonymousLogger();
        log.setUseParentHandlers(false);
        log.addHandler(new java.util.logging.Handler() {
            @Override public void publish(java.util.logging.LogRecord r) { if (r.getLevel() == java.util.logging.Level.SEVERE) severe.add(r.getMessage()); }
            @Override public void flush() {}
            @Override public void close() {}
        });
        ProfileRegistry registry = new ProfileRegistry(dir, Files::write, YamlFilesInterface.DEFAULT, log);
        Files.writeString(dir.resolve("syntax.yml"), "level: 4\nthis line has no colon\nother: 2\n");
        registry.load();
        assertEquals(1, severe.size(), severe.toString());
        assertTrue(severe.get(0).startsWith("profiles/syntax.yml could not be read"), severe.get(0));
        assertTrue(severe.get(0).endsWith(": line 3, column 1: could not find expected ':'"), severe.get(0));
        assertEquals(List.of("syntax"), registry.broken());
    }

    @Test void explicitOverridesSurviveChangesAndSave() throws Exception {
        WorldSettings worlds = WorldSettings.read("default:\n  base-profile: hard\nworlds:\n  arena:\n    keep-inventory:\n      percent: 25\n", new ArrayList<>());
        worlds.put("default", worlds.fallback().withBase("normal"));
        var reloaded = WorldSettings.read(worlds.write(), new ArrayList<>());
        assertEquals("normal", reloaded.of("arena").baseProfile());
        assertEquals(25, reloaded.of("arena").keepPercent());
        assertFalse(worlds.write().split("worlds:")[1].contains("base-profile"));
    }

    @Test void editingMinimalProfileKeepsCommentsAndRejectsBadFlag(@TempDir Path dir) throws Exception {
        var registry = new ProfileRegistry(dir, Files::write, YamlFilesInterface.DEFAULT, Logger.getAnonymousLogger());
        var file = dir.resolve("custom.yml");
        Files.writeString(file, "# owner note\nlevel: 4\n");
        registry.load();
        registry.save(registry.get("custom").with(Setting.KEEP_HOTBAR, 1));
        String text = Files.readString(file);
        assertTrue(text.contains("# owner note"));
        assertFalse(text.contains("mobs:"));
        Files.writeString(file, text.replace("true", "truue"));
        registry.load();
        assertTrue(registry.get("custom").flag(Setting.KEEP_HOTBAR));
        assertEquals(List.of("custom"), registry.broken());
    }

    @Test void invalidWorldProfileIsIdentifiedBeforeActivation() throws Exception {
        WorldSettings worlds = WorldSettings.read("worlds:\n  arena:\n    base-profile: typo\n    allowed-profiles: [typo2]\n", new ArrayList<>());
        List<String> problems = new ArrayList<>();
        worlds.validate(List.of("vanilla"), problems);
        assertEquals(List.of("arena.base-profile: typo", "arena.allowed-profiles: typo2"), problems);
    }

    @Test void writeFailureBacksOffAndCloseSavesLatestChoice() {
        class Backend implements VersionedStore.Backend {
            String data;
            int attempts;
            boolean broken;
            public String read() { return data; }
            public void write(String value) {
                attempts++;
                if (broken) throw new IllegalStateException("read only");
                data = value;
            }
        }
        Backend backend = new Backend();
        PlayerStore store = new PlayerStore(backend, Runnable::run, Logger.getAnonymousLogger());
        store.load();
        backend.broken = true;
        PlayerState state = store.get(UUID.randomUUID());
        state.choice = "hard";
        store.changed();
        store.flush();
        int attempts = backend.attempts;
        store.flush();
        assertEquals(attempts, backend.attempts);
        state.choice = "brutal";
        store.changed();
        backend.broken = false;
        store.close();
        assertTrue(backend.data.contains("brutal"));
    }

    @Test void repairedPlayerFileAcceptsWritesAfterReload() {
        Memory m = new Memory();
        m.value = "{bad";
        PlayerStore store = new PlayerStore(m, Runnable::run, Logger.getAnonymousLogger());
        assertFalse(store.load());
        assertTrue(store.readOnly());
        m.value = null;
        assertTrue(store.load());
        assertFalse(store.readOnly());
        int writes = m.writes;
        store.get(UUID.randomUUID()).choice = "hard";
        store.changed();
        store.flush();
        assertEquals(writes + 1, m.writes);
    }

    @Test void givenAFreshFolder_whenLoaded_thenThePresetsAreWrittenOnceAndVanillaStays(@TempDir Path dir) throws Exception {
        Path folder = dir.resolve("profiles");
        ProfileRegistry r = new ProfileRegistry(folder, Files::write, YamlFilesInterface.DEFAULT, Logger.getAnonymousLogger());
        r.load();
        assertEquals(List.of("vanilla", "relaxed", "normal", "hard", "brutal"), r.ids());
        assertTrue(r.delete("brutal"));
        assertFalse(r.delete("vanilla"));
        Files.delete(folder.resolve("vanilla.yml"));
        Files.writeString(folder.resolve("broken.yml"), "mobs: [\n", StandardCharsets.UTF_8);
        r.load();
        assertEquals(List.of("vanilla", "relaxed", "normal", "hard"), r.ids(), "deleted preset stays deleted, vanilla comes back");
        assertEquals(List.of("broken"), r.broken());
        assertThrows(java.io.IOException.class, () -> r.save(Profile.vanilla().withId("broken", null)));
        assertEquals("mobs: [\n", Files.readString(folder.resolve("broken.yml")), "a broken file is never written");
        r.save(r.get("hard").with(Setting.MOB_HEALTH, 2));
        r.load();
        assertEquals(2, r.get("hard").get(Setting.MOB_HEALTH));
    }
}
