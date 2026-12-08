package at.esoren.vystormcontrol;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.actions.ActionPreview;
import Vystorm.vystorm_core.actions.ActionResult;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.PanelTesting;
import com.google.gson.JsonObject;
import java.time.Duration;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

/**
 * The home page and the player page in every form state (online and offline target, banned, no target), rendered and
 * checked with Core's panel schema (the check the screen route runs before it shows a page; Control 0.1.0's World pages
 * failed it and always opened as a chest). Rendered with and without the screen layout blocks. Also: danger actions
 * need a confirmed call on the server, the ban lands with the chosen expiry, and the action catalog and its Recent and
 * Favourites lists.
 */
class PlayerMenuRenderTest {
    final UUID admin = UUID.fromString("00000000-0000-4000-8000-00000000a001");
    final UUID alex = UUID.fromString("00000000-0000-4000-8000-00000000b002");

    /** The capability sets every page is checked with: all 0.74.0 blocks and pickers, the plain screen layout only, nothing. */
    static final List<java.util.Set<String>> MODES = List.of(allCaps(), java.util.Set.of(Look.LAYOUT), java.util.Set.of());

    static java.util.Set<String> allCaps() {
        java.util.Set<String> all = new java.util.HashSet<>(Look.ALL);
        all.add(Look.ITEM_PICKER);
        all.add(Look.REGISTRY_PICKER);
        return java.util.Set.copyOf(all);
    }

    /** Stands for an attribute: Bukkit's Attribute type cannot be created in a unit test (its registry needs a server). */
    static final Object ATTRIBUTE = "attribute";
    static final java.util.function.BiFunction<String, String[], Object> REGISTRY = ItemActions.registry;
    static final java.util.function.BiFunction<Player, Object, org.bukkit.attribute.AttributeInstance> INSTANCES = ItemActions.instances;

    @org.junit.jupiter.api.BeforeEach
    void registries() { ItemActions.registry = (id, fields) -> java.util.Arrays.asList(fields).contains("ATTRIBUTE") ? ATTRIBUTE : null; }

    @AfterEach
    void reset() { Look.force((Boolean) null); ItemActions.registry = REGISTRY; ItemActions.instances = INSTANCES; }

    record Setup(FullMode plugin, Player viewer, Player target, OfflinePlayer offline, ControlState state, World world,
                 PlayerMenu menu, HomeMenu home, PlayerActions actions) {}

