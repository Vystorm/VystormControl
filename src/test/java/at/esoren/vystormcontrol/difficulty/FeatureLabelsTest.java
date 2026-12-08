package at.esoren.vystormcontrol.difficulty;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.util.HashSet;
import java.util.Set;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

/**
 * {@code /vadmin features} lists every boolean {@code enabled} key and every top-level boolean of config.yml. Each must
 * be a declared switch with a name and a description in all seven languages.
 */
class FeatureLabelsTest {
    private static boolean listedByCore(String path) {
        if (path.equals("enabled") || path.endsWith(".enabled")) return true;
        return path.indexOf('.') < 0 && !RecordingConfigEditor.NOT_FEATURES.contains(path);
    }

    @Test void givenEveryBooleanCoreListsAsAFeature_whenChecked_thenItIsADeclaredSwitch() {
        // The part's switches are the difficulty: section of Control's config.yml (Control's own keys are not its business).
        YamlConfiguration config = YamlConfiguration.loadConfiguration(new File("src/main/resources/config.yml"));
        Set<String> declared = new HashSet<>();
        for (Feature feature : Feature.values()) declared.add(feature.full());
        for (String path : config.getKeys(true))
            if (path.startsWith(DifficultyPart.SECTION + ".") && config.isBoolean(path) && listedByCore(path)) assertTrue(declared.contains(path), "feature without a name: " + path);
        for (Feature feature : Feature.values()) assertEquals(feature != Feature.REPLACE_COMMAND, config.getBoolean(feature.full()), feature.full());
        assertEquals("difficulty.enabled", Feature.DIFFICULTY.full());
    }

    @Test void givenTheRealDeclaration_whenCoreRecordsIt_thenEverySwitchGetsANamedLabelAndDescription() {
        RecordingConfigEditor core = new RecordingConfigEditor();
        DifficultyPart.declareSettings(core, org.mockito.Mockito.mock(org.bukkit.plugin.Plugin.class), RecordingConfigEditor.lang("vystormcontrol"), true);
        File config = new File("src/main/resources/config.yml");
        core.assertEverySwitchNamed(config, new File("src/main/resources/lang"), DifficultyPart.SECTION + ".");
        assertEquals(Feature.values().length, core.listed(config, DifficultyPart.SECTION + ".").size());
    }

    @Test void standaloneDifficultyKeepsEmbeddedSettingsNamedWithoutAdvertisingCommandReplacement() {
        RecordingConfigEditor editor = new RecordingConfigEditor();
        DifficultyPart.declareSettings(editor, org.mockito.Mockito.mock(org.bukkit.plugin.Plugin.class),
                RecordingConfigEditor.lang("vystormcontrol"), false);
        editor.assertEverySwitchNamed(new File("src/main/resources/config.yml"),
                new File("src/main/resources/lang"), "difficulty.");
        assertFalse(editor.features.contains(Feature.REPLACE_COMMAND.full()));
    }

    @Test void givenTheSwitches_whenTheMasterIsOff_thenEveryOtherFeatureIsOffExceptTheCommandSwitch() {
        Feature.Switches s = Feature.Switches.without(Feature.DIFFICULTY);
        for (Feature f : Feature.values()) assertEquals(f == Feature.REPLACE_COMMAND, s.on(f), f.name());
        assertTrue(Feature.Switches.without().on(Feature.REWARDS));
        assertFalse(Feature.Switches.without(Feature.REWARDS).on(Feature.REWARDS));
    }
}
