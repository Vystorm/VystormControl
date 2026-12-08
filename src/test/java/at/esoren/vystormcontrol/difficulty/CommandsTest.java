package at.esoren.vystormcontrol.difficulty;

import static at.esoren.vystormcontrol.difficulty.DifficultyPart.RootAction.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.commands.CommandRegistration;
import Vystorm.vystorm_core.commands.CommandTesting;
import Vystorm.vystorm_core.lang.Lang;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.bukkit.command.BlockCommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

class CommandsTest {
    static final Set<String> PROFILES = Set.of("vanilla", "relaxed", "normal", "hard", "brutal");

    static DifficultyPart.RootAction act(boolean player, boolean on, boolean vanillaPerm, String args) {
        return DifficultyPart.rootAction(player, on, vanillaPerm, args, PROFILES::contains);
    }

    @Test void givenTheConsoleOrACommandBlock_whenTypingDifficultyHard_thenItAlwaysReachesVanilla() {
        assertEquals(VANILLA, act(false, true, true, "hard"));
        assertEquals(VANILLA, act(false, true, false, "peaceful"));
        assertEquals(VANILLA, act(false, false, false, "hard"), "even with the plugin switched off");
        assertEquals(VANILLA_CONSOLE_HINT, act(false, true, true, ""), "bare: vanilla answer plus one hint line");
    }

    @Test void givenAnOp_whenTypingAVanillaName_thenVanillaWithAHint() {
        assertEquals(VANILLA_PLAYER_HINT, act(true, true, true, "hard"));
        assertEquals(VANILLA_PLAYER_HINT, act(true, true, true, "Peaceful"));
        assertEquals(CHOOSE, act(true, true, true, "brutal"), "brutal is no vanilla name");
    }

    @Test void givenAPlayerWithoutTheVanillaPermission_whenTypingAProfile_thenItIsTheirOwnChoice() {
        assertEquals(CHOOSE, act(true, true, false, "hard"));
        assertEquals(CHOOSE, act(true, true, false, "relaxed"));
        assertEquals(UNKNOWN, act(true, true, false, "peaceful"), "peaceful is no shipped profile");
        assertEquals(UNKNOWN, act(true, true, false, "hard now"));
        assertEquals(MENU, act(true, true, false, null));
        assertEquals(MENU, act(true, true, false, "  "));
    }

    @Test void givenThePluginSwitchedOff_whenAPlayerTypesIt_thenVanillaForOpsAndOffForOthers() {
        assertEquals(VANILLA, act(true, false, true, "hard"));
        assertEquals(VANILLA, act(true, false, true, ""));
        assertEquals(OFF, act(true, false, false, "hard"));
    }

    @Test void personalRootAndWorldOptions() throws Exception {
        assertFalse(org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(
                Path.of("src/main/resources/config.yml").toFile()).getBoolean(Feature.REPLACE_COMMAND.full()));
        var none = WorldSettings.World.VANILLA.withAllowed(Set.of());
        WorldSettings worlds = new WorldSettings();
        worlds.put("default", none);
        var loaded = WorldSettings.read(worlds.write(), new java.util.ArrayList<>()).fallback();
        assertFalse(Resolver.allowed(loaded.allowed(), "vanilla"));
    }

    @Test void personalCommandChoosesHardForStaff() throws IOException {
        DifficultyPart part = mock(DifficultyPart.class);
        Player op = mock(Player.class);
        when(op.hasPermission(anyString())).thenReturn(true);
        when(op.getLocale()).thenReturn("en_us");
        Plugin host = mock(Plugin.class);
        when(host.getName()).thenReturn("VystormControl");
        when(host.isEnabled()).thenReturn(true);
        doCallRealMethod().when(part).personalRoot(any(), anyString());
        var cmd = CommandTesting.detached(host, lang(), DifficultyCommands.spec(part, "vdifficulty"));
        cmd.execute(op, "vdifficulty", new String[]{"hard"});
        verify(part).set(op, "hard", null);
        verify(part, never()).vanilla(any(), any());
    }

    private static DifficultyPart worldPart() throws ReflectiveOperationException {
        DifficultyPart part = mock(DifficultyPart.class, CALLS_REAL_METHODS);
        var bundle = DifficultyPart.class.getDeclaredField("lang");
        bundle.setAccessible(true);
        bundle.set(part, mock(PartLang.class));
        part.worlds = new WorldSettings();
        return part;
    }

    @Test void invalidWorldInputPreservesTheRuleAndDoesNotSave() throws Exception {
        DifficultyPart part = worldPart();
        var before = WorldSettings.World.VANILLA.withKeep(true, DeathLoss.KeepMode.HOTBAR_ARMOUR, 42);
        part.worlds.put("default", before);
        Player admin = PanelsTest.player();
        for (String input : List.of("on ful", "on percent -1", "on percent 101", "on percent ten", "on full 30 extra")) {
            part.worldCommand(admin, "default", "keepinventory", input);
            assertEquals(before, part.settings("default"));
        }
        verify(part, never()).saveWorlds();
        verify(part.lang(), times(5)).send(eq(admin), eq("world-keep-usage"), any(Object[].class));
    }

    @Test void failedSaveRestoresExplicitAndInheritedWorlds() throws Exception {
        DifficultyPart part = worldPart();
        Player admin = PanelsTest.player();
        var before = WorldSettings.World.VANILLA.withBase("normal");
        part.worlds.put("default", before);
        part.worlds.put("nether", before);
        doReturn(false).when(part).saveWorlds();
        for (String world : List.of("default", "new", "nether")) {
            assertFalse(part.saveWorld(admin, world, before.withBase("hard")));
            assertEquals(before, part.settings(world));
        }
        assertFalse(part.worlds.explicit().containsKey("new"));
        verify(part, never()).profilesChanged();
        verify(part.lang(), times(3)).send(admin, "save-failed");
    }

