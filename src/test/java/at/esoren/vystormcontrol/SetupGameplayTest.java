package at.esoren.vystormcontrol;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core._uiMethods.settings.SetupDefinition;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * T-364 (0.7.0): the new setup.yml (group B: intro + gameplay, no questions) parses with Core's own parser against the
 * shipped config.yml, lists every gameplay switch of the audit row (day length and the difficulty part), and a fresh
 * install changes nothing in the game until the admin switches a group on; menus and the command replacement stay.
 */
class SetupGameplayTest {
    private static final List<String> GAMEPLAY = List.of("day-length", "difficulty.enabled",
            "difficulty.player-choice.enabled", "difficulty.mob-attributes.enabled", "difficulty.mob-damage.enabled",
            "difficulty.player-rules.enabled", "difficulty.death-rules.enabled", "difficulty.keep-inventory.enabled",
            "difficulty.rewards.enabled", "difficulty.regions.enabled", "difficulty.threat.enabled");

    private static SetupDefinition.Target t(String path) { return new SetupDefinition.Target("config.yml", path); }

    private static SetupDefinition.Gameplay gameplay() throws Exception {
        return SetupDefinition.fromResources(Path.of("src/main/resources")).gameplay();
    }

    @Test void givenShippedSetup_whenParsedByCore_thenEveryGameplaySwitchIsDeclaredAndStartsOff() throws Exception {
        var gameplay = gameplay();
        assertTrue(gameplay.declared());
        for (String path : GAMEPLAY) assertTrue(gameplay.switches().contains(t(path)), path);
        assertEquals(GAMEPLAY.size(), gameplay.switches().size(), "no switch outside the audit row");
        var inert = gameplay.inertValues();
        for (String path : GAMEPLAY) assertEquals(false, inert.get(t(path)), path);
        for (String stays : List.of("hide-denied", "worlds-link", "log.staff-note", "difficulty.replace-difficulty-command",
                "difficulty.rewards.scale-with-player-damage"))
            assertFalse(inert.containsKey(t(stays)), stays + " is not a gameplay switch");
    }

    @Test void givenEveryGroup_whenRead_thenItHasAllSevenLanguagesAndAllMeansTheShippedValues() throws Exception {
        var gameplay = gameplay();
        assertEquals(List.of("difficulty", "keep-inventory", "day-length"),
                gameplay.groups().stream().map(SetupDefinition.Group::id).toList());
        for (var group : gameplay.groups())
            for (String code : List.of("en", "de", "fr", "es", "it", "pt_br", "ru", "zh_cn", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el")) {
                assertFalse(group.label().getOrDefault(code, "").isBlank(), group.id() + " label " + code);
                assertFalse(group.description().getOrDefault(code, "").isBlank(), group.id() + " description " + code);
            }
        assertEquals(Set.of("difficulty", "keep-inventory", "day-length"), gameplay.groupsOf("all"));
        assertEquals(Set.of("difficulty", "day-length"), gameplay.groupsOf("recommended"));
        var recommended = gameplay.values(gameplay.groupsOf("recommended"), target -> Boolean.TRUE);
        assertEquals(true, recommended.get(t("difficulty.enabled")));
        assertEquals(false, recommended.get(t("difficulty.keep-inventory.enabled")));
    }
}
