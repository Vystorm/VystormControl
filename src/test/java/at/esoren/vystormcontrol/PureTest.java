package at.esoren.vystormcontrol;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class PureTest {
    @org.junit.jupiter.api.Test void archiveExpiryOnlyRemovesMonthlyLogs(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        for (String name : java.util.List.of("2025-11.log", "2025-12.log", "notes.log")) java.nio.file.Files.writeString(dir.resolve(name), "log");
        var now = java.time.YearMonth.of(2026, 11);
        FullMode.pruneArchive(dir, now, 0);
        assertTrue(java.nio.file.Files.exists(dir.resolve("2025-11.log")));
        FullMode.pruneArchive(dir, now, 12);
        assertFalse(java.nio.file.Files.exists(dir.resolve("2025-11.log")));
        assertTrue(java.nio.file.Files.exists(dir.resolve("2025-12.log")));
        assertTrue(java.nio.file.Files.exists(dir.resolve("notes.log")));
    }

    @Test void chunkFilterAndPaginationIncludeTheLastMatch() {
        var view = new ControlState.View();
        var chunks = java.util.stream.IntStream.range(0, 76).mapToObj(i -> new int[]{i, -5}).toList();
        view.forceFilter = "-5";
        view.forcePage = 2;
        assertEquals(72, view.chunkPage(chunks, 36).getFirst()[0]);
        view.forceFilter = "75 -5";
        assertEquals(75, view.chunkPage(chunks, 36).getFirst()[0]);
        assertEquals(0, view.forcePage);
    }

    static final List<RuleList.Row> ROWS = List.of(
            new RuleList.Row("spawn_phantoms", "Phantome", "Spawn phantoms", "doInsomnia", "doInsomnia", "spawning", false),
            new RuleList.Row("raids", "Überfälle", "Raids", "raids", "disableRaids", "mobs", true),
            new RuleList.Row("keep_inventory", "Inventar behalten", "Keep inventory", "keep_inventory", "keepInventory", "player", true),
            new RuleList.Row("pvp", "PvP", "PvP", "pvp", null, "player", false));

    static List<String> ids(List<RuleList.Row> rows) { return rows.stream().map(RuleList.Row::id).toList(); }

    @Test
    void givenSearch_whenFiltered_thenOwnLabelEnglishAndOldNamesMatch() {
        assertEquals(List.of("spawn_phantoms"), ids(RuleList.filter(ROWS, "all", "insomnia", false, Set.of(), List.of())));
        assertEquals(List.of("spawn_phantoms"), ids(RuleList.filter(ROWS, "all", "phantom", false, Set.of(), List.of())));
        assertEquals(List.of("raids"), ids(RuleList.filter(ROWS, "all", "disableraids", false, Set.of(), List.of())));
        assertEquals(List.of("keep_inventory"), ids(RuleList.filter(ROWS, "all", "inventar", false, Set.of(), List.of())));
        assertEquals(List.of("keep_inventory"), ids(RuleList.filter(ROWS, "all", "keep inv", false, Set.of(), List.of())));
    }

    @Test
    void givenTabs_whenFiltered_thenCategoryFavouritesRecentAndChanged() {
        assertEquals(List.of("keep_inventory", "pvp"), ids(RuleList.filter(ROWS, "player", "", false, Set.of(), List.of())));
        assertEquals(List.of("pvp"), ids(RuleList.filter(ROWS, "favourites", "", false, Set.of("pvp"), List.of())));
        assertEquals(List.of("pvp", "raids"), ids(RuleList.filter(ROWS, "recent", "", false, Set.of(), List.of("pvp", "raids"))));
        assertEquals(List.of("raids", "keep_inventory"), ids(RuleList.filter(ROWS, "all", "", true, Set.of(), List.of())));
    }

    @Test
    void givenPending_whenStagedBackToNow_thenDropped() {
        ControlState.View v = new ControlState.View();
        v.stage("world", "pvp", true, false);
        assertEquals(Map.of("pvp", false), v.pending("world"));
        v.stage("world", "pvp", true, true);
        assertTrue(v.pending("world").isEmpty());
        for (int i = 0; i < 12; i++) v.used("r" + i);
        assertEquals(ControlState.RECENT, v.recent.size());
        assertEquals("r11", v.recent.getFirst());
        assertTrue(v.toggleFavourite("pvp"));
        assertFalse(v.toggleFavourite("pvp"));
    }

    static YamlConfiguration yaml(String text) throws Exception {
        YamlConfiguration y = new YamlConfiguration();
        y.loadFromString(text);
        return y;
    }

    @Test
    void givenWorldsFile_whenRead_thenManagedAspectsFollowWorldsRules() throws Exception {
        YamlConfiguration worlds = yaml("""
                format: 1
                worlds:
                  Farm:
                    time-lock: noon
                    weather-lock: "off"
                    spawn: "10 64 10 0 0"
                    difficulty: hard
                    game-mode: ''
                    border:
                      size: 2000
                  plain:
                    time-lock: "off"
                """);
        var farm = WorldsLink.managed(WorldsLink.section(worlds, "farm"), yaml(""));
        assertEquals(Map.of(WorldsLink.Aspect.TIME, "noon", WorldsLink.Aspect.SPAWN, "10 64 10 0 0", WorldsLink.Aspect.DIFFICULTY, "hard",
                WorldsLink.Aspect.BORDER, "2000"), farm);
        assertTrue(WorldsLink.managed(WorldsLink.section(worlds, "plain"), yaml("")).isEmpty());
        assertTrue(WorldsLink.managed(WorldsLink.section(worlds, "missing"), yaml("")).isEmpty());
        var rulesOff = WorldsLink.managed(WorldsLink.section(worlds, "Farm"), yaml("world-rules:\n  enabled: false\nborder:\n  enabled: false\n"));
        assertTrue(rulesOff.isEmpty(), "world-rules and border switched off in Worlds: nothing is managed");
    }

    @Test
    void givenSections_whenListed_thenOwnAndVanillaNode() {
        assertEquals(List.of("vystormcontrol.world.rules", "minecraft.command.gamerule"), Section.RULES.nodes());
        assertEquals(List.of("vystormcontrol.log"), Section.LOG.nodes());
        assertEquals(WorldsLink.Aspect.TIME, WorldActions.lockOf("advance_time"));
        assertNull(WorldActions.lockOf("pvp"));
        assertEquals("2000", WorldActions.fmt(2000.0));
        assertEquals("1.50", WorldActions.fmt(1.5));
    }

    @Test
    void givenHostileLogValue_whenCleaned_thenNoBreaksOrColours() {
        String hostile = "a" + (char) 0x202e + "b" + (char) 0x2028 + "c" + (char) 0x85;
        assertTrue(LogLines.clean(hostile).chars().noneMatch(ch -> ch == 0x202e || ch == 0x2028 || ch == 0x85));
        assertFalse(LogLines.clean("x\r\ny§z").contains("\n"));
    }

    @Test
    void givenWorldsLink_whenOpeningGameRules_thenPanelIdAndWorldArgumentAsAgreed() throws Exception {
        String yml = new String(PureTest.class.getResourceAsStream("/plugin.yml").readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        assertEquals("name: VystormControl", yml.lines().findFirst().orElse(""), "Worlds looks the plugin up by this name");
        assertEquals("gamerules", WorldMenu.PANEL_RULES, "Core id vystormcontrol:gamerules");
        assertEquals("world-settings", WorldsLink.WORLD_PAGE, "Worlds' world page (1.19.0 and 1.21.0)");
        ControlState.View v = new ControlState.View();
        v.page = "border";
        assertTrue(WorldMenu.applyArg(v, "world_nether", "x", n -> n.equals("world_nether")));
        assertEquals("world_nether", v.world);
        assertEquals("rules", v.page);
        ControlState.View u = new ControlState.View();
        u.world = "world";
        assertFalse(WorldMenu.applyArg(u, "gone", "No world gone", n -> false));
        assertEquals("world", u.world, "chooser stays");
        assertEquals("No world gone", u.notice);
        assertFalse(WorldMenu.applyArg(new ControlState.View(), "", "x", n -> true));
    }

    @Test
    void givenChestConfirm_whenClickedTwice_thenOnlyTheSecondClickOfTheSameTokenWithin10sConfirms() {
        ControlState.View v = new ControlState.View();
        assertFalse(v.confirm("border:world:500", 1000));
        assertFalse(v.confirm("border:world:250", 2000), "another action re-arms instead of confirming");
        assertTrue(v.confirm("border:world:250", 5000));
        assertFalse(v.confirm("border:world:250", 5001), "one-shot");
        assertFalse(v.confirm("border:world:250", 16_000), "too late");
        assertNull(WorldMenu.parse(org.bukkit.GameMode.class, "nonsense"));
        assertEquals(org.bukkit.GameMode.CREATIVE, WorldMenu.parse(org.bukkit.GameMode.class, "creative"));
        String hostile = "a" + (char) 0x202e + "b" + (char) 0x2028 + "c" + (char) 0x85;
        assertTrue(LogLines.clean(hostile).chars().noneMatch(ch -> ch == 0x202e || ch == 0x2028 || ch == 0x85));
    }
}