    @Test void legacyEmptyAllowedListStillAllowsAllAndNewEmptyListAllowsNone() throws Exception {
        var settings = WorldSettings.read("default: {allowed-profiles: []}", new java.util.ArrayList<>());
        assertTrue(Resolver.allowed(settings.of("inherited").allowed(), "future-profile"));
        DifficultyPart part = worldPart();
        part.profiles = mock(ProfileRegistry.class);
        when(part.profiles.ids()).thenReturn(List.of("hard"));
        var none = part.allowedProfile(settings.fallback(), "hard", false);
        assertFalse(Resolver.allowed(none.allowed(), "hard"));
        assertTrue(Resolver.allowed(part.allowedProfile(none, "hard", true).allowed(), "hard"));
    }

    @Test void chestPagesClampToAvailableProfiles() {
        assertEquals(0, ChestMenus.page(5, 14, 14));
        assertEquals(1, ChestMenus.page(5, 15, 14));
        assertEquals(1, ChestMenus.page(5, 36, 18));
        assertEquals(0, ChestMenus.page(5, 0, 18));
    }

    @Test void profileRemovalRunsOnlyFromTheNamedConfirmation() throws Exception {
        DifficultyPart part = worldPart();
        var api = mock(Vystorm.vystorm_core.API.class, RETURNS_DEEP_STUBS);
        doReturn(api).when(part).core();
        var admin = PanelsTest.player();
        part.profiles = mock(ProfileRegistry.class);
        when(part.profiles.get("hard")).thenReturn(RulesTest.ALL.get("hard"));
        when(part.profiles.delete("hard")).thenReturn(true);
        doNothing().when(part).profilesChanged();
        Runnable back = mock(Runnable.class);
        part.requestDelete(admin, "hard", null, back);
        verify(part.lang()).plain(admin, "delete-review", "id", "hard");
        var yes = org.mockito.ArgumentCaptor.forClass(Runnable.class);
        verify(api.dialogs()).confirm(isNull(), eq(admin), isNull(), isNull(), yes.capture(), eq(back), any());
        verify(part.profiles, never()).delete(anyString());
        yes.getValue().run();
        verify(part.profiles).delete("hard");
        verify(back).run();
    }

    static Lang lang() throws IOException {
        Map<String, String> files = new HashMap<>();
        for (String code : LangTest.LANGUAGES) files.put(code, Files.readString(Path.of("src/main/resources/lang/" + code + ".yml")));
        return Lang.create("VystormControl", files);
    }

    @Test void givenTheTree_whenSuggested_thenSubcommandsAndNoConflicts() throws IOException {
        Plugin plugin = mock(Plugin.class);
        when(plugin.getName()).thenReturn("VystormControl");
        when(plugin.isEnabled()).thenReturn(true);
        CommandRegistration r = CommandTesting.detached(plugin, lang(), DifficultyCommands.spec(null, "difficulty", "vdifficulty"));
        assertEquals(List.of(), r.conflicts());
        Player admin = mock(Player.class);
        when(admin.hasPermission(anyString())).thenReturn(true);
        when(admin.getLocale()).thenReturn("en_us");
        assertTrue(r.suggest(admin, "difficulty", new String[]{"world","default","keepinventory","on","ho"}).contains("hotbar-armour"));
        List<String> subs = r.suggest(admin, "difficulty", new String[]{""});
        for (String s : List.of("set", "keepinventory", "info", "menu", "simulate", "admin", "world", "profile", "cleanup", "reload"))
            assertTrue(subs.contains(s), "missing " + s + " in " + subs);
        Player player = mock(Player.class);
        when(player.hasPermission(anyString())).thenAnswer(a -> !((String) a.getArgument(0)).endsWith(".admin"));
        when(player.getLocale()).thenReturn("de_de");
        List<String> playerSubs = r.suggest(player, "difficulty", new String[]{""});
        assertFalse(playerSubs.contains("cleanup"), playerSubs.toString());
        assertTrue(playerSubs.contains("set"), playerSubs.toString());
    }

    @Test void givenTheConsole_whenItRunsTheRoot_thenTheHandlerGetsTheWholeArgument() throws IOException {
        DifficultyPart p = mock(DifficultyPart.class);
        Plugin host = mock(Plugin.class);
        when(host.getName()).thenReturn("VystormControl");
        when(host.isEnabled()).thenReturn(true);
        CommandRegistration r = CommandTesting.detached(host, lang(), DifficultyCommands.spec(p, "difficulty", "vdifficulty"));
        ConsoleCommandSender console = mock(ConsoleCommandSender.class);
        when(console.hasPermission(anyString())).thenReturn(true);
        r.execute(console, "difficulty", new String[]{"hard"});
        verify(p).root(console, "hard");
        BlockCommandSender block = mock(BlockCommandSender.class);
        when(block.hasPermission(anyString())).thenReturn(true);
        r.execute(block, "difficulty", new String[]{"peaceful"});
        verify(p).root(block, "peaceful");
        r.execute(console, "difficulty", new String[]{"profile", "set", "hard", "mobs.health", "1.5"});
        verify(p).profileSet(console, "hard", "mobs.health", "1.5");
        r.execute(console, "difficulty", new String[]{"set", "brutal", "Someone"});
        verify(p).set(console, "brutal", "Someone");
    }
}
