package at.esoren.vystormcontrol;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.actions.ActionPreview;
import Vystorm.vystorm_core.compat.gamerule.GameRuleCategory;
import Vystorm.vystorm_core.compat.gamerule.GameRuleInfo;
import Vystorm.vystorm_core.compat.gamerule.GameRuleKind;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.PanelSession;
import Vystorm.vystorm_core.panel.PanelTesting;
import com.google.gson.JsonObject;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

/**
 * Every page of the World menu, rendered and checked with Core's panel schema (the same check the screen route runs):
 * Control 0.1.0 sent empty texts, empty toggle labels and number ranges of millions of steps, Core refused every page and
 * the menu always opened as a chest. Rendered with and without the screen layout blocks.
 */
class WorldMenuRenderTest {
    final UUID admin = UUID.randomUUID();

    @AfterEach
    void reset() { Look.force((Boolean) null); }

    record Setup(FullMode plugin, WorldMenu menu, Player player, ControlState state, World world) {}

    static GameRuleInfo bool(String id, boolean value, boolean def, GameRuleCategory c) {
        return new GameRuleInfo(id, id, id, GameRuleKind.BOOLEAN, 0, 1, value, def, c, false, true);
    }

    static GameRuleInfo integer(String id, int min, int max, int value, int def) {
        return new GameRuleInfo(id, id, id, GameRuleKind.INTEGER, min, max, value, def, GameRuleCategory.WORLD, false, true);
    }

