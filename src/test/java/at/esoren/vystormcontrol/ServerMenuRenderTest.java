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
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.bukkit.BanEntry;
import org.bukkit.BanList;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.ServerTickManager;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.profile.PlayerProfile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

/**
 * Every page of the Server menu in every state (lists empty, full and over the row cap, every small form, the tick
 * states, Paper, Spigot and no datapack API, permissions that hide pages), rendered and checked with Core's panel
 * schema (the check the screen route runs; Control 0.1.0 failed it and always fell back to the chest), with and without
 * the screen layout blocks. Also: danger actions need a confirmed call on the server, an enforced whitelist kicks
 * exactly the unlisted non-ops, IP addresses never reach the page or the log, op/deop/stop/reload are never actions.
 */
class ServerMenuRenderTest {
    final UUID admin = UUID.fromString("00000000-0000-4000-8000-00000000a001");
    static final String IP = "203.0.113.77";

    @AfterEach
    void reset() { Look.force((Boolean) null); }

    /** Server state the mocks read; tests change it between renders. */
    static final class World0 {
        boolean whitelist = true, enforced = false, frozen = false, sprinting = false, stepping = false, autosave = true, tick = true;
        float rate = 20f;
        int idle = 0;
        final Set<OfflinePlayer> listed = new LinkedHashSet<>();
        final Set<BanEntry<?>> bans = new LinkedHashSet<>(), ipBans = new LinkedHashSet<>();
        final Set<Chunk> forced = new LinkedHashSet<>();
        final List<Player> online = new ArrayList<>();
    }

    record Setup(FullMode plugin, API core, Player viewer, ControlState state, World world, World nether, ServerMenu menu, ServerActions actions, World0 s) {}

    static OfflinePlayer offline(String name, boolean op) {
        OfflinePlayer o = mock(OfflinePlayer.class);
        UUID id = UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes());
        when(o.getUniqueId()).thenReturn(id);
        when(o.getName()).thenReturn(name);
        when(o.isOp()).thenReturn(op);
        when(o.isWhitelisted()).thenReturn(true);
        return o;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static BanEntry<?> ban(String name, String reason, Date until) {
        BanEntry e = mock(BanEntry.class);
        PlayerProfile pp = mock(PlayerProfile.class);
        when(pp.getUniqueId()).thenReturn(UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes()));
        when(pp.getName()).thenReturn(name);
        when(e.getBanTarget()).thenReturn(pp);
        when(e.getTarget()).thenReturn(name);
        when(e.getReason()).thenReturn(reason);
        when(e.getSource()).thenReturn("Admin1");
        when(e.getCreated()).thenReturn(new Date(1_790_000_000_000L));
        when(e.getExpiration()).thenReturn(until);
        return e;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static BanEntry<?> ipBan(String ip) throws Exception {
        BanEntry e = mock(BanEntry.class);
        when(e.getBanTarget()).thenReturn(InetAddress.getByName(ip));
        when(e.getTarget()).thenReturn(ip);
        when(e.getReason()).thenReturn("Bots");
        when(e.getSource()).thenReturn("Server");
        when(e.getCreated()).thenReturn(new Date(1_790_000_000_000L));
        return e;
    }

