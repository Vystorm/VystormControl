package at.esoren.vystormcontrol;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.actions.ActionResult;
import Vystorm.vystorm_core.compat.gamerule.GameRuleCategory;
import Vystorm.vystorm_core.compat.gamerule.GameRuleInfo;
import Vystorm.vystorm_core.compat.gamerule.GameRuleKind;
import Vystorm.vystorm_core.panel.PanelTesting;
import com.google.gson.JsonObject;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

/**
 * The 0.5.0 Time and Weather additions: day and moon math, hour steps, sleep percentage, own weather lengths (range
 * changes, the random draw and the moment it is applied), the time sync targets and copy, the pages through Core's panel
 * schema in all three looks, and a chest tile for every new control.
 */
class SkyTest {
    @AfterEach
    void reset() {
        Look.force((Boolean) null);
        ControlChest.items = org.bukkit.inventory.ItemStack::new;
    }

    // ---- pure math

    @Test
    void givenFullTimes_whenReadAsDayAndMoon_thenVanillasNumbering() {
        assertEquals(1, Sky.dayNumber(0));
        assertEquals(1, Sky.dayNumber(23_999));
        assertEquals(2, Sky.dayNumber(24_000));
        assertEquals(0, Sky.phase(0), "day 1 is a full moon");
        assertEquals(4, Sky.phase(4 * 24_000 + 100), "day 5 is a new moon");
        assertEquals(0, Sky.phase(8 * 24_000), "eight phases");
        assertEquals("full", Sky.PHASES.getFirst());
        assertEquals("new", Sky.PHASES.get(4));
    }

    @Test
    void givenADayOrPhase_whenSet_thenTheTimeOfDayIsKeptAndTheClockNeverRunsBackForTheMoon() {
        long now = 10 * 24_000 + 13_000;   // day 11, night
        assertEquals(4 * 24_000 + 13_000, Sky.withDay(now, 5));
        assertEquals(13_000, Sky.withDay(now, 0), "day 1 at the least");
        for (int phase = 0; phase < 8; phase++) {
            long t = Sky.withPhase(now, phase);
            assertEquals(phase, Sky.phase(t), "phase " + phase);
            assertEquals(13_000, Math.floorMod(t, 24_000L), "time of day kept");
            assertTrue(t >= now && t - now < 8 * 24_000L, "forward, at most 7 days");
        }
        assertEquals(now, Sky.withPhase(now, Sky.phase(now)), "already that phase: unchanged");
        assertEquals(Sky.phase(now), Sky.phase(Sky.withPhase(now, Sky.phase(now) + 8)), "phases wrap");
    }

    @Test
    void givenHourSteps_whenApplied_thenThousandTicksEachAndNeverBelowZero() {
        assertEquals(7_000, Sky.step(1_000, 6));
        assertEquals(0, Sky.step(1_000, -6));
        assertEquals(24_500, Sky.step(23_500, 1), "crossing midnight counts the next day");
        assertEquals(List.of(-6, -1, 1, 6), Sky.STEPS);
        assertEquals("6:00", Sky.clock(0));
        assertEquals("18:30", Sky.clock(24_000 * 3 + 12_500));
        assertEquals("0:00", Sky.clock(18_000));
        assertEquals("5:59", Sky.clock(23_999));
    }

    @Test
    void givenSleepPercentages_whenRead_thenAboveOneHundredNeverSkipsAndTheFieldStaysInRange() {
        assertTrue(Sky.skips(100));
        assertTrue(Sky.skips(0));
        assertFalse(Sky.skips(Sky.NEVER_SKIPS));
        assertEquals(100, Sky.shownPercentage(101));
        assertEquals(0, Sky.shownPercentage(-3));
    }