    Setup setup(MockedStatic<Bukkit> bukkit) {
        FullMode plugin = mock(FullMode.class);
        when(plugin.owner()).thenReturn(mock(org.bukkit.plugin.java.JavaPlugin.class));
        API core = mock(API.class, RETURNS_DEEP_STUBS);
        Lang lang = mock(Lang.class);
        when(lang.ref(anyString())).thenAnswer(i -> i.getArgument(0));
        when(lang.plain(any(org.bukkit.command.CommandSender.class), anyString(), any(Object[].class))).thenAnswer(i -> i.getArgument(1));
        ControlState state = new ControlState();
        WorldsLink worlds = mock(WorldsLink.class);
        when(worlds.managed(anyString())).thenReturn(Map.of());
        WorldActions actions = mock(WorldActions.class);
        when(actions.show(any(), any())).thenAnswer(i -> String.valueOf((Object) i.getArgument(1)));
        ActionPreview preview = new ActionPreview("rule", "text", "world.setGameRule(X, false)", "/gamerule x false", null, "world", "x", "true", "false", false, List.of(), null);
        when(actions.rulePreview(any(), any(), any(), any(), any())).thenReturn(preview);
        when(actions.borderSizePreview(any(), any(), anyDouble(), anyLong())).thenReturn(preview);
        when(plugin.core()).thenReturn(core);
        when(plugin.lang()).thenReturn(lang);
        when(plugin.state()).thenReturn(state);
        when(plugin.worlds()).thenReturn(worlds);
        when(plugin.actions()).thenReturn(actions);
        when(plugin.hideDenied()).thenReturn(true);
        when(plugin.english(anyString())).thenAnswer(i -> i.getArgument(0));

        World w = mock(World.class), nether = mock(World.class);
        when(w.getName()).thenReturn("world");
        when(nether.getName()).thenReturn("world_nether");
        WorldBorder border = mock(WorldBorder.class);
        when(border.getSize()).thenReturn(59_999_968d);
        when(border.getCenter()).thenReturn(new Location(w, 0, 0, 0));
        when(border.getWarningDistance()).thenReturn(5);
        when(border.getWarningTime()).thenReturn(15);
        when(border.getDamageAmount()).thenReturn(0.2);
        when(border.getDamageBuffer()).thenReturn(5d);
        when(w.getWorldBorder()).thenReturn(border);
        when(w.getDifficulty()).thenReturn(Difficulty.NORMAL);
        when(w.getSpawnLocation()).thenReturn(new Location(w, 0, 64, 0));
        when(w.getTime()).thenReturn(6000L);
        bukkit.when(Bukkit::getWorlds).thenReturn(List.of(w, nether));
        bukkit.when(() -> Bukkit.getWorld("world")).thenReturn(w);
        bukkit.when(() -> Bukkit.getWorld("world_nether")).thenReturn(nether);
        bukkit.when(Bukkit::getName).thenReturn("Purpur");
        bukkit.when(Bukkit::getBukkitVersion).thenReturn("26.3-R0.1-SNAPSHOT");
        bukkit.when(Bukkit::getDefaultGameMode).thenReturn(GameMode.SURVIVAL);

        var gr = core.compat().gameRules();
        List<GameRuleInfo> rules = List.of(bool("spawn_mobs", true, true, GameRuleCategory.SPAWNING), bool("spawn_phantoms", true, true, GameRuleCategory.SPAWNING),
                integer("respawn_radius", 0, Integer.MAX_VALUE, 10, 10), integer("max_command_sequence_length", 0, Integer.MAX_VALUE, 2_000_000, 65536),
                integer("fire_spread_radius_around_player", -1, Integer.MAX_VALUE, 128, 128));
        when(gr.rules(any())).thenReturn(rules);
        when(gr.label(any(), anyString())).thenAnswer(i -> "Label " + i.getArgument(1));
        when(gr.description(any(), anyString())).thenReturn("What the rule does.");
        when(gr.categoryLabel(any(), any())).thenReturn("Spawning");
        when(gr.claims().claims(anyString(), anyString())).thenReturn(List.of());
        when(gr.value(any(), anyString())).thenReturn(Optional.of(Boolean.TRUE));
        when(gr.rule(any(), anyString())).thenAnswer(i -> rules.stream().filter(r -> r.id().equals(i.getArgument(1))).findFirst());
        when(core.compat().gameRules().value(any(), eq("advance_time"))).thenReturn(Optional.of(Boolean.TRUE));
        when(core.admin().actions().missing(any(), any())).thenReturn(null);
        when(core.admin().actions().log(any()).recent(anyInt())).thenReturn(List.of());

        Player p = mock(Player.class);
        when(p.getUniqueId()).thenReturn(admin);
        when(p.getWorld()).thenReturn(w);
        when(p.hasPermission(anyString())).thenReturn(true);
        bukkit.when(Bukkit::getPluginManager).thenReturn(mock(org.bukkit.plugin.PluginManager.class));
        when(plugin.owner().getName()).thenReturn("VystormControl");
        when(plugin.owner().getDataFolder()).thenReturn(new java.io.File("build/tmp/world-menu-test"));
        when(plugin.owner().getLogger()).thenReturn(java.util.logging.Logger.getLogger("test"));
        when(plugin.sky()).thenReturn(new SkyActions(plugin));   // the 0.5.0 Time and Weather cards
        when(plugin.weatherLengths()).thenReturn(new WeatherLengths(plugin));
        when(plugin.timeSync()).thenReturn(new TimeSync(plugin));
        WorldMenu menu = new WorldMenu(plugin);
        when(plugin.menu()).thenReturn(menu);
        EntriesRenderTest.wireEntries(plugin);
        return new Setup(plugin, menu, p, state, w);
    }

