package at.esoren.vystormcontrol;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.actions.ActionPreview;
import Vystorm.vystorm_core.actions.ActionResult;
import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.PanelTesting;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Tameable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

/**
 * The 0.5.0 entries: every new page and form (player page: to a spot, to world spawn, spread, transfer; World menu:
 * Locate with Place, Entities; Server menu: Functions, Broadcast) rendered in many states with every capability set and
 * checked with Core's panel schema (an empty text, a missing label or a range of more than 100,000 steps makes Core
 * refuse a page, as in 0.1.0). Also the action layer: danger actions need the confirmed call, players and guarded mobs
 * are never removed, inputs are checked, and the catalog, nodes and texts are complete.
 */
class EntriesRenderTest {
    static final UUID ALEX = UUID.fromString("00000000-0000-4000-8000-00000000a1e7");
    /** Entity type ids by mock (EntityType cannot be made in a unit test). */
    static final Map<Entity, String> TYPES = new HashMap<>();

    /** Puts the 0.5.0 parts into a mocked plugin and stand-ins into the seams that would read a server's registries. */
    static void wireEntries(FullMode plugin) {
        when(plugin.transferTargets()).thenReturn(MoveActions.targets(List.of("Lobby = lobby.example.net:25565", "survival.example.net"), null));
        when(plugin.moveActions()).thenReturn(new MoveActions(plugin));
        when(plugin.moveForms()).thenReturn(new MoveForms(plugin));
        when(plugin.worldTools()).thenReturn(new WorldTools(plugin));
        when(plugin.worldToolsPage()).thenReturn(new WorldToolsPage(plugin));
        when(plugin.serverTools()).thenReturn(new ServerTools(plugin));
        when(plugin.serverToolsPage()).thenReturn(new ServerToolsPage(plugin));
        WorldTools.structures = () -> List.of("minecraft:ancient_city", "minecraft:mansion", "minecraft:village_plains", "minecraft:trial_chambers");
        WorldTools.biomes = () -> List.of("minecraft:cherry_grove", "minecraft:plains", "minecraft:mushroom_fields");
        WorldTools.typeOf = e -> TYPES.getOrDefault(e, "minecraft:pig");
        ServerTools.source = () -> List.of("castle:reset", "castle:loot/refill", "minecraft:tick_hook");
        ServerTools.forget();
    }

    @BeforeEach
    void seams() { ItemActions.registry = (id, fields) -> java.util.Arrays.asList(fields).contains("ATTRIBUTE") ? PlayerMenuRenderTest.ATTRIBUTE : null; }

    @AfterEach
    void reset() {
        Look.force((Boolean) null);
        ItemActions.registry = PlayerMenuRenderTest.REGISTRY;
        ItemActions.instances = PlayerMenuRenderTest.INSTANCES;
        WorldTools.locator = WorldTools.BUKKIT;
        TYPES.clear();
    }

    static JsonObject check(String panel, Panel p, Player viewer, String what) {
        return assertDoesNotThrow(() -> PanelTesting.render("vystormcontrol:" + panel, p, viewer), "Core's schema must accept " + what);
    }

    static boolean on(JsonObject doc, String id) {
        JsonObject e = PanelTesting.find(doc, id);
        return e != null && !(e.has("disabled") && e.get("disabled").getAsBoolean());
    }

    // ---- player page