    @Test
    void givenRanges_whenOneEndChanges_thenTheOtherFollowsAndTheDrawStaysInside() {
        Sky.Range r = new Sky.Range(10, 20);
        assertEquals(new Sky.Range(25, 25), Sky.change(r, true, 25), "a minimum above the maximum pulls it along");
        assertEquals(new Sky.Range(5, 5), Sky.change(r, false, 5));
        assertEquals(new Sky.Range(10, 30), Sky.change(r, false, 30));
        assertThrows(IllegalArgumentException.class, () -> new Sky.Range(0, 5));
        assertThrows(IllegalArgumentException.class, () -> new Sky.Range(6, 5));
        assertEquals(-1, Sky.minutes(0));
        assertEquals(-1, Sky.minutes(1441));
        assertEquals(30, Sky.minutes(29.6));
        assertEquals(12_000, Sky.draw(r, b -> 0), "lowest draw = min");
        assertEquals(24_000, Sky.draw(r, b -> b - 1), "highest draw = max");
        java.util.Random random = new java.util.Random(7);
        for (int i = 0; i < 1000; i++) {
            int d = Sky.draw(new Sky.Range(3, 13), b -> random.nextLong(b));
            assertTrue(d >= 3 * 1200 && d <= 13 * 1200, "inside: " + d);
        }
        assertEquals(new Sky.Range(10, 150), Sky.VANILLA.get(Sky.Kind.CLEAR));
        assertEquals("10-20 min", Sky.show(Sky.VANILLA.get(Sky.Kind.RAIN)));
        assertEquals("7 min", Sky.show(new Sky.Range(7, 7)));
    }

    @Test
    void givenSavedEntries_whenParsed_thenBrokenAndVanillaRangesAreLeftOut() {
        Map<Sky.Kind, Sky.Range> p = WeatherLengths.parse(Map.of("world", "w", "clear", List.of(30, 60), "rain", List.of(10, 20), "thunder", List.of(9, 2)));
        assertEquals(Map.of(Sky.Kind.CLEAR, new Sky.Range(30, 60)), p, "rain is vanilla, thunder is broken");
        assertTrue(WeatherLengths.parse(Map.of("world", "w", "clear", "x")).isEmpty());
    }

    @Test
    void givenWorlds_whenTheSyncDecides_thenOnlyOtherNormalUnlockedWorldsWithoutOwnLengthFollow() {
        assertNull(Sky.syncSkip(true, false, false, false));
        assertEquals("source", Sky.syncSkip(true, true, false, false));
        assertEquals("no-clock", Sky.syncSkip(false, false, false, false));
        assertEquals("locked", Sky.syncSkip(true, false, true, false));
        assertEquals("own-length", Sky.syncSkip(true, false, false, true));
    }

    // ---- weather lengths on a mock world

    record Weather(FullMode plugin, World w, int[] rain, int[] thunder, Object[] cycle) {}

    Weather weather() {
        FullMode plugin = mock(FullMode.class);
        when(plugin.owner()).thenReturn(mock(org.bukkit.plugin.java.JavaPlugin.class));
        Vystorm.vystorm_core.API core = mock(Vystorm.vystorm_core.API.class, RETURNS_DEEP_STUBS);
        when(plugin.core()).thenReturn(core);
        when(plugin.owner().getDataFolder()).thenReturn(new java.io.File("build/tmp/weather-lengths-test"));
        when(plugin.owner().getLogger()).thenReturn(java.util.logging.Logger.getLogger("test"));
        Object[] cycle = {Boolean.TRUE};
        when(core.compat().gameRules().value(any(), eq(DayLength.WEATHER_CYCLE))).thenAnswer(i -> Optional.of(cycle[0]));
        World w = mock(World.class);
        when(w.getName()).thenReturn("world");
        int[] rain = {0}, thunder = {0};
        when(w.getWeatherDuration()).thenAnswer(i -> rain[0]);
        doAnswer(i -> { rain[0] = i.getArgument(0); return null; }).when(w).setWeatherDuration(anyInt());
        when(w.getThunderDuration()).thenAnswer(i -> thunder[0]);
        doAnswer(i -> { thunder[0] = i.getArgument(0); return null; }).when(w).setThunderDuration(anyInt());
        return new Weather(plugin, w, rain, thunder, cycle);
    }

