package at.esoren.vystormcontrol;

import static org.junit.jupiter.api.Assertions.*;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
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

/** Seven languages with the same keys and placeholders, tile labels at most 14 characters, every used key present. */
class LangTest {
    static final List<String> LANGUAGES = List.of("en", "de", "fr", "es", "it", "pt_br", "ru", "zh_cn", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el");
    static final Pattern PLACEHOLDER = Pattern.compile("\\{[a-z]+}");
    static final List<String> TILES = List.of("tab.", "time.day", "time.noon", "time.sunset", "time.night", "time.midnight", "time.clock",
            "weather.clear", "weather.rain", "weather.thunder", "vanilla-difficulty.peaceful", "vanilla-difficulty.easy", "vanilla-difficulty.normal", "vanilla-difficulty.hard",
            "vanilla-difficulty.open-plugin", "vanilla-difficulty.open-admin", "chest.per-player", "mode.", "spawn.here", "spawn.pick", "spawn.portals-here", "border.apply", "border.center-here", "border.center-pick",
            "detail.all-worlds", "detail.reset", "footer.copy", "footer.discard", "managed.open", "badge.pending", "badge.changed", "badge.new", "badge.worlds", "stab.");

    static YamlConfiguration load(String code) {
        try (InputStream in = LangTest.class.getResourceAsStream("/lang/" + code + ".yml")) {
            assertNotNull(in, code);
            return YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (java.io.IOException e) { throw new AssertionError(e); }
    }

    static Set<String> placeholders(String s) {
        Set<String> out = new TreeSet<>();
        Matcher m = PLACEHOLDER.matcher(s == null ? "" : s);
        while (m.find()) out.add(m.group());
        return out;
    }

    /** 0.9.0: captions in Kv rows and tabs that Core screens cut above about 11 characters. */
    static final List<String> CAPTIONS = List.of("player.spawn", "player.first", "server.info.tps", "server.info.whitelist", "server.info.idle",
            "server.tick.rate", "detail.after", "detail.default", "detail.others", "stab.whitelist", "stab.forceload", "difficulty.menu.tab",
            "difficulty.admin.cap-mob-health", "difficulty.admin.cap-mob-damage", "difficulty.admin.cap-player-damage", "difficulty.admin.cap-xp");

    /** 0.9.0: the world page tabs (rules, time, weather, difficulty ...) stay at most 10 characters in every language. */
    @Test
    void givenSevenLanguages_whenWorldTabsRead_thenEachIsAtMostTenCharacters() {
        for (String code : LANGUAGES) {
            YamlConfiguration y = load(code);
            var tabs = y.getConfigurationSection("tab");
            assertNotNull(tabs, code);
            for (String key : tabs.getKeys(false)) {
                String s = tabs.getString(key);
                assertTrue(s.codePointCount(0, s.length()) <= 10, code + " tab." + key + ": " + s);
            }
        }
    }

    @Test
    void givenSevenLanguages_whenKvAndTabCaptionsRead_thenNoneIsCutOnAScreen() {
        for (String code : LANGUAGES) {
            YamlConfiguration y = load(code);
            for (String key : CAPTIONS) {
                String s = y.getString(key);
                assertNotNull(s, code + " " + key);
                assertTrue(s.codePointCount(0, s.length()) <= 12, code + " " + key + ": " + s);
            }
            String subtitle = y.getString("home.subtitle");
            assertFalse(subtitle.startsWith("Control"), code + ": the home subtitle repeats the title: " + subtitle);
        }
    }

    @Test
    void givenSevenLanguages_whenCompared_thenSameKeysAndPlaceholders() {
        YamlConfiguration en = load("en");
        Set<String> keys = en.getKeys(true);
        for (String code : LANGUAGES) {
            YamlConfiguration y = load(code);
            assertEquals(new TreeSet<>(keys), new TreeSet<>(y.getKeys(true)), code);
            for (String k : y.getKeys(true))
                for (String part : k.split("[.]")) assertFalse(Set.of("true", "false").contains(part), code + ": YAML read on/off/yes/no as a boolean key in " + k);
            for (String k : keys) if (en.isString(k)) assertEquals(placeholders(en.getString(k)), placeholders(y.getString(k)), code + " " + k);
        }
    }

    @Test
    void givenOwnSwitches_whenLooked_up_thenNameAndDescriptionInEveryLanguage() {
        for (String code : LANGUAGES) {
            YamlConfiguration y = load(code);
            for (String key : FullMode.OWN_SWITCHES) {
                assertTrue(y.isString("switch-names." + key), code + ": switch-names." + key);
                assertTrue(y.isString("switches." + key), code + ": switches." + key);
                if (!code.equals("en")) assertNotEquals(load("en").getString("switch-names." + key), y.getString("switch-names." + key), code + " " + key);
            }
        }
    }

    @Test
    void givenTiles_whenMeasured_thenAtMost14Characters() {
        for (String code : LANGUAGES) {
            YamlConfiguration y = load(code);
            for (String k : y.getKeys(true)) {
                if (!y.isString(k) || TILES.stream().noneMatch(t -> t.endsWith(".") ? k.startsWith(t) : k.equals(t))) continue;
                assertTrue(y.getString(k).codePointCount(0, y.getString(k).length()) <= 14, code + " " + k + " = " + y.getString(k));
            }
            String fav = y.getString("cat.favourites-n").replace("{count}", "99");
            assertTrue(fav.length() <= 14, code + " favourites " + fav);
            for (String k : y.getConfigurationSection("cat").getKeys(false))
                if (!k.equals("favourites-n")) assertTrue(y.getString("cat." + k).length() <= 14, code + " cat." + k);
        }
    }

    @Test
    void givenSources_whenScanned_thenEveryLiteralKeyExists() throws Exception {
        YamlConfiguration en = load("en");
        Pattern call = Pattern.compile("(?:plain|send|ref|text|component)\\((?:[a-zA-Z().]+, )?\"([a-z][a-z0-9.-]+)\"");
        List<String> missing = new ArrayList<>();
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            for (Path f : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                Matcher m = call.matcher(Files.readString(f));
                // The difficulty part's calls go through PartLang, which puts "difficulty." in front.
                String prefix = part(f) ? "difficulty." : "";
                while (m.find()) {
                    String key = m.group(1);
                    if (key.startsWith("game-rules.") || key.endsWith(".") || key.equals("en")) continue;
                    if (!en.contains(prefix + key)) missing.add(f.getFileName() + ": " + prefix + key);
                }
            }
        }
        assertEquals(List.of(), missing);
    }

    static boolean part(Path f) { return f.toString().replace('\\', '/').contains("/vystormcontrol/difficulty/"); }

    /**
     * Control's own texts and the difficulty part's never share a key: the part has exactly one top-level section
     * "difficulty", Control's own code never names a key under it, and Control's vanilla difficulty page lives under
     * "vanilla-difficulty".
     */
    @Test
    void givenControlAndThePart_whenCompared_thenNoKeyCollides() throws Exception {
        for (String code : LANGUAGES) {
            List<String> raw = Files.readAllLines(Path.of("src/main/resources/lang/" + code + ".yml"), StandardCharsets.UTF_8);
            assertEquals(1, raw.stream().filter(l -> l.startsWith("difficulty:")).count(), code + ": one top-level difficulty section");
            assertEquals(1, raw.stream().filter(l -> l.startsWith("vanilla-difficulty:")).count(), code);
            Set<String> tops = new java.util.HashSet<>();
            for (String l : raw) if (!l.isEmpty() && !l.startsWith(" ") && !l.startsWith("#")) assertTrue(tops.add(l.split(":")[0]), code + ": top-level key twice: " + l);
            YamlConfiguration y = load(code);
            assertTrue(y.isConfigurationSection("difficulty.commands.difficulty"), code);
            assertTrue(y.isString("vanilla-difficulty.title"), code);
        }
        Pattern call = Pattern.compile("(?:plain|send|ref|text|component)\\((?:[a-zA-Z().]+, )?\"(difficulty\\.[a-z0-9.-]*)\"");
        List<String> found = new ArrayList<>();
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            for (Path f : files.filter(p -> p.toString().endsWith(".java") && !part(p)).toList()) {
                Matcher m = call.matcher(Files.readString(f));
                while (m.find()) found.add(f.getFileName() + ": " + m.group(1));
            }
        }
        assertEquals(List.of(), found, "Control's own code names a key in the part's section");
    }
}