    @Test void chestRulesStageDiscardAndConfirmTheReviewedBatch() {
        var originalItems = ControlChest.items;
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            Setup s = setup(bukkit);
            ControlChest.items = m -> mock(org.bukkit.inventory.ItemStack.class);
            var inventory = mock(org.bukkit.inventory.Inventory.class);
            when(inventory.getSize()).thenReturn(54);
            var platform = s.plugin().core().compat().platform();
            when(platform.createInventory(any(), anyInt(), nullable(net.kyori.adventure.text.Component.class))).thenAnswer(call -> {
                org.bukkit.inventory.InventoryHolder holder = call.getArgument(0);
                when(inventory.getHolder()).thenReturn(holder);
                return inventory;
            });
            ControlChest.rules(s.plugin(), s.player(), 0);
            var event = mock(org.bukkit.event.inventory.InventoryClickEvent.class);
            when(event.getInventory()).thenReturn(inventory);
            when(event.getClickedInventory()).thenReturn(inventory);
            when(event.getWhoClicked()).thenReturn(s.player());
            when(event.getClick()).thenReturn(org.bukkit.event.inventory.ClickType.LEFT);
            var clicks = new ControlChest.Clicks();
            clicks.click(event);
            var pending = s.state().of(s.player().getUniqueId()).pending("world");
            assertEquals(Map.of("spawn_mobs", false), pending);
            verify(s.plugin().actions(), never()).apply(any(), any(), any(), any());
            when(event.getRawSlot()).thenReturn(47);
            clicks.click(event);
            assertTrue(pending.isEmpty());
            when(event.getRawSlot()).thenReturn(2);
            clicks.click(event);
            var dialogs = s.plugin().core().dialogs();
            @SuppressWarnings("unchecked")
            var typed = (org.mockito.ArgumentCaptor<java.util.function.Consumer<String>>) (org.mockito.ArgumentCaptor<?>)
                    org.mockito.ArgumentCaptor.forClass(java.util.function.Consumer.class);
            verify(dialogs).prompt(any(), eq(s.player()), anyString(), anyString(), anyString(), typed.capture(), any(), any());
            typed.getValue().accept("37");
            assertEquals(Map.of("respawn_radius", 37), pending);
            when(event.getRawSlot()).thenReturn(51);
            clicks.click(event);
            var confirm = org.mockito.ArgumentCaptor.forClass(Runnable.class);
            verify(dialogs).confirm(any(), eq(s.player()), anyString(), anyString(), confirm.capture(), any(), any());
            verify(s.plugin().actions(), never()).apply(any(), any(), any(), any());
            confirm.getValue().run();
            verify(s.plugin().actions()).apply(eq(s.player()), eq(s.world()), eq(Map.of("respawn_radius", 37)), any());
            assertTrue(pending.isEmpty());
        } finally { ControlChest.items = originalItems; }
    }

    static PanelContext ctx(Player p) {
        Map<String, Object> store = new HashMap<>();
        PanelSession session = new PanelSession() {
            @Override public int id() { return 1; }
            @SuppressWarnings("unchecked") @Override public <T> T get(String key) { return (T) store.get(key); }
            @Override public void put(String key, Object value) { store.put(key, value); }
            @Override public void remove(String key) { store.remove(key); }
        };
        return new PanelContext() {
            @Override public Player player() { return p; }
            @Override public String arg() { return ""; }
            @Override public String text(String key, Object... placeholders) { return key; }
            @Override public Component component(String key, Object... placeholders) { return Component.text(key); }
            @Override public PanelSession session() { return session; }
        };
    }

    void everyPage(java.util.Set<String> caps) {
        Look.force(caps);
        String look = caps.toString();
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            Setup s = setup(bukkit);
            ControlState.View v = s.state().of(admin);
            v.stage("world", "spawn_phantoms", Boolean.TRUE, Boolean.FALSE);
            v.favourites.add("spawn_mobs");
            for (Section section : Section.WORLD) {
                v.page = section.key();
                Panel panel = s.menu().render(ctx(s.player()));
                JsonObject doc = assertDoesNotThrow(() -> PanelTesting.render("vystormcontrol:world", panel, s.player()),
                        "Core's schema must accept page " + section.key() + " (look " + look + ")");
                assertNotNull(PanelTesting.find(doc, "page"), "the page tabs are there");
                assertClosedTabsLazy(PanelTesting.find(doc, "page"), section.key());
                if (section == Section.RULES) {
                    assertNotNull(PanelTesting.find(doc, "apply"), "Apply in the bottom bar");
                    assertNotNull(PanelTesting.find(doc, "v-spawn_phantoms"));
                    JsonObject number = PanelTesting.find(doc, "v-max_command_sequence_length");
                    double min = number.get("min").getAsDouble(), max = number.get("max").getAsDouble(), step = number.get("step").getAsDouble();
                    assertTrue((max - min) / step <= WorldMenu.MAX_STEPS && 2_000_000 <= max, "huge rule values fit the schema range");
                }
                if (section == Section.BORDER) assertEquals("input", PanelTesting.find(doc, "border-size").get("type").getAsString(), "the border size is typed");
            }
        }
    }

    /**
     * Core screens switch a plain tab only locally and never call onTab: every tab but the open one must be lazy, or
     * it shows an empty page (0.1.1 to 0.4.0).
     */
    static void assertClosedTabsLazy(JsonObject tabs, String open) {
        com.google.gson.JsonArray list = tabs.getAsJsonArray("tabs");
        assertNotNull(list, "tabs list in " + tabs);
        for (var e : list) {
            JsonObject t = e.getAsJsonObject();
            boolean lazy = t.has("lazy") && t.get("lazy").getAsBoolean();
            String id = t.get("id").getAsString();
            if (!id.equals(open)) assertTrue(lazy, "closed tab " + id + " must be lazy");
        }
    }

    @Test
    void givenEveryWorldPage_whenRenderedWithEveryCapabilitySet_thenCoreAcceptsIt() { for (var caps : PlayerMenuRenderTest.MODES) everyPage(caps); }

    @Test
    void givenRanges_whenRuleHasNoUpperBound_thenAtMostOneHundredThousandStepsAndTheValueOnTheGrid() {
        assertArrayEquals(new double[]{0, 100_000, 1}, WorldMenu.numberRange(0, Integer.MAX_VALUE, 10));
        assertArrayEquals(new double[]{0, 24, 1}, WorldMenu.numberRange(0, 24, 3));
        double[] big = WorldMenu.numberRange(0, Integer.MAX_VALUE, 2_000_000);
        assertTrue(big[1] >= 2_000_000 && (big[1] - big[0]) / big[2] <= 100_000);
        assertEquals(0, (2_000_000 - big[0]) % big[2], 1e-9, "the value sits on the step grid Core checks against");
        double[] fire = WorldMenu.numberRange(-1, Integer.MAX_VALUE, 128);
        assertEquals(-1, fire[0]);
    }

    @Test
    void givenPendingChanges_whenDiscardedOrApplied_thenTheWorldsListIsEmptyAndRecentKeepsTenNewestFirst() {
        ControlState.View v = new ControlState().of(admin);
        v.stage("world", "spawn_phantoms", true, false);
        v.stage("world", "respawn_radius", 10, 20);
        v.stage("world_nether", "spawn_mobs", true, false);
        assertEquals(2, v.pending("world").size());
        v.pending("world").clear();   // Discard
        assertTrue(v.pending("world").isEmpty());
        assertEquals(1, v.pending("world_nether").size(), "discard only touches the shown world");
        for (int i = 0; i < 12; i++) v.used("rule" + i);
        v.used("rule5");
        assertEquals(ControlState.RECENT, v.recent.size());
        assertEquals("rule5", v.recent.getFirst());
        assertFalse(v.recent.contains("rule0") || v.recent.contains("rule1"));
    }

    @Test
    void givenSavedFavourites_whenAViewStarts_thenItHasThemAndTogglingFlips() {
        ControlState s = new ControlState();
        s.favourites(Map.of(admin, List.of("spawn_mobs", "keep_inventory")));
        ControlState.View v = s.of(admin);
        assertEquals(List.of("spawn_mobs", "keep_inventory"), List.copyOf(v.favourites));
        assertFalse(v.toggleFavourite("spawn_mobs"));
        assertTrue(v.toggleFavourite("pvp"));
        assertTrue(v.favourites.contains("pvp") && !v.favourites.contains("spawn_mobs"));
    }
}