    @Test
    void givenOwnLengths_whenVanillaIsAboutToDrawANewWeather_thenTheLengthComesFromTheOwnRange() {
        Weather x = weather();
        WeatherLengths wl = new WeatherLengths(x.plugin());
        wl.random = b -> b - 1;   // the longest
        Map<Sky.Kind, Sky.Range> own = new EnumMap<>(Sky.Kind.class);
        own.put(Sky.Kind.CLEAR, new Sky.Range(2, 3));
        own.put(Sky.Kind.RAIN, new Sky.Range(4, 5));
        own.put(Sky.Kind.THUNDER, new Sky.Range(6, 7));

        x.rain()[0] = 500;
        wl.apply(x.w(), own);
        assertEquals(500, x.rain()[0], "a running weather is left alone");

        x.rain()[0] = 0;   // clear just started (rain ended last tick)
        wl.apply(x.w(), own);
        assertEquals(3 * 1200, x.rain()[0], "clear: the own clear range");

        when(x.w().hasStorm()).thenReturn(true);
        x.rain()[0] = 0;
        wl.apply(x.w(), own);
        assertEquals(5 * 1200, x.rain()[0], "rain: the own rain range");

        when(x.w().isThundering()).thenReturn(true);
        wl.apply(x.w(), own);
        assertEquals(7 * 1200, x.thunder()[0], "thunderstorm: the own thunder range");

        when(x.w().isThundering()).thenReturn(false);
        x.thunder()[0] = 0;
        wl.apply(x.w(), own);
        assertEquals(0, x.thunder()[0], "the wait until thunder stays vanilla's");

        x.rain()[0] = 0;
        x.cycle()[0] = Boolean.FALSE;
        wl.apply(x.w(), own);
        assertEquals(0, x.rain()[0], "advance_weather off: nothing counts, nothing is drawn");

        x.cycle()[0] = Boolean.TRUE;
        when(x.w().getClearWeatherDuration()).thenReturn(600);
        wl.apply(x.w(), own);
        assertEquals(0, x.rain()[0], "/weather clear holds the counters");

        when(x.w().getClearWeatherDuration()).thenReturn(0);
        wl.apply(x.w(), Map.of(Sky.Kind.CLEAR, new Sky.Range(2, 3)));
        assertEquals(0, x.rain()[0], "no own rain range: vanilla draws");
    }

    @Test
    void givenLengthsAndAReset_whenRead_thenVanillaFillsTheGapsAndResetForgetsThem() {
        Weather x = weather();
        WeatherLengths wl = new WeatherLengths(x.plugin());
        assertFalse(wl.custom(x.w()));
        assertEquals(Sky.VANILLA, wl.ranges(x.w()));
        wl.set(x.w(), Sky.Kind.RAIN, new Sky.Range(1, 2));
        assertTrue(wl.custom(x.w()));
        assertEquals(new Sky.Range(1, 2), wl.ranges(x.w()).get(Sky.Kind.RAIN));
        assertEquals(Sky.VANILLA.get(Sky.Kind.THUNDER), wl.ranges(x.w()).get(Sky.Kind.THUNDER));
        wl.set(x.w(), Sky.Kind.RAIN, Sky.VANILLA.get(Sky.Kind.RAIN));
        assertFalse(wl.custom(x.w()), "setting vanilla's range back is no own length");
        wl.set(x.w(), Sky.Kind.CLEAR, new Sky.Range(1, 2));
        wl.reset(x.w());
        assertFalse(wl.custom(x.w()));
    }

    // ---- time sync on mock worlds

