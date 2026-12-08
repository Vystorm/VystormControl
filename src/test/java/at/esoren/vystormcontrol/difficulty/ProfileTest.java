package at.esoren.vystormcontrol.difficulty;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.bukkit.configuration.InvalidConfigurationException;
import org.junit.jupiter.api.Test;

class ProfileTest {
    @Test void givenTheVanillaProfile_whenRead_thenEverySettingIsItsVanillaValue() {
        Profile v = Profile.vanilla();
        for (Setting s : Setting.values()) assertEquals(s.vanilla, v.get(s), s.key);
        assertTrue(v.neutral());
    }

    @Test void givenAValueOutsideTheRange_whenSet_thenItIsClamped() {
        Profile p = Profile.vanilla().with(Setting.MOB_HEALTH, 99).with(Setting.KEEP_PERCENT, -5).with(Setting.MOB_SPEED, Double.NaN);
        assertEquals(10, p.get(Setting.MOB_HEALTH));
        assertEquals(0, p.get(Setting.KEEP_PERCENT));
        assertEquals(1, p.get(Setting.MOB_SPEED));
    }

    @Test void retentionFlagsRequireRecognizedValues() {
        assertEquals(1, ProfileFiles.flag("YES"));
        assertEquals(0, ProfileFiles.flag("off"));
        assertThrows(NumberFormatException.class, () -> ProfileFiles.flag("treu"));
    }

    @Test void givenABadId_whenBuilt_thenRefused() {
        assertThrows(IllegalArgumentException.class, () -> new Profile("Bad Id", null, 0, 2, null, Map.of()));
        assertTrue(Profile.validId("my_profile-2"));
        assertFalse(Profile.validId("a/b"));
    }

    @Test void givenAChangeOfAPlayerValue_whenStamped_thenTheMobStampStaysTheSame() {
        Profile p = Profile.vanilla();
        assertEquals(p.stamp(), p.with(Setting.HUNGER, 2).stamp(), "hunger is no mob attribute");
        assertNotEquals(p.stamp(), p.with(Setting.MOB_HEALTH, 2).stamp());
        assertNotEquals(p.stamp(), p.with(Setting.MOB_KNOCKBACK_BONUS, 0.5).stamp());
    }

    @Test void givenTheShippedPresets_whenRead_thenTheyLoadWithoutProblemsAndHaveTheDraftValues() throws Exception {
        for (String id : ProfileFiles.PRESETS) {
            List<String> problems = new ArrayList<>();
            Profile p = ProfileFiles.read(id, ProfileFiles.preset(id), problems);
            assertEquals(List.of(), problems, id);
            assertEquals(id, p.id);
        }
        Profile brutal = ProfileFiles.read("brutal", ProfileFiles.preset("brutal"), new ArrayList<>());
        assertEquals(1.8, brutal.get(Setting.MOB_HEALTH));
        assertEquals(1.7, brutal.get(Setting.MOB_DAMAGE));
        assertEquals(0.25, brutal.get(Setting.MOB_KNOCKBACK_BONUS));
        Profile relaxed = ProfileFiles.read("relaxed", ProfileFiles.preset("relaxed"), new ArrayList<>());
        assertTrue(relaxed.flag(Setting.KEEP_HOTBAR));
        assertTrue(relaxed.easierThan(Profile.vanilla()));
        assertTrue(ProfileFiles.read("normal", ProfileFiles.preset("normal"), new ArrayList<>()).neutral());
        assertTrue(ProfileFiles.read("vanilla", ProfileFiles.preset("vanilla"), new ArrayList<>()).neutral());
    }

    @Test void givenAProfile_whenWrittenAndReadBack_thenEqual() throws Exception {
        Profile p = new Profile("custom", "My \"own\" one", 7, 3, "minecraft:stone", Map.of(Setting.MOB_HEALTH, 1.5, Setting.KEEP_ARMOUR, 1.0, Setting.XP_KEEP_PERCENT, 25.0));
        Profile back = ProfileFiles.read("custom", ProfileFiles.write(p), new ArrayList<>());
        assertEquals(p, back);
    }

    @Test void givenTypos_whenRead_thenTheProfileStaysAndProblemsAreNamed() throws Exception {
        List<String> problems = new ArrayList<>();
        Profile p = ProfileFiles.read("x", "format: 1\nmobs:\n  health: lots\n  speed: 7\n", problems);
        assertEquals(1, p.get(Setting.MOB_HEALTH));
        assertEquals(2, p.get(Setting.MOB_SPEED));
        assertEquals(2, problems.size(), problems.toString());
    }

    @Test void givenANewerFormat_whenRead_thenRefused() {
        assertThrows(InvalidConfigurationException.class, () -> ProfileFiles.read("x", "format: 9\n", new ArrayList<>()));
        assertThrows(InvalidConfigurationException.class, () -> ProfileFiles.read("x", "mobs: [\n", new ArrayList<>()));
    }

    @Test void givenEverySetting_whenListed_thenItHasAGroupAndAUniqueKey() {
        java.util.Set<String> keys = new java.util.HashSet<>();
        for (Setting s : Setting.values()) { assertTrue(keys.add(s.key)); assertSame(s, Setting.byKey(s.key)); assertTrue(s.group.settings().contains(s)); }
    }
}