    static Chunk chunk(int x, int z) {
        Chunk c = mock(Chunk.class);
        when(c.getX()).thenReturn(x);
        when(c.getZ()).thenReturn(z);
        return c;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    Setup setup(MockedStatic<Bukkit> bukkit) throws Exception {
        World0 s = new World0();
        FullMode plugin = mock(FullMode.class);
        when(plugin.owner()).thenReturn(mock(org.bukkit.plugin.java.JavaPlugin.class));
        API core = mock(API.class, RETURNS_DEEP_STUBS);
        Lang lang = mock(Lang.class);
        when(lang.ref(anyString())).thenAnswer(i -> i.getArgument(0));
        when(lang.plain(any(org.bukkit.command.CommandSender.class), anyString(), any(Object[].class))).thenAnswer(i -> {
            Object[] all = i.getArguments();
            return all[1] + (all.length > 2 ? " " + Arrays.toString(Arrays.copyOfRange(all, 2, all.length)) : "");
        });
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
        when(plugin.mayServer(any())).thenReturn(true);
        when(core.admin().actions().missing(any(), any())).thenReturn(null);
        when(core.admin().actions().log(any()).recent(anyInt())).thenReturn(List.of());
        when(core.compat().platform().getTPS()).thenReturn(new double[]{19.98, 19.9, 20});
        when(core.gui().pickers().available()).thenReturn(true);

        World w = mock(World.class), nether = mock(World.class);
        when(w.getName()).thenReturn("world");
        when(nether.getName()).thenReturn("world_nether");
        when(w.getSeed()).thenReturn(-4172144997902289642L);
        when(w.isAutoSave()).thenAnswer(i -> s.autosave);
        when(nether.isAutoSave()).thenReturn(false);
        when(w.getForceLoadedChunks()).thenAnswer(i -> List.copyOf(s.forced));
        when(nether.getForceLoadedChunks()).thenReturn(List.of());
        when(w.isChunkForceLoaded(anyInt(), anyInt())).thenAnswer(i -> s.forced.stream().anyMatch(c -> c.getX() == (int) i.getArgument(0) && c.getZ() == (int) i.getArgument(1)));
        bukkit.when(Bukkit::getWorlds).thenReturn(List.of(w, nether));
        bukkit.when(() -> Bukkit.getWorld("world")).thenReturn(w);
        bukkit.when(() -> Bukkit.getWorld("world_nether")).thenReturn(nether);
        bukkit.when(Bukkit::getName).thenReturn("Purpur");
        bukkit.when(Bukkit::getVersion).thenReturn("26.3-2581-c4dd1b0 (MC: 26.3)");
        bukkit.when(Bukkit::getBukkitVersion).thenReturn("26.3-R0.1-SNAPSHOT");
        bukkit.when(Bukkit::getMaxPlayers).thenReturn(20);
        bukkit.when(Bukkit::getOnlinePlayers).thenAnswer(i -> (Collection) List.copyOf(s.online));
        bukkit.when(Bukkit::hasWhitelist).thenAnswer(i -> s.whitelist);
        bukkit.when(Bukkit::isWhitelistEnforced).thenAnswer(i -> s.enforced);
        bukkit.when(() -> Bukkit.setWhitelist(anyBoolean())).thenAnswer(i -> { s.whitelist = i.getArgument(0); return null; });
        bukkit.when(() -> Bukkit.setWhitelistEnforced(anyBoolean())).thenAnswer(i -> { s.enforced = i.getArgument(0); return null; });
        bukkit.when(Bukkit::getWhitelistedPlayers).thenAnswer(i -> new HashSet<>(s.listed));
        bukkit.when(Bukkit::getIdleTimeout).thenAnswer(i -> s.idle);
        bukkit.when(() -> Bukkit.setIdleTimeout(anyInt())).thenAnswer(i -> { s.idle = i.getArgument(0); return null; });
        bukkit.when(() -> Bukkit.getOfflinePlayer(any(UUID.class))).thenAnswer(i -> offline("Someone", false));
        BanList profiles = mock(BanList.class), ips = mock(BanList.class);
        when(profiles.getEntries()).thenAnswer(i -> new LinkedHashSet<>(s.bans));
        when(ips.getEntries()).thenAnswer(i -> new LinkedHashSet<>(s.ipBans));
        bukkit.when(() -> Bukkit.getBanList(BanList.Type.PROFILE)).thenReturn(profiles);
        bukkit.when(() -> Bukkit.getBanList(BanList.Type.IP)).thenReturn(ips);
        ServerTickManager tm = mock(ServerTickManager.class);
        when(tm.isFrozen()).thenAnswer(i -> s.frozen);
        when(tm.isSprinting()).thenAnswer(i -> s.sprinting);
        when(tm.isStepping()).thenAnswer(i -> s.stepping);
        when(tm.getTickRate()).thenAnswer(i -> s.rate);
        doAnswer(i -> { s.frozen = i.getArgument(0); return null; }).when(tm).setFrozen(anyBoolean());
        bukkit.when(Bukkit::getServerTickManager).thenAnswer(i -> s.tick ? tm : null);

        Player viewer = mock(Player.class);
        when(viewer.getUniqueId()).thenReturn(admin);
        when(viewer.getName()).thenReturn("Admin1");
        when(viewer.getWorld()).thenReturn(w);
        when(viewer.getLocation()).thenReturn(new Location(w, -40, 64, 37));
        when(viewer.getGameMode()).thenReturn(GameMode.CREATIVE);

        ServerActions actions = new ServerActions(plugin);
        actions.packs(packs(true));
        when(plugin.serverActions()).thenReturn(actions);
        ServerMenu menu = new ServerMenu(plugin);
        when(plugin.serverMenu()).thenReturn(menu);
        EntriesRenderTest.wireEntries(plugin);
        return new Setup(plugin, core, viewer, state, w, nether, menu, actions, s);
    }

    /** A stand-in pack list: Paper (can switch) or Spigot (list only). */
    static Datapacks packs(boolean paper) {
        List<Datapacks.Pack> list = new ArrayList<>(List.of(new Datapacks.Pack("vanilla", "Vanilla", true, true),
                new Datapacks.Pack("file/castle_loot.zip", "Castle loot", true, false), new Datapacks.Pack("trade_rebalance", "Trade rebalance", false, false)));
        return new Datapacks() {
            @Override public List<Pack> list() { return List.copyOf(list); }
            @Override public boolean canToggle() { return paper; }
            @Override public boolean set(String id, boolean enabled) {
                for (int i = 0; i < list.size(); i++) if (list.get(i).id().equals(id)) { Pack p = list.get(i); list.set(i, new Pack(p.id(), p.title(), enabled, p.required())); return true; }
                return false;
            }
            @Override public String source() { return paper ? "paper" : "spigot"; }
        };
    }

    JsonObject render(Setup s, String page, String what) {
        s.state().of(admin).serverPage = page;
        Panel panel = s.menu().render(WorldMenuRenderTest.ctx(s.viewer()));
        return assertDoesNotThrow(() -> PanelTesting.render("vystormcontrol:server", panel, s.viewer()), "Core's schema must accept " + page + ": " + what);
    }

    static void has(JsonObject doc, String... ids) { for (String id : ids) assertNotNull(PanelTesting.find(doc, id), id + " is on the page"); }

    void fill(Setup s) throws Exception {
        for (int i = 0; i < 75; i++) s.s().listed.add(offline("Player" + i, i == 3));
        s.s().bans.add(ban("Griefer", "Griefing at spawn", new Date(System.currentTimeMillis() + 86_400_000L)));
        s.s().bans.add(ban("Spammer", null, null));
        s.s().ipBans.add(ipBan(IP));
        s.s().ipBans.add(ipBan("2001:db8:85a3::8a2e:370:7334"));
        s.s().forced.add(chunk(0, 0));
        s.s().forced.add(chunk(-3, 2));
        s.s().forced.add(chunk(12, -7));
    }

    void everyPage(java.util.Set<String> caps) throws Exception {
        Look.force(caps);
        String look = caps.toString();
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            Setup s = setup(bukkit);
            ControlState.View v = s.state().of(admin);
            // empty server first
            for (ServerPage p : ServerPage.values()) { JsonObject d = render(s, p.key(), "empty (look " + look + ")"); has(d, "page"); WorldMenuRenderTest.assertClosedTabsLazy(PanelTesting.find(d, "page"), p.key()); }
            fill(s);
            JsonObject doc = render(s, "whitelist", "75 players, over the row cap");
            has(doc, "wl-on", "wl-enforce", "wl-add", "wl-list", "server-search", "wl-rm-" + offline("Player0", false).getUniqueId());
            assertNull(PanelTesting.find(doc, "wl-rm-" + offline("Player74", false).getUniqueId()), "rows stop at the cap (search finds the rest)");
            v.serverSearch = "Player74";
            has(render(s, "whitelist", "search"), "wl-rm-" + offline("Player74", false).getUniqueId());
            v.serverSearch = "nobody";
            render(s, "whitelist", "search without result");
            v.serverSearch = "";
            s.s().enforced = true;
            s.s().whitelist = false;
            render(s, "whitelist", "off and enforced");

            doc = render(s, "bans", "players and IPs");
            String key = offline("Griefer", false).getUniqueId().toString();
            has(doc, "ban-list", "ip-list", "bu-" + key, "bx-" + key, "ipu-" + ServerActions.hash(IP), "copy", "cancel", "run");
            assertFalse(doc.toString().contains(IP), "the full IP address is never in the page");
            assertTrue(doc.toString().contains("203.0.x.x"), "masked address shown");
            v.serverForm("expiry", key);
            v.expiry = "7d";
            doc = render(s, "bans", "expiry form");
            has(doc, "form", "expiry-duration");
            v.serverForm("ip-expiry", ServerActions.hash(IP));
            doc = render(s, "bans", "IP expiry form");
            has(doc, "form");
            assertFalse(doc.toString().contains(IP), "the form shows no full IP either");
            v.serverForm("expiry", "00000000-0000-0000-0000-000000000000");
            assertNull(PanelTesting.find(render(s, "bans", "a form for a ban that is gone"), "form"));

            has(render(s, "saves", "two worlds"), "save-all", "auto-world", "auto-world_nether");

            has(render(s, "datapacks", "Paper list"), "pack-vanilla", "pack-file/castle_loot.zip", "pack-trade_rebalance");
            s.actions().packs(packs(false));
            has(render(s, "datapacks", "Spigot list"), "pack-file/castle_loot.zip");
            s.actions().packs(Datapacks.NONE);
            has(render(s, "datapacks", "no API list"), "pack-list-copy");
            s.actions().packs(packs(true));

            has(render(s, "tick", "running"), "tick-freeze", "tick-step", "tick-rate", "tick-sprint");
            s.s().frozen = true;
            s.s().stepping = true;
            has(render(s, "tick", "frozen and stepping"), "tick-step-stop");
            s.s().stepping = false;
            for (String form : List.of("tick-step", "tick-rate", "tick-sprint")) {
                v.serverForm = form;
                has(render(s, "tick", form + " form"), "form");
            }
            s.s().frozen = false;
            s.s().sprinting = true;
            has(render(s, "tick", "sprinting"), "tick-sprint-stop");
            s.s().sprinting = false;
            v.serverForm = null;

            doc = render(s, "forceload", "three chunks");
            has(doc, "fl-world", "fl-here", "fl-area", "fl-clear", "fl-rm-0_0", "fl-rm-m3_2", "fl-rm-12_m7");
            v.forceWorld = "world_nether";
            has(render(s, "forceload", "another world"), "fl-here");
            v.forceWorld = "world";

            doc = render(s, "info", "info and idle");
            assertTrue(doc.toString().contains("-4172144997902289642"), "seed shown with its node");
            v.serverForm = "idle";
            has(render(s, "info", "idle form"), "form", "idle-minutes");
            v.serverForm = null;
            v.notice = "The server did not accept that.";
            render(s, "info", "with a notice");

            // the seed needs its own node; a viewer without the server nodes sees no Saves page
            when(s.core().admin().actions().missing(any(), eq(ServerAction.SEED))).thenReturn("vystormcontrol.server.seed");
            when(s.core().admin().actions().missing(any(), eq(ServerAction.SAVE_ALL.nodes))).thenReturn("vystormcontrol.server.save");
            when(s.core().admin().actions().missing(any(), eq(ServerAction.AUTOSAVE_ON.nodes))).thenReturn("vystormcontrol.server.save");
            when(s.core().admin().actions().missing(any(), eq(ServerAction.AUTOSAVE_OFF.nodes))).thenReturn("vystormcontrol.server.save");
            assertFalse(render(s, "info", "without the seed node").toString().contains("-4172144997902289642"));
            assertFalse(s.menu().visible(s.viewer()).contains(ServerPage.SAVES), "Saves hidden without its nodes");
            render(s, "saves", "a hidden page asked for");

            // a server without a tick manager hides the page
            s.s().tick = false;
            assertFalse(s.menu().visible(s.viewer()).contains(ServerPage.TICK));
            render(s, "tick", "no tick manager");
        }
    }