    void playerForms(Set<String> caps) {
        Look.force(caps);
        String look = caps.toString();
        PlayerMenuRenderTest base = new PlayerMenuRenderTest();
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            PlayerMenuRenderTest.Setup s = base.setup(bukkit, true, false);
            World w = s.world();
            when(w.getMinHeight()).thenReturn(-64);
            when(w.getMaxHeight()).thenReturn(320);
            when(w.getSpawnLocation()).thenReturn(new Location(w, 0, 70, 0));
            ControlState.View v = s.state().of(base.admin);
            v.target(base.alex, "Alex");
            JsonObject doc = check("player", s.menu().render(WorldMenuRenderTest.ctx(s.viewer())), s.viewer(), "the player page (" + look + ")");
            for (String id : List.of("tile-spot", "tp-spawn", "tile-spread", "tile-transfer")) assertNotNull(PanelTesting.find(doc, id), id + " is on the page");

            v.form = "spot";
            doc = check("player", s.menu().render(WorldMenuRenderTest.ctx(s.viewer())), s.viewer(), "the spot form, nothing typed");
            for (String id : List.of("form", "spot-world", "spot-xyz", "spot-me", "spot-spawn", "spot-pick")) assertNotNull(PanelTesting.find(doc, id), id);
            assertTrue(on(doc, "run"), "the admin's own position is a spot");
            v.entries.spotText = "100 64 -20";
            assertTrue(on(check("player", s.menu().render(WorldMenuRenderTest.ctx(s.viewer())), s.viewer(), "a typed spot"), "run"));
            v.entries.spotText = "100 sixty -20";
            doc = check("player", s.menu().render(WorldMenuRenderTest.ctx(s.viewer())), s.viewer(), "a broken spot");
            assertNotNull(PanelTesting.find(doc, "spot-xyz"), "the fields stay so the spot can be fixed");
            assertFalse(on(doc, "run"), "no run without a spot");

            v.form = "spread";
            doc = check("player", s.menu().render(WorldMenuRenderTest.ctx(s.viewer())), s.viewer(), "the spread form");
            for (String id : List.of("spread-choose", "spread-me", "spread-pick", "spread-distance", "spread-range")) assertNotNull(PanelTesting.find(doc, id), id);
            JsonObject range = PanelTesting.find(doc, "spread-range");
            assertTrue((range.get("max").getAsDouble() - range.get("min").getAsDouble()) / range.get("step").getAsDouble() <= WorldMenu.MAX_STEPS);
            for (int i = 0; i < 9; i++) v.entries.spread.put(UUID.nameUUIDFromBytes(("p" + i).getBytes()), "Player" + i);
            v.entries.spreadPicked = true;
            v.entries.spreadWorld = "world";
            v.entries.spreadX = -300;
            v.entries.spreadZ = 4000;
            v.entries.spreadRange = 99_999;
            assertTrue(on(check("player", s.menu().render(WorldMenuRenderTest.ctx(s.viewer())), s.viewer(), "a spread of nine around a picked spot"), "run"));
            assertEquals(MoveActions.MAX_RANGE, v.entries.spreadRange, "the range is clamped to what the field allows");

            v.form = "transfer";
            doc = check("player", s.menu().render(WorldMenuRenderTest.ctx(s.viewer())), s.viewer(), "the transfer form");
            assertNotNull(PanelTesting.find(doc, "transfer-to"));
            assertTrue(on(doc, "run"));
            when(s.plugin().transferTargets()).thenReturn(List.of());
            doc = check("player", s.menu().render(WorldMenuRenderTest.ctx(s.viewer())), s.viewer(), "transfer with an empty list");
            assertNull(PanelTesting.find(doc, "tile-transfer"), "no tile without targets");
            assertFalse(s.plugin().home().allowed(s.viewer(), Catalog.byId("player-transfer")), "nor a home entry");
            v.form = null;
            // another player: the forms of the old one are dropped
            v.entries.spotText = "1 2 3";
            v.entries.target(UUID.randomUUID());
            assertEquals("", v.entries.spotText);
            assertTrue(v.entries.spread.isEmpty());
        }
    }

    @Test
    void givenThePlayerPageEntries_whenRenderedWithEveryCapabilitySet_thenCoreAcceptsThem() { for (var caps : PlayerMenuRenderTest.MODES) playerForms(caps); }

    // ---- World menu

    static Entity entity(Class<? extends Entity> kind, String type, World w, double x, double z) {
        Entity e = mock(kind);
        when(e.getUniqueId()).thenReturn(UUID.randomUUID());
        when(e.getLocation()).thenReturn(new Location(w, x, 64, z));
        when(e.getPassengers()).thenReturn(List.of());
        TYPES.put(e, type);
        return e;
    }

    void worldPages(Set<String> caps) {
        Look.force(caps);
        String look = caps.toString();
        WorldMenuRenderTest base = new WorldMenuRenderTest();
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            WorldMenuRenderTest.Setup s = base.setup(bukkit);
            World w = s.world();
            when(s.player().getLocation()).thenReturn(new Location(w, 10, 64, 10));
            when(s.player().getName()).thenReturn("Admin1");
            ControlState.View v = s.state().of(base.admin);
            v.page = "locate";
            JsonObject doc = check("world", s.menu().render(WorldMenuRenderTest.ctx(s.player())), s.player(), "Locate without a choice (" + look + ")");
            for (String id : List.of("loc-kind", "loc-search", "loc-list", "loc-village_plains", "place")) assertNotNull(PanelTesting.find(doc, id), id);
            v.entries.locateChoice = "minecraft:village_plains";
            doc = check("world", s.menu().render(WorldMenuRenderTest.ctx(s.player())), s.player(), "Locate with a choice");
            for (String id : List.of("loc-find", "place-me", "place-pick", "place-run")) assertNotNull(PanelTesting.find(doc, id), id);
            v.entries.locateResult = "Village Plains at 480 -1120, 1234 blocks away (12 ms).";
            v.entries.found = true;
            v.entries.foundWorld = "world";
            assertNotNull(PanelTesting.find(check("world", s.menu().render(WorldMenuRenderTest.ctx(s.player())), s.player(), "Locate with a result"), "loc-tp"));
            v.entries.placePicked = true;
            v.entries.placeWorld = "world";
            check("world", s.menu().render(WorldMenuRenderTest.ctx(s.player())), s.player(), "Place at a picked spot");
            v.entries.locateKind = "biome";
            v.entries.locateChoice = "minecraft:cherry_grove";
            doc = check("world", s.menu().render(WorldMenuRenderTest.ctx(s.player())), s.player(), "Locate a biome");
            assertNull(PanelTesting.find(doc, "place"), "biomes cannot be placed");
            v.entries.locateSearch = "nothing like this";
            check("world", s.menu().render(WorldMenuRenderTest.ctx(s.player())), s.player(), "Locate, search without result");
            when(s.player().getWorld()).thenReturn(mock(World.class));
            check("world", s.menu().render(WorldMenuRenderTest.ctx(s.player())), s.player(), "Locate from another world");
            when(s.player().getWorld()).thenReturn(w);

            v.page = "entities";
            doc = check("world", s.menu().render(WorldMenuRenderTest.ctx(s.player())), s.player(), "Entities, none");
            for (String id : List.of("ent-scope", "ent-guarded", "ent-list", "ent-remove")) assertNotNull(PanelTesting.find(doc, id), id);
            assertFalse(on(doc, "ent-remove"));
            List<Entity> all = new ArrayList<>();
            for (int i = 0; i < 70; i++) all.add(entity(LivingEntity.class, "minecraft:zombie", w, 12 + i % 5, 10));
            all.add(entity(org.bukkit.entity.Item.class, "minecraft:item", w, 11, 11));
            Tameable dog = (Tameable) entity(Tameable.class, "minecraft:wolf", w, 10, 12);
            when(dog.isTamed()).thenReturn(true);
            all.add(dog);
            for (int i = 0; i < 64; i++) all.add(entity(LivingEntity.class, "minecraft:type_" + i, w, 10, 10));
            Player stranger = mock(Player.class);
            all.add(stranger);
            when(w.getNearbyEntities(any(Location.class), anyDouble(), anyDouble(), anyDouble())).thenReturn(all);
            when(w.getEntities()).thenReturn(all);
            doc = check("world", s.menu().render(WorldMenuRenderTest.ctx(s.player())), s.player(), "Entities, 66 types (over the row cap)");
            assertNotNull(PanelTesting.find(doc, "ent-t-zombie"));
            v.entries.entityTypes.addAll(List.of("minecraft:zombie", "minecraft:wolf"));
            doc = check("world", s.menu().render(WorldMenuRenderTest.ctx(s.player())), s.player(), "Entities, two types chosen");
            assertTrue(on(doc, "ent-remove"));
            v.entries.entityProtected = true;
            v.entries.entityRadius = 0;
            check("world", s.menu().render(WorldMenuRenderTest.ctx(s.player())), s.player(), "Entities, whole world, guarded too");
        }
    }

    @Test
    void givenTheWorldPagesLocateAndEntities_whenRenderedWithEveryCapabilitySet_thenCoreAcceptsThem() { for (var caps : PlayerMenuRenderTest.MODES) worldPages(caps); }

    // ---- Server menu

    void serverPages(Set<String> caps) throws Exception {
        Look.force(caps);
        String look = caps.toString();
        ServerMenuRenderTest base = new ServerMenuRenderTest();
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            ServerMenuRenderTest.Setup s = base.setup(bukkit);
            ControlState.View v = s.state().of(base.admin);
            assertTrue(s.menu().visible(s.viewer()).containsAll(List.of(ServerPage.FUNCTIONS, ServerPage.BROADCAST)));
            JsonObject doc = base.render(s, "functions", "Functions, nothing chosen (" + look + ")");
            for (String id : List.of("fn-list", "fn-castle_reset", "server-search", "copy", "cancel", "run")) assertNotNull(PanelTesting.find(doc, id), id);
            assertFalse(on(doc, "run"));
            v.entries.function = "castle:loot/refill";
            doc = base.render(s, "functions", "a function chosen");
            assertNotNull(PanelTesting.find(doc, "fn-mode"));
            assertTrue(on(doc, "run"));
            v.entries.schedule = true;
            v.entries.scheduleSeconds = 1_000_000;
            doc = base.render(s, "functions", "scheduled");
            assertNotNull(PanelTesting.find(doc, "fn-delay"));
            assertEquals(ServerTools.MAX_DELAY, v.entries.scheduleSeconds);
            v.serverSearch = "zzz";
            base.render(s, "functions", "search without result");
            v.serverSearch = "";

            doc = base.render(s, "broadcast", "Broadcast, no text");
            for (String id : List.of("bc-kind", "bc-to", "bc-text")) assertNotNull(PanelTesting.find(doc, id), id);
            assertFalse(on(doc, "run"));
            v.entries.broadcastText = "Server restart in 5 minutes";
            assertTrue(on(base.render(s, "broadcast", "Broadcast with a text"), "run"));
            v.entries.broadcastKind = "actionbar";
            v.entries.broadcastTo = "world";
            base.render(s, "broadcast", "action bar to one world");

            // no datapack functions: the page is not there
            ServerTools.source = List::of;
            ServerTools.forget();
            assertFalse(s.menu().visible(s.viewer()).contains(ServerPage.FUNCTIONS));
            base.render(s, "functions", "a server without functions");
        }
    }

    @Test
    void givenTheServerPagesFunctionsAndBroadcast_whenRenderedWithEveryCapabilitySet_thenCoreAcceptsThem() throws Exception {
        for (var caps : PlayerMenuRenderTest.MODES) serverPages(caps);
    }

    // ---- the action layer

    @Test
    void givenDangerEntries_whenRunWithoutConfirm_thenNothingHappensAndWithConfirmTheyRun() throws Exception {
        PlayerMenuRenderTest base = new PlayerMenuRenderTest();
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            PlayerMenuRenderTest.Setup s = base.setup(bukkit, true, false);
            PlayerMenuRenderTest.runnerLikeCore(s.plugin().core());
            MoveActions move = s.plugin().moveActions();
            move.random = new Random(7);
            World w = s.world();
            when(w.getEnvironment()).thenReturn(World.Environment.NORMAL);
            org.bukkit.WorldBorder border = mock(org.bukkit.WorldBorder.class);
            when(w.getWorldBorder()).thenReturn(border);
            when(border.isInside(any())).thenReturn(true);
            Block grass = mock(Block.class);
            when(grass.getType()).thenReturn(Material.GRASS_BLOCK);
            when(grass.getY()).thenReturn(70);
            when(w.getHighestBlockAt(anyInt(), anyInt())).thenReturn(grass);
            Map<UUID, String> who = new LinkedHashMap<>(Map.of(base.alex, "Alex"));
            Location center = new Location(w, 0, 64, 0);
            assertEquals(ActionResult.NEEDS_CONFIRM, move.spread(s.viewer(), who, center, 5, 50, false).code());
            verify(s.target(), never()).teleport(any(Location.class));
            when(s.target().teleport(any(Location.class))).thenReturn(true);
            assertTrue(move.spread(s.viewer(), who, center, 5, 50, true).isOk());
            verify(s.target()).teleport(argThat((Location l) -> Math.abs(l.getX()) <= 50.5 && Math.abs(l.getZ()) <= 50.5 && l.getY() == 71));
            assertEquals(ActionResult.FAILED, move.spread(s.viewer(), who, center, 60, 50, true).code(), "distance must stay below the range");
            when(s.target().teleport(any(Location.class))).thenReturn(false);
            ActionResult partial = move.spread(s.viewer(), who, center, 5, 50, true);
            assertTrue(partial.message().contains("Alex"));
            var pending = s.state().of(s.viewer().getUniqueId()).entries;
            Location reserved = pending.retrySpots.get(base.alex);
            assertNotNull(reserved);
            when(s.target().teleport(reserved)).thenReturn(true);
            assertTrue(move.retrySpread(s.viewer(), true).isOk());
            verify(s.target(), times(2)).teleport(reserved);
            assertTrue(pending.retrySpots.isEmpty());
            when(border.isInside(any())).thenReturn(false);
            assertEquals(ActionResult.FAILED, move.spread(s.viewer(), who, center, 5, 50, true).code());
            when(w.getEnvironment()).thenReturn(World.Environment.NETHER);
            assertEquals(ActionResult.FAILED, move.spread(s.viewer(), who, center, 5, 50, true).code(), "no spreading onto a nether roof");
            when(w.getEnvironment()).thenReturn(World.Environment.NORMAL);
            ActionPreview sp = move.spreadPreview(s.viewer(), who, center, 5, 50);
            assertEquals("/execute in minecraft:overworld run spreadplayers 0.5 0.5 5 50 false Alex", sp.command());

            String lobby = s.plugin().transferTargets().getFirst().key();
            assertEquals(ActionResult.NEEDS_CONFIRM, move.transfer(s.viewer(), s.target(), lobby, false).code());
            verify(s.target(), never()).transfer(anyString(), anyInt());
            assertTrue(move.transfer(s.viewer(), s.target(), lobby, true).isOk());
            verify(s.target()).transfer("lobby.example.net", 25565);
            assertEquals(ActionResult.FAILED, move.transfer(s.viewer(), s.target(), "evil-host-1", true).code(), "only hosts of the config list");
            assertEquals("/transfer lobby.example.net 25565 Alex", move.transferPreview(s.viewer(), s.target(), s.plugin().transferTargets().getFirst()).command());

            Location spot = new Location(w, 100.5, 64, -19.5);
            when(s.target().teleport(spot)).thenReturn(true);
            ActionPreview tp = move.spotPreview(s.viewer(), s.target(), spot);
            assertFalse(tp.confirm(), "a teleport does not ask");
            assertEquals("/execute in minecraft:overworld run tp Alex 100.5 64 -19.5", tp.command());
            assertTrue(move.spot(s.viewer(), s.target(), spot).isOk());
            assertEquals(ActionResult.FAILED, move.spot(s.viewer(), s.target(), null).code());

            // functions and broadcast
            ServerTools tools = s.plugin().serverTools();
            assertEquals(ActionResult.NEEDS_CONFIRM, tools.function(s.viewer(), "castle:reset", false, 0, false).code());
            verify(s.plugin().core().admin().actions(), never()).dispatchVanilla(any(), any(), anyString(), any());
            assertTrue(tools.function(s.viewer(), "castle:reset", false, 0, true).isOk());
            verify(s.plugin().core().admin().actions()).dispatchVanilla(any(), eq(s.viewer()), eq("/function castle:reset"), any());
            assertEquals("/schedule function castle:reset 90s", tools.functionPreview(s.viewer(), "castle:reset", true, 90).command());
            assertEquals(ActionResult.FAILED, tools.function(s.viewer(), "castle:unknown", false, 0, true).code(), "only listed functions");
            assertEquals(ActionResult.FAILED, tools.function(s.viewer(), "castle:reset", true, 0, true).code(), "a delay of 0 is refused");
            bukkit.when(Bukkit::getOnlinePlayers).thenAnswer(i -> List.of(s.viewer(), s.target()));
            assertTrue(tools.broadcastPreview(s.viewer(), "title", "all", "Hi").confirm(), "to all asks");
            assertFalse(tools.broadcastPreview(s.viewer(), "title", "world", "Hi").confirm(), "to one world does not");
            assertEquals(ActionResult.NEEDS_CONFIRM, tools.broadcast(s.viewer(), "title", "all", "Hi", false).code());
            verify(s.plugin().core().compat().platform(), never()).showTitle(any(), any());
            assertTrue(tools.broadcast(s.viewer(), "actionbar", "world", "Hi", false).isOk());
            verify(s.plugin().core().compat().platform(), times(2)).sendActionBar(any(Player.class), any(net.kyori.adventure.text.Component.class));
            assertTrue(tools.broadcast(s.viewer(), "subtitle", "all", "Hi", true).isOk());
            verify(s.plugin().core().compat().platform(), times(2)).showTitle(any(), any());
            assertEquals(ActionResult.FAILED, tools.broadcast(s.viewer(), "title", "all", "  ", true).code(), "no empty text");
            assertEquals("/title @a title {\"text\":\"say \\\"hi\\\"\"}", tools.broadcastPreview(s.viewer(), "title", "all", "say \"hi\"").command());
        }
    }

    @Test void capturedReplyUsesOnlyTheActivePageOrChat() {
        var plugin = mock(FullMode.class, RETURNS_DEEP_STUBS);
        var player = mock(Player.class);
        when(player.isOnline()).thenReturn(true);
        var state = new ControlState();
        UUID id = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        when(plugin.state()).thenReturn(state);
        var view = state.of(id);
        view.page = "locate";
        var panels = plugin.core().gui().panels().of(plugin.owner());
        var screens = plugin.core().gui().screens().of(plugin.owner());
        var session = mock(Vystorm.vystorm_core.screen.ScreenSession.class, RETURNS_DEEP_STUBS);
        when(screens.session(player)).thenReturn(java.util.Optional.of(session));
        when(session.spec().id()).thenReturn("panel:vystormcontrol:world");
        when(panels.id(WorldMenu.PANEL)).thenReturn("vystormcontrol:world");
        var reply = new Vystorm.vystorm_core.actions.DispatchResult(true, true, List.of("placed"), null);
        ServerTools.report(plugin, player, reply);
        assertEquals("placed", view.notice);
        verify(player, never()).sendMessage("placed");
        when(screens.session(player)).thenReturn(java.util.Optional.empty());
        ServerTools.report(plugin, player, reply);
        verify(player).sendMessage("placed");
    }

    @Test void propertyHoldersAndTradedVillagersAreGuarded() {
        var villager = mock(org.bukkit.entity.Villager.class);
        when(villager.getVillagerExperience()).thenReturn(1);
        assertTrue(WorldTools.guarded(villager, "minecraft:villager"));
        var frame = mock(org.bukkit.entity.ItemFrame.class);
        var item = mock(org.bukkit.inventory.ItemStack.class);
        when(item.getType()).thenReturn(Material.DIAMOND);
        when(frame.getItem()).thenReturn(item);
        assertTrue(WorldTools.guarded(frame, "minecraft:item_frame"));
        var cart = mock(org.bukkit.entity.minecart.StorageMinecart.class);
        var inventory = mock(org.bukkit.inventory.Inventory.class);
        when(cart.getInventory()).thenReturn(inventory);
        when(inventory.isEmpty()).thenReturn(false);
        assertTrue(WorldTools.guarded(cart, "minecraft:chest_minecart"));
    }

    @Test
    void givenEntities_whenRemoved_thenOnlyChosenTypesAndNeverPlayersOrGuardedMobsWithoutAsking() {
        PlayerMenuRenderTest base = new PlayerMenuRenderTest();
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            PlayerMenuRenderTest.Setup s = base.setup(bukkit, true, false);
            PlayerMenuRenderTest.runnerLikeCore(s.plugin().core());
            World w = s.world();
            Entity zombie = entity(LivingEntity.class, "minecraft:zombie", w, 12, 10), far = entity(LivingEntity.class, "minecraft:zombie", w, 500, 10);
            LivingEntity named = (LivingEntity) entity(LivingEntity.class, "minecraft:zombie", w, 11, 10);
            when(named.getCustomName()).thenReturn("Bob");
            LivingEntity leashed = (LivingEntity) entity(LivingEntity.class, "minecraft:zombie", w, 11, 11);
            when(leashed.isLeashed()).thenReturn(true);
            Entity ridden = entity(LivingEntity.class, "minecraft:zombie", w, 9, 9);
            when(ridden.getPassengers()).thenReturn(List.of(mock(Entity.class)));
            Entity dragon = entity(LivingEntity.class, "minecraft:ender_dragon", w, 10, 10);
            Entity cow = entity(LivingEntity.class, "minecraft:cow", w, 10, 9);
            Player player = mock(Player.class);
            when(player.getLocation()).thenReturn(new Location(w, 10, 64, 10));
            List<Entity> all = List.of(zombie, far, named, leashed, ridden, dragon, cow, player);
            when(w.getNearbyEntities(any(Location.class), anyDouble(), anyDouble(), anyDouble())).thenReturn(all);
            when(w.getEntities()).thenReturn(all);
            WorldTools tools = s.plugin().worldTools();
            Set<String> zombies = Set.of("minecraft:zombie", "minecraft:ender_dragon");

            var plan = tools.snapshot(s.viewer(), w, 64, zombies, false);
            assertEquals(ActionResult.NEEDS_CONFIRM, tools.remove(s.viewer(), plan, false).code(), "removing always asks");
            verify(zombie, never()).remove();
            Entity newcomer = entity(LivingEntity.class, "minecraft:zombie", w, 12, 10);
            List<Entity> later = new ArrayList<>(all);
            later.add(newcomer);
            when(w.getNearbyEntities(any(Location.class), anyDouble(), anyDouble(), anyDouble())).thenReturn(later);
            assertTrue(tools.remove(s.viewer(), plan, true).isOk());
            verify(newcomer, never()).remove();
            verify(zombie).remove();
            for (Entity kept : List.of(far, named, leashed, ridden, dragon, cow)) verify(kept, never()).remove();
            verify(player, never()).remove();
            assertTrue(tools.remove(s.viewer(), tools.snapshot(s.viewer(), w, 0, zombies, true), true).isOk(), "whole world, guarded too");
            for (Entity gone : List.of(far, named, leashed, ridden, dragon)) verify(gone).remove();
            verify(cow, never()).remove();
            verify(player, never()).remove();
            assertEquals(ActionResult.FAILED, tools.remove(s.viewer(), tools.snapshot(s.viewer(), w, 64, Set.of(), false), true).code(), "nothing chosen");
            assertEquals(ActionResult.FAILED, tools.remove(s.viewer(), tools.snapshot(s.viewer(), w, 999, zombies, false), true).code(), "radius over the cap");
            Map<String, int[]> counts = WorldTools.counts(WorldTools.inScope(w, null, 0));
            assertEquals("minecraft:zombie", counts.keySet().iterator().next(), "most first");
            assertArrayEquals(new int[]{2, 3}, counts.get("minecraft:zombie"), "two removable, three guarded");
            assertFalse(counts.containsKey("minecraft:player"), "players are not even listed");
            ActionPreview p = tools.removePreview(s.viewer(), w, new Location(w, 10, 64, 10), 64, Set.of("minecraft:zombie"), false, 2);
            assertEquals("/execute in minecraft:overworld run kill @e[type=minecraft:zombie,distance=..64]", p.command());
            assertTrue(p.confirm());
        }
    }

    @Test
    void givenLocateAndPlace_whenRun_thenTheSearchAnswersAndPlaceAsksAndGoesThroughVanilla() {
        PlayerMenuRenderTest base = new PlayerMenuRenderTest();
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            PlayerMenuRenderTest.Setup s = base.setup(bukkit, true, false);
            PlayerMenuRenderTest.runnerLikeCore(s.plugin().core());
            World w = s.world();
            WorldTools tools = s.plugin().worldTools();
            List<String> asked = new ArrayList<>();
            WorldTools.locator = new WorldTools.Locator() {
                @Override public WorldTools.Found structure(World world, Location from, String id, int chunks) { asked.add(id + " " + chunks); return new WorldTools.Found(490, 0, -1130); }
                @Override public WorldTools.Found biome(World world, Location from, String id, int blocks) { asked.add(id + " " + blocks); return null; }
            };
            EntryState e = new EntryState();
            ActionResult r = tools.locate(s.viewer(), w, "structure", "minecraft:village_plains", e);
            assertTrue(r.isOk(), r.toString());
            assertTrue(e.found);
            assertEquals(490.5, e.foundX);
            assertEquals(List.of("minecraft:village_plains 100"), asked, "vanilla's radius");
            assertTrue(e.locateResult.startsWith("entries.locate.found"), e.locateResult);
            assertTrue(tools.locate(s.viewer(), w, "biome", "minecraft:plains", e).isOk());
            assertFalse(e.found, "nothing found is an answer too");
            assertEquals("minecraft:plains 1024", asked.getLast());
            tools.locate(s.viewer(), w, "biome", "minecraft:plains", e);
            assertEquals("minecraft:plains 6400", asked.getLast());
            tools.locate(s.viewer(), w, "biome", "minecraft:plains", e);
            assertEquals(3, asked.size(), "completed search reused");
            WorldTools.locator = new WorldTools.Locator() {
                public WorldTools.Found structure(World world, Location from, String id, int chunks) { throw new IllegalStateException("generation failed"); }
                public WorldTools.Found biome(World world, Location from, String id, int blocks) { return null; }
            };
            when(s.plugin().owner().getLogger()).thenReturn(java.util.logging.Logger.getAnonymousLogger());
            assertEquals(ActionResult.FAILED, tools.locate(s.viewer(), w, "structure", "minecraft:village_plains", e).code());
            assertFalse(e.found);
            assertEquals(ActionResult.FAILED, tools.locate(s.viewer(), w, "structure", "minecraft:not_there", e).code(), "only listed ids");
            assertEquals("/execute in minecraft:overworld run locate structure minecraft:village_plains", tools.locatePreview(s.viewer(), w, "structure", "minecraft:village_plains").command());

            Location at = new Location(w, 100, 70, -20);
            assertEquals(ActionResult.NEEDS_CONFIRM, tools.place(s.viewer(), "minecraft:village_plains", at, false).code());
            verify(s.plugin().core().admin().actions(), never()).dispatchVanilla(any(), any(), anyString(), any());
            assertTrue(tools.place(s.viewer(), "minecraft:village_plains", at, true).isOk());
            verify(s.plugin().core().admin().actions()).dispatchVanilla(any(), eq(s.viewer()), eq("/execute in minecraft:overworld run place structure minecraft:village_plains 100 70 -20"), any());
            assertEquals(ActionResult.FAILED, tools.place(s.viewer(), "minecraft:not_there", at, true).code());
        }
    }

    // ---- pure parts

    @Test
    void givenTypedSpotsAndConfigLines_whenParsed_thenOnlyValidOnesPass() {
        assertArrayEquals(new double[]{100.5, 64, -19.5}, MoveActions.parseSpot("100 64 -20", -64, 320), "whole numbers are centred like /tp");
        assertArrayEquals(new double[]{1.25, 70, 3.5}, MoveActions.parseSpot(" 1.25, 70, 3.5 ", -64, 320));
        assertNull(MoveActions.parseSpot("100 64", -64, 320));
        assertNull(MoveActions.parseSpot("~ ~ ~", -64, 320), "no relative coordinates");
        assertNull(MoveActions.parseSpot("40000000 64 0", -64, 320), "outside the world");
        assertNull(MoveActions.parseSpot("0 -200 0", -64, 320));
        List<String> broken = new ArrayList<>();
        List<MoveActions.Target> t = MoveActions.targets(List.of("Lobby = lobby.example.net:25565", "survival.example.net", "bad host:1", "x:99999", "survival.example.net:25565", " "), broken);
        assertEquals(2, t.size(), "doubles dropped");
        assertEquals("Lobby", t.get(0).label());
        assertEquals("survival.example.net:25565", t.get(1).address());
        assertEquals(List.of("bad host:1", "x:99999"), broken);
        var distinct = MoveActions.targets(List.of("mc.example.net", "mc-example.net", "[::1]:25566"), broken);
        assertEquals(3, distinct.size());
        assertEquals("[::1]:25566", distinct.getLast().address());
        var locatorRole = Set.of("vystormcontrol.world.locate", "minecraft.command.locate");
        assertTrue(locatorRole.containsAll(Section.LOCATE.nodes()));
        assertFalse(locatorRole.containsAll(WorldTools.PLACE_NODES));
        assertFalse(locatorRole.containsAll(PlayerAction.GOTO.nodes));
        assertTrue(MoveActions.safe("GRASS_BLOCK"));
        for (String bad : List.of("LAVA", "WATER", "FIRE", "SOUL_FIRE", "MAGMA_BLOCK", "CACTUS", "AIR", "BEDROCK")) assertFalse(MoveActions.safe(bad), bad);
        List<double[]> spots = MoveActions.spots(new Random(7), 0, 0, 20, 10, 100, (x, z) -> true);
        assertEquals(20, spots.size());
        for (double[] a : spots) {
            assertTrue(Math.abs(a[0]) <= 100.5 && Math.abs(a[1]) <= 100.5, "inside the range");
            for (double[] b : spots) if (a != b) assertTrue(Math.hypot(a[0] - b[0], a[1] - b[1]) >= 10, "apart");
        }
        assertTrue(MoveActions.spots(new Random(7), 0, 0, 50, 40, 41, (x, z) -> true).size() < 50, "too many for the room: fewer spots, the action refuses");
    }

    @Test
    void givenDatapackFolders_whenScanned_thenFunctionIdsOfBothLayouts() throws Exception {
        java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("vcfn");
        java.nio.file.Path f1 = dir.resolve("castle/data/castle/function/loot/refill.mcfunction"), f2 = dir.resolve("old/data/old/functions/tick.mcfunction");
        java.nio.file.Files.createDirectories(f1.getParent());
        java.nio.file.Files.createDirectories(f2.getParent());
        java.nio.file.Files.writeString(f1, "say hi");
        java.nio.file.Files.writeString(f2, "say hi");
        try (var zip = new java.util.zip.ZipOutputStream(java.nio.file.Files.newOutputStream(dir.resolve("zipped.zip")))) {
            zip.putNextEntry(new java.util.zip.ZipEntry("data/zz/function/start.mcfunction"));
            zip.write("say hi".getBytes());
            zip.closeEntry();
            zip.putNextEntry(new java.util.zip.ZipEntry("data/zz/advancement/x.json"));
            zip.closeEntry();
        }
        TreeSet<String> out = new TreeSet<>();
        java.nio.file.Files.writeString(dir.resolve("broken.zip"), "broken");
        ServerTools.scan(dir, out, Set.of("file/castle", "file/zipped.zip", "file/broken.zip"));
        assertFalse(out.contains("old:tick"), "disabled folder skipped");
        ServerTools.scan(dir, out, Set.of("file/old"));
        assertEquals(new TreeSet<>(List.of("castle:loot/refill", "old:tick", "zz:start")), out);
        assertTrue(ServerTools.valid("castle:loot/refill"));
        assertFalse(ServerTools.valid("castle:loot refill"));
        assertFalse(ServerTools.valid("say hi"));
    }

    @Test
    void givenTheNewEntries_whenListed_thenCatalogWordsNodesAndTextsAreComplete() throws Exception {
        for (String[] w : new String[][]{{"locate", "world-locate"}, {"place", "world-place"}, {"clearlag", "world-entities"}, {"spreadplayers", "player-spread"},
                {"transfer", "player-transfer"}, {"function", "server-functions"}, {"actionbar", "server-broadcast"}, {"tppos", "player-tp-spot"}})
            assertEquals(w[1], Catalog.search(w[0], Catalog.ALL, e -> "", e -> "").getFirst().id(), w[0]);
        for (String id : List.of(WorldTools.LOCATE, WorldTools.LOCATE_TP, WorldTools.PLACE, WorldTools.ENTITIES)) assertNotNull(Catalog.ofAction(id), id);
        for (PlayerAction a : List.of(PlayerAction.TP_SPOT, PlayerAction.TP_SPAWN, PlayerAction.SPREAD, PlayerAction.TRANSFER)) {
            assertTrue(a.nodes.getFirst().startsWith("vystormcontrol.") && a.nodes.get(1).startsWith("minecraft.command."), a.toString());
            assertEquals("player-" + a.id.substring("player.".length()), Catalog.ofAction(a.id).id());
        }
        assertTrue(PlayerAction.SPREAD.danger && PlayerAction.TRANSFER.danger && ServerAction.FUNCTION_RUN.danger && ServerAction.FUNCTION_SCHEDULE.danger);
        assertEquals(List.of("vystormcontrol.world.place", "minecraft.command.place"), WorldTools.PLACE_NODES);

        // plugin.yml: keys with dots cannot be read as YAML paths, so the text is checked line by line
        List<String> yml = java.nio.file.Files.readAllLines(java.nio.file.Path.of("src/main/resources/plugin.yml"), java.nio.charset.StandardCharsets.UTF_8);
        List<String> nodes = new ArrayList<>(List.of(Section.LOCATE.node, Section.ENTITIES.node, WorldTools.PLACE_NODES.getFirst(), ServerAction.FUNCTION, ServerAction.BROADCAST.nodes.getFirst()));
        for (PlayerAction a : List.of(PlayerAction.TP_SPOT, PlayerAction.SPREAD, PlayerAction.TRANSFER)) nodes.add(a.nodes.getFirst());
        for (String n : nodes) {
            int at = yml.indexOf("  " + n + ":");
            assertTrue(at >= 0, n + " declared");
            assertTrue(yml.get(at + 1).startsWith("    description: ") && yml.get(at + 2).equals("    default: op"), n + " has a description and is op only");
            String group = n.substring(0, n.lastIndexOf('.')) + ".*";
            int g = yml.indexOf("  " + group + ":");
            assertTrue(g >= 0 && yml.subList(g, Math.min(yml.size(), g + 30)).contains("      " + n + ": true"), n + " is a child of " + group);
        }
        // seven languages: every new text, zh_cn with Chinese characters
        for (String code : LangTest.LANGUAGES) {
            YamlConfiguration y = LangTest.load(code);
            for (String k : List.of("tab.locate", "tab.entities", "stab.functions", "stab.broadcast", "server.chest.desc.functions", "act.world-entities", "entries.run.broadcast"))
                assertTrue(y.isString(k), code + " " + k);
            if (!code.equals("zh_cn")) continue;
            for (String k : y.getConfigurationSection("entries").getKeys(true)) {
                if (!y.isString("entries." + k)) continue;
                String v = y.getString("entries." + k);
                assertTrue(v.codePoints().anyMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN), "zh_cn entries." + k + " = " + v);
            }
        }
    }

}
