package at.esoren.vystormcontrol.difficulty;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

/** The seven language files: same keys, same placeholders, list shapes, and every key the code uses exists. */
class LangTest {
    static final List<String> LANGUAGES = List.of("en", "de", "fr", "es", "it", "pt_br", "ru", "zh_cn", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{[a-z_-]+}");
    /** lang.send(x, "key" / lang.plain(x, "key" / component / lines / actionBar, lang.ref("key"), ctx.text("key". */
    private static final Pattern USED = Pattern.compile("(?:lang(?:\\(\\))?\\.(?:send|plain|component|lines|actionBar)\\([^,()]+(?:\\([^()]*\\))?,\\s*|lang(?:\\(\\))?\\.ref\\(|ctx\\.text\\(|PartLang\\.key\\()\"([a-z0-9_.-]+)\"");

    /** The part's texts: the "difficulty" section of Control's language file, as its own file (keys without the prefix). */
    static YamlConfiguration load(String code) {
        YamlConfiguration all = YamlConfiguration.loadConfiguration(new File("src/main/resources/lang/" + code + ".yml"));
        var section = all.getConfigurationSection("difficulty");
        assertNotNull(section, code + ": no difficulty section");
        YamlConfiguration out = new YamlConfiguration();
        for (String key : section.getKeys(true)) if (!section.isConfigurationSection(key)) out.set(key, section.get(key));
        return out;
    }

    static boolean part(Path f) { return f.toString().replace('\\', '/').contains("/vystormcontrol/difficulty/"); }

    private static String text(YamlConfiguration lang, String key) {
        return lang.isList(key) ? String.join("\n", lang.getStringList(key)) : lang.getString(key, "");
    }

    private static Set<String> placeholders(String text) {
        Set<String> found = new TreeSet<>();
        for (Matcher m = PLACEHOLDER.matcher(text); m.find(); ) found.add(m.group());
        return found;
    }

    @Test void givenEveryTranslation_whenComparedWithEnglish_thenKeysPlaceholdersAndListShapesMatch() {
        YamlConfiguration en = load("en");
        for (String code : LANGUAGES) {
            YamlConfiguration lang = load(code);
            assertEquals(en.getKeys(true), lang.getKeys(true), code);
            for (String key : en.getKeys(true)) {
                if (en.isConfigurationSection(key)) continue;
                if (!en.isList(key)) assertFalse(text(lang, key).isBlank(), code + " " + key + " is blank");
                assertEquals(placeholders(text(en, key)), placeholders(text(lang, key)), code + " " + key);
                if (en.isList(key)) assertEquals(en.getStringList(key).size(), lang.getStringList(key).size(), code + " " + key);
            }
        }
    }

    @Test void givenTheSources_whenScanned_thenEveryLiteralKeyExistsInEnglish() throws IOException {
        YamlConfiguration en = load("en");
        List<String> missing = new ArrayList<>();
        int found = 0;
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            for (Path f : files.filter(p -> p.toString().endsWith(".java") && part(p)).toList()) {
                Matcher m = USED.matcher(Files.readString(f));
                while (m.find()) { found++; if (!en.contains(m.group(1))) missing.add(f.getFileName() + ": " + m.group(1)); }
            }
        }
        assertTrue(found > 60, "the scan found only " + found + " keys");
        assertEquals(List.of(), missing);
    }

    @Test void givenTheBuiltKeys_whenLookedUp_thenEachExists() {
        YamlConfiguration en = load("en");
        List<String> keys = new ArrayList<>();
        for (Setting s : Setting.values()) { keys.add(s.label()); keys.add(s.description()); }
        for (Setting.Group g : Setting.Group.values()) keys.add("groups." + g.id());
        for (DeathLoss.KeepMode m : DeathLoss.KeepMode.values()) keys.add("keep-mode." + m.id());
        for (Resolver.Source s : Resolver.Source.values()) keys.add("source." + s.id());
        for (String k : DifficultyPlaceholders.KEYS) keys.add("placeholder." + k);
        for (String p : ProfileFiles.PRESETS) keys.add("profiles." + p + ".name");
        for (String k : keys) assertTrue(en.isString(k), "missing " + k);
    }

    @Test void givenTheCommandKeys_whenRead_thenNamesStayEnglishInEveryLanguage() {
        for (String code : LANGUAGES) {
            YamlConfiguration lang = load(code);
            var sub = lang.getConfigurationSection("commands.difficulty.sub");
            assertNotNull(sub, code);
            for (String path : sub.getKeys(true)) if (path.endsWith(".name") || path.equals("name")) {
                String id = path.substring(0, path.length() - 5);
                assertEquals(id.substring(id.lastIndexOf('.') + 1), sub.getString(path), code + " " + path);
            }
            assertTrue(lang.getStringList("commands.difficulty.aliases").isEmpty(), code + ": no localized root aliases");
        }
    }

    @Test void givenTheTexts_whenRead_thenNoRawArgumentTags() {
        for (String code : LANGUAGES) {
            YamlConfiguration lang = load(code);
            for (String key : lang.getKeys(true)) if (!lang.isConfigurationSection(key)) assertFalse(text(lang, key).contains("<arg"), code + " " + key);
        }
    }
}