    Setup setup(MockedStatic<Bukkit> bukkit, boolean targetOnline, boolean banned) {
        FullMode plugin = mock(FullMode.class);
        when(plugin.owner()).thenReturn(mock(org.bukkit.plugin.java.JavaPlugin.class));
        API core = mock(API.class, RETURNS_DEEP_STUBS);
        Lang lang = mock(Lang.class);
        when(lang.ref(anyString())).thenAnswer(i -> i.getArgument(0));
        when(lang.plain(any(org.bukkit.command.CommandSender.class), anyString(), any(Object[].class))).thenAnswer(i -> i.getArgument(1));
        ControlState state = new ControlState();
        WorldActions worldActions = mock(WorldActions.class);
        when(worldActions.in(any(), anyString())).thenAnswer(i -> "/execute in minecraft:overworld run " + i.getArgument(1));
        when(plugin.core()).thenReturn(core);
        when(plugin.lang()).thenReturn(lang);
        when(plugin.state()).thenReturn(state);
        when(plugin.actions()).thenReturn(worldActions);
        when(plugin.hideDenied()).thenReturn(true);
        when(plugin.staffNote()).thenReturn(true);
        when(plugin.mayOpen(any())).thenReturn(true);
        when(plugin.mayWorld(any())).thenReturn(true);
        when(plugin.mayPlayers(any())).thenReturn(true);
        when(plugin.chatMute(any())).thenReturn(true);
        when(plugin.recent(any())).thenReturn(List.of(new Catalog.Used("player-gamemode", alex.toString(), "Alex"), new Catalog.Used("world-time", "world", "world")));
        when(plugin.favouriteActions(any())).thenReturn(List.of(new Catalog.Used("moderation-ban", "", "")));
        when(core.admin().actions().missing(any(), any())).thenReturn(null);
        when(core.admin().actions().log(any()).recent(anyInt())).thenReturn(List.of());

        World w = mock(World.class);
        when(w.getName()).thenReturn("world");
        bukkit.when(Bukkit::getWorlds).thenReturn(List.of(w));
        bukkit.when(() -> Bukkit.getWorld("world")).thenReturn(w);
        bukkit.when(Bukkit::getName).thenReturn("Purpur");
        bukkit.when(Bukkit::getBukkitVersion).thenReturn("26.3-R0.1-SNAPSHOT");
        bukkit.when(Bukkit::hasWhitelist).thenReturn(true);

        Player viewer = mock(Player.class);
        when(viewer.getUniqueId()).thenReturn(admin);
        when(viewer.getName()).thenReturn("Admin1");
        when(viewer.getWorld()).thenReturn(w);
        when(viewer.getLocation()).thenReturn(new Location(w, 10, 64, 10));
        when(viewer.getGameMode()).thenReturn(GameMode.CREATIVE);

        Player target = mock(Player.class);
        when(target.getUniqueId()).thenReturn(alex);
        when(target.getName()).thenReturn("Alex");
        when(target.isOnline()).thenReturn(targetOnline);
        when(target.getGameMode()).thenReturn(GameMode.SURVIVAL);
        when(target.getHealth()).thenReturn(14d);
        when(target.getFoodLevel()).thenReturn(17);
        when(target.getLevel()).thenReturn(23);
        when(target.getExp()).thenReturn(0.41f);
        when(target.getWorld()).thenReturn(w);
        when(target.getLocation()).thenReturn(new Location(w, 120, 64, -30));
        when(target.getRespawnLocation()).thenReturn(new Location(w, 98, 70, -12));
        when(target.getPing()).thenReturn(38);
        when(target.getFirstPlayed()).thenReturn(1_790_000_000_000L);
        when(target.isWhitelisted()).thenReturn(true);
        when(target.isBanned()).thenReturn(banned);
        when(target.getPlayer()).thenReturn(target);
        PlayerInventory inv = mock(PlayerInventory.class);
        ItemStack dirt = mock(ItemStack.class);
        when(dirt.getAmount()).thenReturn(32);
        when(dirt.getType()).thenReturn(Material.DIRT);
        when(inv.getContents()).thenReturn(new ItemStack[]{dirt, null, dirt});
        when(target.getInventory()).thenReturn(inv);

        OfflinePlayer offline = mock(OfflinePlayer.class);
        when(offline.getUniqueId()).thenReturn(alex);
        when(offline.getName()).thenReturn("Alex");
        when(offline.isBanned()).thenReturn(banned);
        when(offline.isWhitelisted()).thenReturn(false);
        when(offline.getLastPlayed()).thenReturn(1_790_000_000_000L);
        bukkit.when(() -> Bukkit.getPlayer(alex)).thenReturn(targetOnline ? target : null);
        bukkit.when(() -> Bukkit.getOfflinePlayer(alex)).thenReturn(targetOnline ? target : offline);

        PlayerActions actions = new PlayerActions(plugin);
        when(plugin.playerActions()).thenReturn(actions);
        when(plugin.itemActions()).thenReturn(new ItemActions(plugin));
        org.bukkit.attribute.AttributeInstance attr = mock(org.bukkit.attribute.AttributeInstance.class);
        double[] base = {20};
        when(attr.getBaseValue()).thenAnswer(i -> base[0]);
        doAnswer(i -> { base[0] = i.getArgument(0); return null; }).when(attr).setBaseValue(anyDouble());
        when(attr.getDefaultValue()).thenReturn(20d);
        when(attr.getValue()).thenReturn(20d);
        ItemActions.instances = (t, a) -> attr;
        ItemStack sword = mock(ItemStack.class);
        when(sword.getAmount()).thenReturn(1);
        when(sword.getType()).thenReturn(Material.DIAMOND_SWORD);
        when(sword.getMaxStackSize()).thenReturn(1);
        when(inv.getItemInMainHand()).thenReturn(sword);
        PlayerMenu menu = new PlayerMenu(plugin);
        HomeMenu home = new HomeMenu(plugin);
        when(plugin.playerMenu()).thenReturn(menu);
        when(plugin.home()).thenReturn(home);
        ServerActions serverActions = new ServerActions(plugin);
        serverActions.packs(Datapacks.NONE);
        when(plugin.serverActions()).thenReturn(serverActions);
        ServerMenu serverMenu = new ServerMenu(plugin);
        when(plugin.serverMenu()).thenReturn(serverMenu);
        when(plugin.mayServer(any())).thenReturn(true);
        EntriesRenderTest.wireEntries(plugin);
        return new Setup(plugin, viewer, target, offline, state, w, menu, home, actions);
    }