    @Test
    void givenEveryServerPageState_whenRenderedWithEveryCapabilitySet_thenCoreAcceptsIt() throws Exception { for (var caps : PlayerMenuRenderTest.MODES) everyPage(caps); }

    @Test
    void givenNoPage_whenRendered_thenCoreAcceptsTheEmptyMenu() throws Exception {
        for (boolean look : new boolean[]{false, true}) {
            Look.force(look);
            try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
                Setup s = setup(bukkit);
                when(s.core().admin().actions().missing(any(), any())).thenReturn("vystormcontrol.server.info");
                assertTrue(s.menu().visible(s.viewer()).isEmpty());
                render(s, "whitelist", "nothing allowed (look " + look + ")");
            }
        }
    }

    @Test
    void givenWhitelistOnWithEnforce_whenRun_thenItAsksAndKicksOnlyUnlistedNonOps() throws Exception {
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            Setup s = setup(bukkit);
            PlayerMenuRenderTest.runnerLikeCore(s.core());
            s.s().whitelist = false;
            s.s().enforced = true;
            Player stranger = mock(Player.class), friend = mock(Player.class), op = mock(Player.class);
            when(stranger.isOnline()).thenReturn(true);
            when(friend.isOnline()).thenReturn(true);
            when(friend.isWhitelisted()).thenReturn(true);
            when(op.isOnline()).thenReturn(true);
            when(op.isOp()).thenReturn(true);
            s.s().online.addAll(List.of(stranger, friend, op));
            ActionPreview p = s.actions().whitelistSwitchPreview(s.viewer(), true);
            assertTrue(p.confirm(), "on with enforce asks");
            assertTrue(p.text().contains("server.whitelist.action-on-enforce") && p.text().contains("count, 1"), p.text());
            assertEquals(ActionResult.NEEDS_CONFIRM, s.actions().whitelistSwitch(s.viewer(), true, false).code());
            assertFalse(s.s().whitelist, "nothing changed without the confirm");
            verify(stranger, never()).kickPlayer(anyString());
            ActionResult r = s.actions().whitelistSwitch(s.viewer(), true, true);
            assertTrue(r.isOk(), r.toString());
            assertTrue(s.s().whitelist);
            verify(stranger).kickPlayer(anyString());
            verify(friend, never()).kickPlayer(anyString());
            verify(op, never()).kickPlayer(anyString());
            assertFalse(s.actions().whitelistSwitchPreview(s.viewer(), false).confirm(), "off does not ask");
            s.s().enforced = false;
            assertFalse(s.actions().whitelistSwitchPreview(s.viewer(), true).confirm(), "on without enforce does not ask");
        }
    }

    @Test
    void givenDangerActions_whenRunWithoutConfirm_thenNothingHappensAndTheNodesAreRight() throws Exception {
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            Setup s = setup(bukkit);
            PlayerMenuRenderTest.runnerLikeCore(s.core());
            fill(s);
            assertEquals(ActionResult.NEEDS_CONFIRM, s.actions().pause(s.viewer(), s.world(), false).code());
            assertTrue(s.actions().pausePreview(s.viewer(), s.world()).world().equals(s.world().getName()));
            verify(s.world(), never()).setAutoSave(false);
            String ip = ServerActions.hash(IP);
            BanEntry<?> ipEntry = s.s().ipBans.iterator().next();
            assertEquals(ActionResult.NEEDS_CONFIRM, s.actions().pardon(s.viewer(), ip, true, false).code(), "an IP unban is never a single click");
            verify(ipEntry, never()).remove();
            assertEquals(ActionResult.NEEDS_CONFIRM, s.actions().expiry(s.viewer(), ip, true, "1d", false).code());
            ActionPreview ipPreview = s.actions().pardonPreview(s.viewer(), ServerActions.banByKey(ip, true));
            assertNull(ipPreview.command(), "no command with the full address to copy");
            assertFalse((ipPreview.text() + ipPreview.apiCall() + ipPreview.target() + ipPreview.before() + ipPreview.after()).contains(IP), "the log line has no full IP");
            String griefer = offline("Griefer", false).getUniqueId().toString();
            BanEntry<?> g = s.s().bans.iterator().next();
            doAnswer(i -> { s.s().bans.remove(g); return null; }).when(g).remove();
            ActionResult unban = s.actions().pardon(s.viewer(), griefer, false, false);
            assertTrue(unban.isOk(), "a player unban acts at once: " + unban);
            verify(g).remove();
            assertEquals("/pardon Griefer", s.actions().pardonPreview(s.viewer(), new ServerActions.Ban(griefer, null, "Griefer", "", "", null, null, false)).command());

            assertEquals(ActionResult.NEEDS_CONFIRM, s.actions().datapack(s.viewer(), "file/castle_loot.zip", false, false).code());
            assertTrue(s.actions().pack("file/castle_loot.zip").enabled(), "the pack stays on without the confirm");
            var previousSource = ServerTools.source;
            try {
                ServerTools.source = () -> List.of("castle:before");
                ServerTools.forget();
                assertEquals(List.of("castle:before"), ServerTools.functions());
                ServerTools.source = () -> List.of("castle:after");
                assertTrue(s.actions().datapack(s.viewer(), "file/castle_loot.zip", false, true).isOk());
                assertEquals(List.of("castle:after"), ServerTools.functions());
            } finally { ServerTools.source = previousSource; ServerTools.forget(); }
            assertFalse(s.actions().pack("file/castle_loot.zip").enabled());
            assertEquals(ActionResult.FAILED, s.actions().datapack(s.viewer(), "vanilla", false, true).code(), "the vanilla pack cannot be disabled");
            s.actions().packs(packs(false));
            assertEquals(ActionResult.FAILED, s.actions().datapack(s.viewer(), "trade_rebalance", true, true).code(), "Spigot cannot switch packs");
            assertEquals("/datapack enable \"file/castle_loot.zip\"", s.actions().datapackPreview(s.viewer(), s.actions().pack("file/castle_loot.zip"), true).command());

            assertEquals(ActionResult.NEEDS_CONFIRM, s.actions().forceClear(s.viewer(), s.world(), false).code());
            assertEquals(ActionResult.NEEDS_CONFIRM, s.actions().sprint(s.viewer(), 1200, false).code());
            assertFalse(s.actions().sprintPreview(s.viewer(), 0).confirm(), "stopping a sprint does not ask");
            assertEquals(ActionResult.NEEDS_CONFIRM, s.actions().forceArea(s.viewer(), s.world(), 0, 0, 16 * 17 - 1, 15, false).code(), "an area asks");
            assertEquals(ActionResult.FAILED, s.actions().forceArea(s.viewer(), s.world(), 0, 0, 16 * 17 - 1, 16 * 17 - 1, true).code(), "289 chunks are over vanilla's 256");
            verify(s.world(), never()).setChunkForceLoaded(anyInt(), anyInt(), anyBoolean());
        }
    }

    @Test
    void givenAreas_whenCounted_thenVanillasLimitHolds() {
        assertEquals(1, ServerActions.chunks(0, 0, 15, 15));
        assertEquals(4, ServerActions.chunks(-1, -1, 0, 0));
        assertEquals(256, ServerActions.chunks(15, 15, 15 + 240, 15 + 240), "241 blocks touch at most 16 chunks per axis");
        assertEquals(289, ServerActions.chunks(15, 15, 15 + 241, 15 + 241));
        assertEquals("203.0.x.x", ServerActions.mask(IP));
        assertEquals("2001:db8:x:x", ServerActions.mask("2001:db8:85a3::8a2e:370:7334"));
        assertFalse(ServerActions.hash(IP).contains("203"));
        assertTrue(ServerActions.hash(IP).matches("ip[0-9a-f]{12}"));
        assertEquals("vanilla", Datapacks.quoted("vanilla"));
        assertTrue(new Datapacks.Pack("vanilla", "Default", true, false).locked(), "Purpur 26.3 does not mark vanilla as required; it stays locked");
        assertFalse(new Datapacks.Pack("file/x", "x", true, false).locked());
        assertEquals("\"file/a b.zip\"", Datapacks.quoted("file/a b.zip"));
    }

    @Test
    void givenTheServerActions_whenListed_thenOwnAndVanillaNodesAndNeverOpStopOrReload() {
        Set<String> ids = new HashSet<>();
        for (ServerAction a : ServerAction.values()) {
            assertTrue(ids.add(a.id), "unique id " + a.id);
            assertTrue(a.nodes.getFirst().startsWith("vystormcontrol."), a + " own node first");
            assertTrue(a.nodes.stream().anyMatch(n -> n.startsWith("minecraft.command.")), a + " needs the vanilla node too");
            for (String n : a.nodes) for (String never : List.of(".op", ".deop", ".stop", ".reload", ".restart")) assertFalse(n.endsWith(never), a + " " + n);
            assertNotNull(Catalog.ofAction(a.id), a + " has a catalog entry");
        }
        for (ServerPage p : ServerPage.values()) for (List<String> n : p.anyOf) assertFalse(n.isEmpty(), p.key());
        assertTrue(ServerAction.IP_PARDON.danger && ServerAction.IP_EXPIRY.danger && ServerAction.DATAPACK.danger && ServerAction.FORCELOAD_CLEAR.danger);
        assertEquals("server-forceload", Catalog.search("forceload", Catalog.ALL, Catalog.Entry::id, Catalog.Entry::id).getFirst().id());
        assertEquals("server-datapacks", Catalog.search("/datapack", Catalog.ALL, e -> "", e -> "").getFirst().id());
        assertEquals("server-idle", Catalog.search("setidle", Catalog.ALL, e -> "", e -> "").getFirst().id());
        for (Catalog.Entry e : Catalog.ALL) if (e.area() == Catalog.Area.SERVER) assertNotNull(ServerPage.of(e.page()), e.id());
        ControlState.View v = new ControlState().of(UUID.randomUUID());
        ServerMenu.applyArg(v, "TICK");
        assertEquals("tick", v.serverPage);
        ServerMenu.applyArg(v, "nope");
        assertEquals("tick", v.serverPage, "an unknown page keeps the page");
    }

    @Test
    void givenThePermissionGate_whenAPlayerMayOrMayNot_thenTheDashboardNodeFollows() {
        AtomicBoolean may = new AtomicBoolean(true);
        Player p = mock(Player.class);
        UUID id = UUID.randomUUID();
        when(p.getUniqueId()).thenReturn(id);
        when(p.isOnline()).thenReturn(true);
        PermissionAttachment a = mock(PermissionAttachment.class);
        AtomicReference<Map.Entry<String, Boolean>> set = new AtomicReference<>();
        doAnswer(i -> { set.set(Map.entry(i.getArgument(0), i.getArgument(1))); return null; }).when(a).setPermission(anyString(), anyBoolean());
        when(p.addAttachment(any())).thenReturn(a);
        DashboardGate gate = new DashboardGate(null, x -> may.get());
        gate.refresh(p);
        assertTrue(gate.holds(id));
        assertEquals(Map.entry(DashboardGate.NODE, true), set.get());
        gate.refresh(p);
        verify(p, times(1)).addAttachment(any());
        may.set(false);
        gate.refresh(p);
        assertFalse(gate.holds(id));
        verify(p).removeAttachment(a);
    }
}