    @Test
    void givenASyncSource_whenTheTaskTicks_thenOtherNormalWorldsTakeItsTimeAndLockedNetherAndOwnLengthOnesDoNot() throws Exception {
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            FullMode plugin = mock(FullMode.class);
            when(plugin.owner()).thenReturn(mock(org.bukkit.plugin.java.JavaPlugin.class));
            Vystorm.vystorm_core.API core = mock(Vystorm.vystorm_core.API.class, RETURNS_DEEP_STUBS);
            when(plugin.core()).thenReturn(core);
            when(plugin.owner().getDataFolder()).thenReturn(new java.io.File("build/tmp/time-sync-test"));
            when(plugin.owner().getLogger()).thenReturn(java.util.logging.Logger.getLogger("test"));
            WorldsLink worlds = mock(WorldsLink.class);
            when(worlds.managed(anyString())).thenReturn(Map.of());
            when(worlds.managed("locked")).thenReturn(Map.of(WorldsLink.Aspect.TIME, "noon"));
            when(plugin.worlds()).thenReturn(worlds);
            DayLength dl = mock(DayLength.class);
            when(plugin.dayLength()).thenReturn(dl);
            World src = world("world", World.Environment.NORMAL, 50_000), other = world("other", World.Environment.NORMAL, 3),
                    nether = world("world_nether", World.Environment.NETHER, 3), locked = world("locked", World.Environment.NORMAL, 3),
                    own = world("own", World.Environment.NORMAL, 3);
            when(dl.custom(own)).thenReturn(true);
            bukkit.when(Bukkit::getWorlds).thenReturn(List.of(src, other, nether, locked, own));
            bukkit.when(() -> Bukkit.getWorld("world")).thenReturn(src);
            TimeSync sync = new TimeSync(plugin);
            assertEquals(List.of(other), sync.targets("world"));
            sync.source("world");
            assertSame(src, sync.clockWorld(other));
            assertSame(locked, sync.clockWorld(locked));
            var tick = TimeSync.class.getDeclaredMethod("tick");
            tick.setAccessible(true);
            tick.invoke(sync);
            verify(other).setFullTime(50_000);
            verify(nether, never()).setFullTime(anyLong());
            verify(locked, never()).setFullTime(anyLong());
            verify(own, never()).setFullTime(anyLong());
            verify(src, never()).setFullTime(anyLong());
            sync.source(null);
            tick.invoke(sync);
            verify(other, times(1)).setFullTime(anyLong());
        }
    }

    static World world(String name, World.Environment env, long time) {
        World w = mock(World.class);
        when(w.getName()).thenReturn(name);
        when(w.getEnvironment()).thenReturn(env);
        when(w.getFullTime()).thenReturn(time);
        return w;
    }

    // ---- actions

    @Test
    void givenTheMoonAndDayActions_whenRun_thenTheFullTimeIsSetAndLockedOrClocklessWorldsAreRefused() {
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            WorldMenuRenderTest.Setup s = new WorldMenuRenderTest().setup(bukkit);
            FullMode plugin = s.plugin();
            @SuppressWarnings("unchecked") var run = when(plugin.core().admin().actions().run(any(), any(), any(), anyBoolean(), any()));
            run.thenAnswer(i -> ((Supplier<ActionResult>) i.getArgument(4)).get());
            when(plugin.actions().in(any(), anyString())).thenAnswer(i -> "/execute in x run " + i.getArgument(1));
            SkyActions sky = new SkyActions(plugin);
            World w = s.world();
            long[] full = {10 * 24_000 + 13_000};
            when(w.getFullTime()).thenAnswer(i -> full[0]);
            doAnswer(i -> { full[0] = i.getArgument(0); return null; }).when(w).setFullTime(anyLong());
            when(w.getEnvironment()).thenReturn(World.Environment.NORMAL);
            assertTrue(sky.moon(s.player(), w, 4).isOk());
            assertEquals(4, Sky.phase(full[0]));
            assertEquals(13_000, Math.floorMod(full[0], 24_000L));
            assertTrue(sky.day(s.player(), w, 3).isOk());
            assertEquals(2 * 24_000 + 13_000, full[0]);
            assertTrue(sky.step(s.player(), w, -6).isOk());
            assertEquals(2 * 24_000 + 7_000, full[0]);
            assertFalse(sky.day(s.player(), w, 0).isOk(), "day 0 is refused");
            when(w.getEnvironment()).thenReturn(World.Environment.NETHER);
            assertEquals("durations.no-cycle", sky.moon(s.player(), w, 1).message());
            when(w.getEnvironment()).thenReturn(World.Environment.NORMAL);
            when(plugin.worlds().managed("world")).thenReturn(Map.of(WorldsLink.Aspect.TIME, "noon"));
            assertEquals("managed.refused", sky.step(s.player(), w, 1).message());
        }
    }

    @Test
    void givenSleepAndFireSwitches_whenRun_thenTheRightRuleAndValueForTheVersion() {
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            WorldMenuRenderTest.Setup s = new WorldMenuRenderTest().setup(bukkit);
            FullMode plugin = s.plugin();
            SkyActions sky = new SkyActions(plugin);
            World w = s.world();
            when(plugin.actions().rule(any(), any(), anyString(), any(), any(), anyString())).thenReturn(ActionResult.ok("ok"));
            when(plugin.core().compat().gameRules().value(w, DayLength.SLEEP_PERCENT)).thenReturn(Optional.of(35));
            sky.sleepSkips(s.player(), w, false);
            verify(plugin.actions()).rule(s.player(), w, DayLength.SLEEP_PERCENT, 101, SkyActions.TIME_RULES, "world-sleep");
            sky.sleepSkips(s.player(), w, true);
            verify(plugin.actions()).rule(s.player(), w, DayLength.SLEEP_PERCENT, 35, SkyActions.TIME_RULES, "world-sleep");
            assertFalse(sky.sleepPercent(s.player(), w, 101).isOk(), "the field takes 0..100");
            sky.phantoms(s.player(), w, false);
            verify(plugin.actions()).rule(s.player(), w, SkyActions.SPAWN_PHANTOMS, false, SkyActions.TIME_RULES, "world-sleep");
            var gr = plugin.core().compat().gameRules();
            // 26.x: an integer radius (0 = off, the default back on)
            when(gr.rule(any(), eq(SkyActions.FIRE))).thenReturn(Optional.of(new GameRuleInfo(SkyActions.FIRE, SkyActions.FIRE, "doFireTick", GameRuleKind.INTEGER,
                    -1, Integer.MAX_VALUE, 128, 128, GameRuleCategory.WORLD, false, true)));
            sky.fire(s.player(), w, false);
            verify(plugin.actions()).rule(s.player(), w, SkyActions.FIRE, 0, SkyActions.WEATHER_RULES, "world-lightning");
            sky.fire(s.player(), w, true);
            verify(plugin.actions()).rule(s.player(), w, SkyActions.FIRE, 128, SkyActions.WEATHER_RULES, "world-lightning");
            // 1.20.6: doFireTick is a switch
            when(gr.rule(any(), eq(SkyActions.FIRE))).thenReturn(Optional.of(new GameRuleInfo(SkyActions.FIRE, SkyActions.FIRE, "doFireTick", GameRuleKind.BOOLEAN,
                    0, 1, true, true, GameRuleCategory.WORLD, false, true)));
            sky.fire(s.player(), w, false);
            verify(plugin.actions()).rule(s.player(), w, SkyActions.FIRE, false, SkyActions.WEATHER_RULES, "world-lightning");
            when(gr.value(any(), eq(SkyActions.FIRE))).thenReturn(Optional.of(0));
            assertFalse(sky.fireOn(w));
            when(gr.value(any(), eq(SkyActions.FIRE))).thenReturn(Optional.of(Boolean.TRUE));
            assertTrue(sky.fireOn(w));
        }
    }

    @Test
    void givenNewActionIds_whenMappedToTheCatalog_thenRecentAndSearchFindThem() {
        assertEquals("world-moon", Catalog.ofAction(SkyActions.MOON).id());
        assertEquals("world-moon", Catalog.ofAction(SkyActions.STEP).id());
        assertEquals("world-timesync", Catalog.ofAction(SkyActions.SYNC).id());
        assertEquals("world-weathercycle", Catalog.ofAction(SkyActions.THUNDER).id());
        assertEquals("world-weatherlength", Catalog.ofAction(SkyActions.LENGTHS).id());
        assertEquals("world-lightning", Catalog.ofAction(SkyActions.LIGHTNING).id());
        for (String[] q : new String[][]{{"moon", "world-moon"}, {"phase", "world-moon"}, {"sleep", "world-sleep"}, {"phantom", "world-sleep"},
                {"lightning", "world-lightning"}, {"thunder", "world-weathercycle"}, {"weathercycle", "world-weathercycle"}, {"weather length", "world-weatherlength"}})
            assertEquals(q[1], Catalog.search(q[0], Catalog.ALL, e -> "", e -> "").getFirst().id(), q[0]);
        assertEquals("world-time", Catalog.search("/time", Catalog.ALL, e -> "", e -> "").getFirst().id());
    }

    // ---- pages through Core's panel schema

    static final List<String> TIME_IDS = List.of("sky-day", "sky-moon", "sky-step-m6", "sky-step-m1", "sky-step-p1", "sky-step-p6", "sky-skips", "sky-sleep-percent",
            "sky-phantoms", "sky-all-time", "sky-all-daylength", "sky-sync", "clock", "time-exact");
    static final List<String> WEATHER_IDS = List.of("sky-cycle", "sky-lock-clear", "sky-lock-rain", "sky-lock-thunder", "sky-thunder", "sky-thunder-m300", "sky-thunder-p300",
            "sky-len-clear-min", "sky-len-clear-max", "sky-len-rain-min", "sky-len-rain-max", "sky-len-thunder-min", "sky-len-thunder-max", "sky-len-vanilla",
            "sky-damage", "sky-strike-me", "sky-strike-pick", "sky-fire", "weather-time-set");

    WorldMenuRenderTest.Setup wired(MockedStatic<Bukkit> bukkit) {
        WorldMenuRenderTest.Setup s = new WorldMenuRenderTest().setup(bukkit);
        FullMode plugin = s.plugin();
        when(s.world().getEnvironment()).thenReturn(World.Environment.NORMAL);
        when(s.world().getFullTime()).thenReturn(11L * 24_000 + 6_000);
        when(plugin.sky()).thenReturn(new SkyActions(plugin));
        when(plugin.durations()).thenReturn(new DurationActions(plugin));
        when(plugin.weatherLengths()).thenReturn(new WeatherLengths(plugin));
        when(plugin.timeSync()).thenReturn(new TimeSync(plugin));
        when(plugin.owner().getDataFolder()).thenReturn(new java.io.File("build/tmp/sky-render-test"));
        when(plugin.owner().getLogger()).thenReturn(java.util.logging.Logger.getLogger("test"));
        DayLength dl = mock(DayLength.class);
        when(dl.setting(any())).thenReturn(new DayLength.Setting());
        when(dl.enabled()).thenReturn(true);
        when(plugin.dayLength()).thenReturn(dl);
        var gr = plugin.core().compat().gameRules();
        when(gr.value(any(), eq(DayLength.SLEEP_PERCENT))).thenReturn(Optional.of(50));
        when(gr.value(any(), eq(SkyActions.FIRE))).thenReturn(Optional.of(128));
        return s;
    }

    @Test
    void givenTimeAndWeatherPages_whenRenderedInEveryLook_thenCoreAcceptsThemWithEveryNewControl() {
        for (Set<String> caps : PlayerMenuRenderTest.MODES) {
            Look.force(caps);
            try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
                WorldMenuRenderTest.Setup s = wired(bukkit);
                ControlState.View v = s.state().of(s.player().getUniqueId());
                v.page = "time";
                JsonObject doc = DurationsTest.render(s, "time " + caps);
                for (String id : TIME_IDS) assertNotNull(PanelTesting.find(doc, id), id + " on the time page " + caps);
                if (Look.on()) assertNotNull(PanelTesting.find(doc, "time-cards"), "the cards scroll in one box " + caps);
                JsonObject pct = PanelTesting.find(doc, "sky-sleep-percent");
                assertEquals(50, pct.get("value").getAsDouble());
                assertEquals(100, pct.get("max").getAsDouble());

                // "never skips" (101): the field stays in its range and is off
                when(s.plugin().core().compat().gameRules().value(any(), eq(DayLength.SLEEP_PERCENT))).thenReturn(Optional.of(101));
                doc = DurationsTest.render(s, "time, never skips " + caps);
                pct = PanelTesting.find(doc, "sky-sleep-percent");
                assertEquals(100, pct.get("value").getAsDouble());
                assertTrue(pct.has("disabled") && pct.get("disabled").getAsBoolean());

                // the nether: no day and moon, no sync
                when(s.world().getEnvironment()).thenReturn(World.Environment.NETHER);
                doc = DurationsTest.render(s, "time in the nether " + caps);
                assertNull(PanelTesting.find(doc, "sky-moon"));
                assertNull(PanelTesting.find(doc, "sky-sync"));
                when(s.world().getEnvironment()).thenReturn(World.Environment.NORMAL);

                v.page = "weather";
                doc = DurationsTest.render(s, "weather " + caps);
                for (String id : WEATHER_IDS) assertNotNull(PanelTesting.find(doc, id), id + " on the weather page " + caps);
                if (Look.on()) assertNotNull(PanelTesting.find(doc, "weather-cards"));
                JsonObject max = PanelTesting.find(doc, "sky-len-clear-max");
                assertEquals(150, max.get("value").getAsDouble(), "vanilla's range is shown by default");

                // thundering, own lengths, no lightning permission
                when(s.world().isThundering()).thenReturn(true);
                when(s.world().hasStorm()).thenReturn(true);
                when(s.world().getThunderDuration()).thenReturn(4_000);
                s.plugin().weatherLengths().set(s.world(), Sky.Kind.THUNDER, new Sky.Range(1, 2));
                when(s.plugin().core().admin().actions().missing(any(), eq(SkyActions.LIGHTNING_NODES))).thenReturn("vystormcontrol.world.lightning");
                doc = DurationsTest.render(s, "weather, thunder " + caps);
                assertEquals(2, PanelTesting.find(doc, "sky-len-thunder-max").get("value").getAsDouble());
                assertNull(PanelTesting.find(doc, "sky-strike-me"), "no lightning without its node");
                assertNotNull(PanelTesting.find(doc, "sky-fire"));
            }
        }
    }

    // ---- the chest fallback

    @Test
    void givenTheChestFallback_whenTimeAndWeatherAreDrawn_thenEveryNewControlHasATile() {
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            WorldMenuRenderTest.Setup s = wired(bukkit);
            FullMode plugin = s.plugin();
            when(plugin.mayWorld(any())).thenReturn(true);
            ControlChest.items = m -> mock(org.bukkit.inventory.ItemStack.class);
            var platform = plugin.core().compat().platform();
            when(plugin.core().compat().gameRules().value(any(), eq("advance_time"))).thenReturn(Optional.of(Boolean.TRUE));

            ControlChest.time(plugin, s.player());
            ControlChest.weather(plugin, s.player());
            ArgumentCaptor<org.bukkit.inventory.InventoryHolder> holders = ArgumentCaptor.forClass(org.bukkit.inventory.InventoryHolder.class);
            verify(platform, atLeast(2)).createInventory(holders.capture(), anyInt(), nullable(net.kyori.adventure.text.Component.class));
            List<org.bukkit.inventory.InventoryHolder> all = holders.getAllValues();
            ControlChest time = (ControlChest) all.get(all.size() - 2), weather = (ControlChest) all.getLast();

            for (int slot : SkyChest.TIME_SLOTS) assertNotNull(time.names.get(slot), "time chest slot " + slot);
            for (String key : List.of("sky.minus-hours", "sky.plus-hours", "sky.skips", "sky.chest-percent", "sky.phantoms", "sky.all-time", "sky.all-daylength", "sky.sync",
                    "sky.moon.full", "sky.moon.new", "sky.day-moon"))
                assertTrue(time.names.containsValue(key), "time chest has " + key + ": " + time.names);
            for (int slot : SkyChest.WEATHER_SLOTS) {
                if (slot == 23) continue;   // "vanilla lengths" only with own lengths
                assertNotNull(weather.names.get(slot), "weather chest slot " + slot);
            }
            for (String key : List.of("sky.cycle", "sky.chest-lock", "sky.thunder", "durations.minus", "durations.plus", "sky.chest-length", "sky.strike-me", "sky.chest-flash",
                    "sky.chest-look", "sky.fire", "weather.clear", "weather.duration", "durations.weather-left"))
                assertTrue(weather.names.containsValue(key), "weather chest has " + key + ": " + weather.names);
            assertTrue(time.names.containsValue("time.day") && !time.names.containsValue("weather.clear"), "time and weather are two chests now");

            plugin.weatherLengths().set(s.world(), Sky.Kind.RAIN, new Sky.Range(1, 2));
            ControlChest.weather(plugin, s.player());
            verify(platform, atLeast(3)).createInventory(holders.capture(), anyInt(), nullable(net.kyori.adventure.text.Component.class));
            assertEquals("sky.lengths-vanilla", ((ControlChest) holders.getAllValues().getLast()).names.get(23));
        }
    }
}
