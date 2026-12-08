package at.esoren.vystormcontrol.difficulty;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The one-time import of plugins/VystormDifficulty/: copy only, once, never over newer data, old folder untouched. */
class ImportTest {
    @TempDir Path dir;

    private Path old() throws Exception {
        Path old = dir.resolve("VystormDifficulty");
        Files.createDirectories(old.resolve("profiles/deleted"));
        Files.createDirectories(old.resolve("data"));
        Files.createDirectories(old.resolve("lang"));
        Files.writeString(old.resolve("config.yml"), "difficulty:\n  enabled: false\nswitching:\n  cooldown-minutes: 5\ncaps:\n  xp: 2.0\n");
        Files.writeString(old.resolve("worlds.yml"), "default:\n  base: hard\n");
        Files.writeString(old.resolve("profiles/hard.yml"), "format: 1\n");
        Files.writeString(old.resolve("profiles/deleted/old.yml"), "format: 1\n");
        Files.writeString(old.resolve("data/players.json"), "{\"players\":{}}");
        Files.writeString(old.resolve("lang/en.yml"), "x: y\n");
        return old;
    }

    private static String snapshot(Path folder) throws Exception {
        StringBuilder b = new StringBuilder();
        try (Stream<Path> all = Files.walk(folder)) {
            for (Path p : all.sorted().toList()) {
                b.append(folder.relativize(p)).append('|');
                if (Files.isRegularFile(p)) b.append(Files.readString(p, StandardCharsets.UTF_8)).append('|').append(Files.getLastModifiedTime(p));
                b.append('\n');
            }
        }
        return b.toString();
    }

    @Test void givenAnOldFolder_whenImportedTwice_thenCopiedOnceAndTheOldFolderUntouched() throws Exception {
        Path old = old();
        String before = snapshot(old);
        Path target = dir.resolve("VystormControl/difficulty");
        DifficultyImport.Outcome first = DifficultyImport.run(old, target);
        assertTrue(first.imported());
        assertEquals("default:\n  base: hard\n", Files.readString(target.resolve("worlds.yml")));
        assertTrue(Files.exists(target.resolve("profiles/hard.yml")));
        assertTrue(Files.exists(target.resolve("profiles/deleted/old.yml")));
        assertTrue(Files.exists(target.resolve("data/players.json")));
        assertFalse(Files.exists(target.resolve("lang")), "Control has its own texts");
        assertFalse(Files.exists(target.resolve("config.yml")), "settings go into Control's config.yml");
        assertFalse(Files.exists(target.resolve(DifficultyImport.MARKER)), "the marker waits until Control saved the settings");
        assertTrue(Files.exists(target.resolve(DifficultyImport.RUNNING)));
        DifficultyImport.finish(old, target, first, "3 settings");
        assertTrue(Files.exists(target.resolve(DifficultyImport.MARKER)));
        assertFalse(Files.exists(target.resolve(DifficultyImport.RUNNING)));
        assertEquals(Map.of("difficulty.enabled", false, "difficulty.switching.cooldown-minutes", 5, "difficulty.caps.xp", 2.0), first.settings());
        assertEquals(List.of("data/players.json", "profiles/deleted/old.yml", "profiles/hard.yml", "worlds.yml"), first.files().stream().sorted().toList());
        // newer data written by the part after the import
        Files.writeString(target.resolve("worlds.yml"), "default:\n  base: brutal\n");
        DifficultyImport.Outcome second = DifficultyImport.run(old, target);
        assertEquals(DifficultyImport.Kind.ALREADY, second.kind());
        assertEquals("default:\n  base: brutal\n", Files.readString(target.resolve("worlds.yml")));
        assertEquals(before, snapshot(old), "the old folder is never changed");
    }

    @Test void givenControlAlreadyHasData_whenAnOldFolderAppears_thenNothingIsOverwritten() throws Exception {
        Path old = old();
        Path target = dir.resolve("VystormControl/difficulty");
        Files.createDirectories(target.resolve("data"));
        Files.writeString(target.resolve("data/players.json"), "newer");
        DifficultyImport.Outcome o = DifficultyImport.run(old, target);
        assertEquals(DifficultyImport.Kind.SKIPPED_HAS_DATA, o.kind());
        assertEquals("newer", Files.readString(target.resolve("data/players.json")));
        assertFalse(Files.exists(target.resolve("worlds.yml")));
        assertTrue(o.settings().isEmpty());
        assertTrue(Files.exists(target.resolve(DifficultyImport.MARKER)), "not tried again on every start");
    }

    @Test void givenAnImportThatBrokeOff_whenStartedAgain_thenItIsContinuedWithoutOverwriting() throws Exception {
        Path old = old();
        Path target = dir.resolve("VystormControl/difficulty");
        DifficultyImport.Outcome first = DifficultyImport.run(old, target);   // no finish: as if the server stopped here
        Files.writeString(target.resolve("worlds.yml"), "kept");
        Files.delete(target.resolve("data/players.json"));                    // a file the first run did not get to
        DifficultyImport.Outcome again = DifficultyImport.run(old, target);
        assertTrue(again.imported(), again.kind().toString());
        assertEquals(List.of("data/players.json"), again.files());
        assertEquals("kept", Files.readString(target.resolve("worlds.yml")));
        assertEquals(first.settings(), again.settings());
    }

    @Test void givenNumbers_whenCompared_thenOneAndOnePointZeroAreTheSame() {
        assertTrue(DifficultyImport.same(1, 1.0));
        assertFalse(DifficultyImport.same(30, 5));
        assertTrue(DifficultyImport.same(List.of("CUSTOM"), List.of("CUSTOM")));
    }

    @Test void givenNoOldFolder_whenRun_thenNothingAndNoMarker() throws Exception {
        Path target = dir.resolve("VystormControl/difficulty");
        assertEquals(DifficultyImport.Kind.NOTHING, DifficultyImport.run(dir.resolve("VystormDifficulty"), target).kind());
        assertFalse(Files.exists(target.resolve(DifficultyImport.MARKER)));
    }

    @Test void givenABrokenOldConfig_whenImported_thenTheDataStillComesAndNoSettings() throws Exception {
        Path old = old();
        Files.writeString(old.resolve("config.yml"), "difficulty: [unclosed\n");
        DifficultyImport.Outcome o = DifficultyImport.run(old, dir.resolve("VystormControl/difficulty"));
        assertTrue(o.imported());
        assertTrue(o.settings().isEmpty());
        assertNotNull(o.note());
    }

    @Test void givenTheOldKeys_whenMapped_thenTheMasterSwitchStaysDifficultyEnabled() {
        assertEquals("difficulty.enabled", DifficultyImport.controlKey("difficulty.enabled"));
        assertEquals("difficulty.player-choice.enabled", DifficultyImport.controlKey("player-choice.enabled"));
        assertEquals("difficulty.replace-difficulty-command", DifficultyImport.controlKey("replace-difficulty-command"));
    }

    @Test void givenPartLang_whenAKeyIsUsed_thenItGetsThePrefix() {
        var lang = RecordingConfigEditor.lang("vystormcontrol");
        assertEquals("{lang:vystormcontrol:difficulty.menu.title}", new PartLang(lang).ref("menu.title"));
        assertEquals("difficulty.menu.now", PartLang.key("menu.now"));
    }
}