    static JsonObject check(String id, Panel panel, Player viewer, String what) {
        return assertDoesNotThrow(() -> PanelTesting.render("vystormcontrol:" + id, panel, viewer), "Core's schema must accept " + what);
    }

    void everyState(java.util.Set<String> caps) {
        Look.force(caps);
        String look = caps.toString();
        boolean pickers = caps.contains(Look.ITEM_PICKER);
        List<String> forms = java.util.Arrays.stream(PlayerAction.values()).map(a -> a.form).filter(java.util.Objects::nonNull).toList();
        assertEquals(16, forms.size());
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            Setup s = setup(bukkit, true, false);
            ControlState.View v = s.state().of(admin);
            // no target yet
            check("player", s.menu().render(WorldMenuRenderTest.ctx(s.viewer())), s.viewer(), "the player page without a target");
            v.target(alex, "Alex");
            JsonObject doc = check("player", s.menu().render(WorldMenuRenderTest.ctx(s.viewer())), s.viewer(), "the player page without a form");
            for (String id : List.of("gm-survival", "gm-spectator", "goto", "bring", "spectate", "tile-spawn", "tile-xp", "tile-recipes", "tile-advancements",
                    "tile-clear", "tile-kill", "tile-kick", "tile-ban", "whitelist", "mute", "other", "copy", "cancel", "run"))
                assertNotNull(PanelTesting.find(doc, id), id + " is on the page");
            assertNull(PanelTesting.find(doc, "unban"), "Unban only for a banned player");
            for (String id : List.of("tile-effects", "tile-enchant", "tile-attributes")) assertNotNull(PanelTesting.find(doc, id), id + " is on the page");
            for (String id : List.of("tile-give", "tile-summon"))
                assertEquals(pickers, PanelTesting.find(doc, id) != null, id + " only with Core's pickers (" + look + ")");
            // every 0.4.0 form without a choice first (Run off), then with one
            for (PlayerAction a : PlayerAction.values()) {
                if (!a.items()) continue;
                v.form = a.form;
                JsonObject f = check("player", s.menu().render(WorldMenuRenderTest.ctx(s.viewer())), s.viewer(), "the empty " + a.form + " form (" + look + ")");
                assertNotNull(PanelTesting.find(f, "form"), a.form + " form card");
            }
            v.give = new ControlState.View.Pick("minecraft:diamond", "Diamond", "item.minecraft.diamond");
            ItemStack diamond = mock(ItemStack.class);
            when(diamond.getType()).thenReturn(Material.DIAMOND);
            when(diamond.getMaxStackSize()).thenReturn(64);
            when(diamond.getAmount()).thenReturn(1);
            when(diamond.clone()).thenReturn(diamond);
            v.giveItem = diamond;
            v.giveAmount = 700;
            v.effect = new ControlState.View.Pick("minecraft:speed", "Speed", "effect.minecraft.speed");
            v.effectLevel = 2;
            v.effectSeconds = 180;
            v.enchant = new ControlState.View.Pick("minecraft:sharpness", "Sharpness", "enchantment.minecraft.sharpness");
            v.enchantLevel = 3;
            v.summon = new ControlState.View.Pick("minecraft:pig", "Pig", "entity.minecraft.pig");
            for (String form : forms) {
                v.form = form;
                JsonObject f = check("player", s.menu().render(WorldMenuRenderTest.ctx(s.viewer())), s.viewer(), "the " + form + " form (look " + look + ")");
                assertNotNull(PanelTesting.find(f, "form"), form + " form card");
                assertFalse(PanelTesting.find(f, "run").has("disabled") && PanelTesting.find(f, "run").get("disabled").getAsBoolean(), "Run is on with a form");
            }
            v.form = "ban";
            v.banReason = "Griefing at spawn";
            v.banDuration = "7d";
            assertNotNull(PanelTesting.find(check("player", s.menu().render(WorldMenuRenderTest.ctx(s.viewer())), s.viewer(), "the filled ban form"), "ban-duration"));
            v.notice = "The server did not accept that.";
            check("player", s.menu().render(WorldMenuRenderTest.ctx(s.viewer())), s.viewer(), "the page with a notice");
        }
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            Setup s = setup(bukkit, false, false);
            ControlState.View v = s.state().of(admin);
            v.target(alex, "Alex");
            JsonObject doc = check("player", s.menu().render(WorldMenuRenderTest.ctx(s.viewer())), s.viewer(), "the page of an offline player");
            assertNull(PanelTesting.find(doc, "gm-survival"), "game mode needs the player online");
            assertNull(PanelTesting.find(doc, "tile-kick"), "kick needs the player online");
            assertNotNull(PanelTesting.find(doc, "tile-ban"), "ban works offline");
            v.form = "ban";
            assertNotNull(PanelTesting.find(check("player", s.menu().render(WorldMenuRenderTest.ctx(s.viewer())), s.viewer(), "the offline ban form"), "form"));
            v.form = "kick";
            assertNull(PanelTesting.find(check("player", s.menu().render(WorldMenuRenderTest.ctx(s.viewer())), s.viewer(), "a stale kick form"), "form"),
                    "an online-only form closes when the player is offline");
        }
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            Setup s = setup(bukkit, false, true);
            s.state().of(admin).target(alex, "Alex");
            JsonObject doc = check("player", s.menu().render(WorldMenuRenderTest.ctx(s.viewer())), s.viewer(), "the page of a banned player");
            assertNotNull(PanelTesting.find(doc, "unban"));
            assertNull(PanelTesting.find(doc, "tile-ban"));
        }
    }

    @Test
    void givenEveryPlayerPageState_whenRenderedWithEveryCapabilitySet_thenCoreAcceptsIt() { for (var caps : MODES) everyState(caps); }

    void home(java.util.Set<String> caps) {
        Look.force(caps);
        String look = caps.toString();
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            Setup s = setup(bukkit, true, false);
            ControlState.View v = s.state().of(admin);
            JsonObject doc = check("home", s.home().render(WorldMenuRenderTest.ctx(s.viewer())), s.viewer(), "the home page (look " + look + ")");
            for (String id : List.of("home-search", "open-world", "open-players", "open-server", "favourites", "recent")) assertNotNull(PanelTesting.find(doc, id), id);
            assertNotNull(PanelTesting.find(doc, "go-u0-player-gamemode"), "a recent action with its player");
            assertNotNull(PanelTesting.find(doc, "go-f-moderation-ban"), "a favourite");
            v.homeSearch = "tp";
            doc = check("home", s.home().render(WorldMenuRenderTest.ctx(s.viewer())), s.viewer(), "the home search");
            assertNotNull(PanelTesting.find(doc, "go-r-player-goto"), "tp finds Go to");
            assertNotNull(PanelTesting.find(doc, "go-r-player-bring"));
            JsonObject server = PanelTesting.find(check("home", s.home().render(WorldMenuRenderTest.ctx(s.viewer())), s.viewer(), "the home search"), "open-server");
            assertFalse(server.has("disabled") && server.get("disabled").getAsBoolean(), "the Server tile is live");
            v.homeSearch = "forceload";
            assertNotNull(PanelTesting.find(check("home", s.home().render(WorldMenuRenderTest.ctx(s.viewer())), s.viewer(), "a server search"), "go-r-server-forceload"));
            v.homeSearch = "zzz";
            check("home", s.home().render(WorldMenuRenderTest.ctx(s.viewer())), s.viewer(), "a search without results");
            when(s.plugin().recent(any())).thenReturn(List.of());
            when(s.plugin().favouriteActions(any())).thenReturn(List.of());
            v.homeSearch = "";
            check("home", s.home().render(WorldMenuRenderTest.ctx(s.viewer())), s.viewer(), "the home page with empty lists");
        }
    }

    @Test
    void givenTheHomePage_whenRenderedWithEveryCapabilitySet_thenCoreAcceptsIt() { for (var caps : MODES) home(caps); }

    /** Core's runner as the server has it: a preview that needs a confirm is refused without {@code confirmed}. */
    static void runnerLikeCore(API core) {
        when(core.admin().actions().run(any(), any(), any(ActionPreview.class), anyBoolean(), any())).thenAnswer(i -> {
            ActionPreview p = i.getArgument(2);
            boolean confirmed = i.getArgument(3);
            if (p.confirm() && !confirmed) return new ActionResult(ActionResult.NEEDS_CONFIRM, "", "", "");
            Supplier<ActionResult> action = i.getArgument(4);
            return action.get();
        });
    }

    @Test
    void givenDangerActions_whenRunWithoutConfirm_thenNothingHappensAndWithConfirmTheyRun() {
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            Setup s = setup(bukkit, true, false);
            runnerLikeCore(s.plugin().core());
            var learned = java.util.Set.of(org.bukkit.NamespacedKey.minecraft("bread"));
            when(s.target().getDiscoveredRecipes()).thenReturn(learned);
            assertEquals(ActionResult.NEEDS_CONFIRM, s.actions().recipes(s.viewer(), s.target(), false, false).code());
            verify(s.target(), never()).undiscoverRecipes(anyCollection());
            assertTrue(s.actions().recipes(s.viewer(), s.target(), false, true).isOk());
            verify(s.target()).undiscoverRecipes(java.util.List.copyOf(learned));
            assertTrue(s.actions().restoreRecipes(s.viewer(), s.target()).isOk());
            verify(s.target()).discoverRecipes(learned);

            when(s.viewer().teleport(any(Location.class))).thenReturn(true);
            assertTrue(s.actions().spectate(s.viewer(), s.target()).isOk());
            assertTrue(s.actions().finishSpectating(s.viewer()).isOk());
            verify(s.viewer()).teleport(new Location(s.world(), 10, 64, 10));
            verify(s.viewer()).setGameMode(GameMode.CREATIVE);

            var advancement = mock(org.bukkit.advancement.Advancement.class);
            var progress = mock(org.bukkit.advancement.AdvancementProgress.class);
            bukkit.when(Bukkit::advancementIterator).thenAnswer(i -> List.of(advancement).iterator());
            when(s.target().getAdvancementProgress(advancement)).thenReturn(progress);
            when(progress.getAwardedCriteria()).thenReturn(List.of("partial"));
            assertEquals(ActionResult.NEEDS_CONFIRM, s.actions().advancements(s.viewer(), s.target(), false, false).code());
            verify(progress, never()).revokeCriteria(anyString());
            s.actions().advancements(s.viewer(), s.target(), false, true);
            verify(progress).revokeCriteria("partial");
            assertEquals(ActionResult.NEEDS_CONFIRM, s.actions().kill(s.viewer(), s.target(), false).code());
            verify(s.target(), never()).setHealth(anyDouble());
            assertEquals(ActionResult.NEEDS_CONFIRM, s.actions().clear(s.viewer(), s.target(), false).code());
            verify(s.target().getInventory(), never()).clear();
            assertEquals(ActionResult.NEEDS_CONFIRM, s.actions().kick(s.viewer(), s.target(), "x", false).code());
            verify(s.target(), never()).kickPlayer(anyString());
            assertEquals(ActionResult.NEEDS_CONFIRM, s.actions().ban(s.viewer(), s.target(), "Alex", "x", "1d", false).code());
            verify(s.target(), never()).ban(any(), any(Date.class), any(), anyBoolean());
            s.actions().clear(s.viewer(), s.target(), true);
            verify(s.target().getInventory()).clear();
            s.actions().kick(s.viewer(), s.target(), "Spam", true);
            verify(s.target()).kickPlayer("Spam");
            for (PlayerAction a : PlayerAction.values()) {
                assertTrue(a.nodes.getFirst().startsWith("vystormcontrol."), a + " own node first");
                assertTrue(a.nodes.stream().anyMatch(n -> n.startsWith("minecraft.command.")), a + " needs the vanilla node too");
                assertFalse(a.nodes.stream().anyMatch(n -> n.endsWith(".op") || n.endsWith(".deop")), "never op/deop");
            }
        }
    }

    @Test
    void givenABanForSevenDays_whenConfirmed_thenTheServerBanListGetsThatExpiryAndTheLogLineSaysSo() {
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            Setup s = setup(bukkit, true, false);
            runnerLikeCore(s.plugin().core());
            when(s.target().isBanned()).thenReturn(false, false, true);
            long now = System.currentTimeMillis();
            ActionResult r = s.actions().ban(s.viewer(), s.target(), "Alex", "Griefing at spawn", "7d", true);
            ArgumentCaptor<Date> until = ArgumentCaptor.forClass(Date.class);
            verify(s.target()).ban(eq("Griefing at spawn"), until.capture(), eq("Admin1"), eq(true));
            long ms = until.getValue().getTime() - now;
            assertTrue(Math.abs(ms - Duration.ofDays(7).toMillis()) < 60_000, "expiry about 7 days ahead: " + ms);
            assertTrue(r.isOk(), r.toString());
            ActionPreview p = s.actions().banPreview(s.viewer(), s.target(), "Alex", "Griefing at spawn", "7d");
            assertEquals("/ban Alex Griefing at spawn", p.command());
            assertTrue(p.confirm());
            assertFalse(p.commandNote().isEmpty(), "says that vanilla /ban has no duration");
            assertTrue(s.actions().banPreview(s.viewer(), s.target(), "Alex", "", "forever").commandNote().isEmpty());
            assertEquals(ActionResult.FAILED, s.actions().ban(s.viewer(), s.target(), "Alex", "", "3y", true).code(), "only the offered durations");
        }
    }

    @Test
    void givenTheCatalog_whenSearched_thenCommandWordsAndNamesFindActions() {
        List<Catalog.Entry> found = Catalog.search("tp", Catalog.ALL, e -> e.id(), e -> e.id());
        assertEquals(List.of("player-goto", "player-bring", "player-tp-spot", "player-tp-spawn"), found.stream().map(Catalog.Entry::id).toList());
        assertEquals("world-rules", Catalog.search("/gamerule", Catalog.ALL, e -> "", e -> "").getFirst().id());
        assertEquals("moderation-unban", Catalog.search("pardon", Catalog.ALL, e -> "", e -> "").getFirst().id());
        assertEquals("player-kill", Catalog.search("töt", Catalog.ALL, e -> e.id().equals("player-kill") ? "Töten" : "", e -> "").getFirst().id(), "viewer's language");
        assertTrue(Catalog.search("", Catalog.ALL, e -> "x", e -> "x").isEmpty());
        assertEquals("world-rules", Catalog.ofAction(WorldActions.RULE).id());
        assertEquals("world-border", Catalog.ofAction(WorldActions.BORDER_CENTER).id());
        for (PlayerAction a : PlayerAction.values()) assertNotNull(Catalog.ofAction(a.id), a + " has a catalog entry");
        for (Catalog.Entry e : Catalog.ALL) if (e.area() == Catalog.Area.WORLD) Section.valueOf(e.page().toUpperCase(java.util.Locale.ROOT));
    }

    @Test
    void givenRecentUses_whenPushedAndSaved_thenTenNewestFirstWithoutDoublesAndTheTextRoundTrips() {
        List<Catalog.Used> list = List.of();
        for (int i = 0; i < 12; i++) list = Catalog.push(list, new Catalog.Used("player-gamemode", "id" + i, "P" + i), Catalog.RECENT);
        list = Catalog.push(list, new Catalog.Used("player-gamemode", "id5", "P5"), Catalog.RECENT);
        assertEquals(Catalog.RECENT, list.size());
        assertEquals("id5", list.getFirst().target());
        assertEquals(1, list.stream().filter(u -> u.target().equals("id5")).count());
        List<Catalog.Used> back = Catalog.decode(Catalog.encode(list), Catalog.RECENT);
        assertEquals(list, back);
        assertEquals(List.of(new Catalog.Used("world-time", "world", "ab")),
                Catalog.decode(Catalog.encode(List.of(new Catalog.Used("world-time", "world", "a\tb"))), 10), "tabs in names are dropped");
        assertTrue(Catalog.decode("unknown\tx\ty\nbroken", 10).isEmpty(), "unknown ids and broken lines are skipped");
        List<Catalog.Used> favs = Catalog.toggle(List.of(), "moderation-ban");
        assertTrue(Catalog.has(favs, "moderation-ban"));
        assertFalse(Catalog.has(Catalog.toggle(favs, "moderation-ban"), "moderation-ban"));
    }

    @Test
    void givenGiveOverTenStacks_whenRunWithoutConfirm_thenNothingIsGivenAndTheCommandIsVanillas() {
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            Setup s = setup(bukkit, true, false);
            runnerLikeCore(s.plugin().core());
            ItemActions ia = s.plugin().itemActions();
            ItemStack diamond = mock(ItemStack.class);
            when(diamond.getType()).thenReturn(Material.DIAMOND);
            when(diamond.getMaxStackSize()).thenReturn(64);
            when(diamond.getAmount()).thenReturn(1);
            when(diamond.clone()).thenReturn(diamond);
            when(s.target().getInventory().addItem(any(ItemStack[].class))).thenReturn(new java.util.HashMap<>());
            assertEquals(ActionResult.NEEDS_CONFIRM, ia.give(s.viewer(), s.target(), "minecraft:diamond", "Diamond", diamond, 11 * 64, false).code());
            verify(s.target().getInventory(), never()).addItem(any(ItemStack[].class));
            assertTrue(ia.give(s.viewer(), s.target(), "minecraft:diamond", "Diamond", diamond, 10 * 64, false).isOk(), "ten stacks need no confirm");
            assertTrue(ia.give(s.viewer(), s.target(), "minecraft:diamond", "Diamond", diamond, 11 * 64, true).isOk());
            assertEquals("/give Alex minecraft:diamond 16", ia.givePreview(s.viewer(), s.target(), "minecraft:diamond", "Diamond", diamond, 16).command());
            assertEquals(ActionResult.FAILED, ia.give(s.viewer(), s.target(), "minecraft:diamond", "Diamond", diamond, ItemActions.MAX_GIVE + 1, true).code());
            assertEquals(12, ItemActions.stacks(diamond, 11 * 64 + 1).size());
        }
    }

    @Test
    void givenAttributesAndEffects_whenOutOfRange_thenRefusedAndTheCommandsFitTheVersion() {
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            Setup s = setup(bukkit, true, false);
            runnerLikeCore(s.plugin().core());
            ItemActions ia = s.plugin().itemActions();
            assertEquals(ActionResult.FAILED, ia.attribute(s.viewer(), s.target(), "max_health", "Max Health", 5000).code(), "max_health stops at 1024");
            assertEquals(ActionResult.FAILED, ia.attribute(s.viewer(), s.target(), "flying_speed", "x", 1).code(), "only the listed attributes");
            assertTrue(ia.attribute(s.viewer(), s.target(), "max_health", "Max Health", 40).isOk());
            verify(ItemActions.instance(s.target(), ATTRIBUTE)).setBaseValue(40);
            assertEquals("/attribute Alex minecraft:max_health base set 40", ia.attributePreview(s.viewer(), s.target(), "max_health", "Max Health", 40).command());
            ItemActions.registry = (id, fields) -> id.equals("minecraft:generic.max_health") ? ATTRIBUTE : null;
            assertEquals("/attribute Alex minecraft:generic.max_health base set 40", ia.attributePreview(s.viewer(), s.target(), "max_health", "Max Health", 40).command(),
                    "1.20.6 ids carry generic.");
            assertEquals("/effect give Alex minecraft:speed 180 1", ia.effectPreview(s.viewer(), s.target(), "minecraft:speed", "Speed", 2, 180).command());
            assertEquals("/effect give Alex minecraft:speed infinite 0", ia.effectPreview(s.viewer(), s.target(), "minecraft:speed", "Speed", 1, -1).command());
            assertEquals(ActionResult.FAILED, ia.addEffect(s.viewer(), s.target(), "minecraft:speed", "Speed", 2, 180).code(), "an unknown effect is refused");
            assertNull(ia.unenchantPreview(s.viewer(), s.target(), "minecraft:sharpness", "Sharpness").command(), "vanilla cannot remove one enchantment");
            assertEquals("/execute in minecraft:overworld run summon minecraft:pig 10 64 10", ia.summonPreview(s.viewer(), s.target(), "minecraft:pig", "Pig", "me").command());
            assertEquals(ActionResult.FAILED, ia.summon(s.viewer(), s.target(), "minecraft:pig", "Pig", "me").code(), "an unknown entity type is refused");
            assertEquals("3:00", ItemActions.time(180));
            assertEquals("1:00:05", ItemActions.time(3605));
        }
    }
}
