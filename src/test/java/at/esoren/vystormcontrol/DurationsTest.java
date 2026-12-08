package at.esoren.vystormcontrol;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.actions.ActionResult;
import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.PanelTesting;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import com.google.gson.JsonObject;
import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

/**
 * Control 0.5.0 durations: the clock step math with its carried remainder, the night-skip decision, the duration clamps
 * of weather and effects, the driver itself on mocks (rule off, claim, fractional steps, sleeping skips the night, the
 * admin's clock stop, restore on stop) and every new page part rendered through Core's panel schema.
 */
class DurationsTest {
    @AfterEach
    void reset() { Look.force((Boolean) null); }

    // ---- clock math

    @Test
    void givenVanillaLength_whenAdvanced_thenOneTickPerTickAndNoCarry() {
        DayClock.Step s = DayClock.advance(100, 0, 10, 10);
        assertEquals(1, s.ticks());
        assertEquals(0, s.carry(), 1e-12);
        assertFalse(DayClock.custom(10, 10));
        assertTrue(DayClock.custom(20, 10));
    }

    @Test
    void givenTwentyMinuteDays_whenAdvancedForAWholeDayPart_thenExactlyHalfADayWithoutDrift() {
        long time = 0;
        double carry = 0;
        for (int i = 0; i < 20 * 1200; i++) {   // 20 real minutes of server ticks
            DayClock.Step s = DayClock.advance(time, carry, 20, 5);
            time += s.ticks();
            carry = s.carry();
            assertTrue(s.ticks() == 0 || s.ticks() == 1, "half speed: 0 or 1 tick at a time");
        }
        assertEquals(12_000, time, "a 20-minute day part ends exactly at sunset");
        for (int i = 0; i < 5 * 1200; i++) {   // 5 real minutes of night
            DayClock.Step s = DayClock.advance(time, carry, 20, 5);
            time += s.ticks();
            carry = s.carry();
        }
        assertEquals(24_000, time, "a 5-minute night ends exactly at the next morning");
    }

    @Test
    void givenOddLengths_whenAFullDayRuns_thenTheDayEndsWithinOneTick() {
        for (int[] l : new int[][]{{7, 13}, {1, 120}, {120, 1}, {3, 3}, {60, 30}}) {
            long time = 50_000;   // any day number
            double carry = 0;
            long serverTicks = (long) (l[0] + l[1]) * 1200;
            for (long i = 0; i < serverTicks; i++) {
                DayClock.Step s = DayClock.advance(time, carry, l[0], l[1]);
                time += s.ticks();
                carry = s.carry();
                assertTrue(carry >= 0 && carry < 1, "carry stays a fraction");
            }
            assertEquals(50_000 + 24_000, time + carry, 1.0001, l[0] + "+" + l[1] + " min is one day");
        }
    }

    @Test
    void givenATickThatCrossesSunset_whenAdvanced_thenItsRestRunsAtTheNightRate() {
        // day 1 min = 10 ticks per tick, night 120 min = 1/12 tick per tick; 11995 + 5 (day) then 0.5 tick of night rate
        DayClock.Step s = DayClock.advance(11_995, 0, 1, 120);
        assertEquals(5, s.ticks());
        assertEquals(0.5 / 12, s.carry(), 1e-9);
        DayClock.Step back = DayClock.advance(23_999, 0.5, 120, 1);   // night 10/tick: 0.5 to the morning in 0.05 tick, then 0.95 at 1/12
        assertEquals(1, back.ticks());
        assertEquals(0.95 / 12, back.carry(), 1e-9);
    }

    @Test
    void givenMinutes_whenClamped_thenOneToOneHundredTwenty() {
        assertEquals(1, DayClock.clampMinutes(0));
        assertEquals(120, DayClock.clampMinutes(500));
        assertFalse(DayClock.valid(0));
        assertTrue(DayClock.valid(120));
        assertEquals(35, DayClock.fullDayMinutes(30, 5));
        assertEquals(11, DurationPages.step(10, ClickType.LEFT));
        assertEquals(9, DurationPages.step(10, ClickType.RIGHT));
        assertEquals(20, DurationPages.step(10, ClickType.SHIFT_LEFT));
        assertEquals(1, DurationPages.step(5, ClickType.SHIFT_RIGHT), "never below 1 minute");
        assertEquals(120, DurationPages.step(115, ClickType.SHIFT_LEFT), "never above 120 minutes");
    }

    // ---- sleeping

    @Test
    void givenSleepers_whenDecided_thenLikeVanillasSleepStatus() {
        assertTrue(DayClock.skipNight(1, 1, true, 1, 100), "alone and deeply asleep");
        assertFalse(DayClock.skipNight(1, 1, true, 0, 100), "not asleep for 100 ticks yet");
        assertFalse(DayClock.skipNight(4, 1, true, 1, 100), "1 of 4 at 100 %");
        assertTrue(DayClock.skipNight(4, 1, true, 1, 25), "1 of 4 at 25 %");
        assertFalse(DayClock.skipNight(4, 1, true, 1, 26), "26 % of 4 needs 2");
        assertTrue(DayClock.skipNight(3, 2, true, 2, 50), "ceil(1.5) = 2");
        assertTrue(DayClock.skipNight(4, 1, true, 1, 0), "0 % still needs one sleeper");
        assertFalse(DayClock.skipNight(2, 2, false, 2, 100), "only ignored players never skip");
        assertFalse(DayClock.skipNight(1, 1, true, 1, 101), "above 100 % the night never passes");
        assertEquals(24_000, DayClock.morning(13_000));
        assertEquals(48_000, DayClock.morning(24_000 + 18_000));
        assertEquals(48_000, DayClock.morning(24_000), "at 0 it is the next morning, as vanilla");
    }

    // ---- weather and effects

    @Test
    void givenWeatherChanges_whenClamped_thenAtLeastOneSecondOrEnded() {
        assertEquals(300 * 20 + 1200, DayClock.weatherAfter(1200, 300));
        assertEquals(0, DayClock.weatherAfter(1200, -300), "shortened to 0 or less ends the weather");
        assertEquals(20, DayClock.weatherAfter(1205, -60), "5 ticks left is still at least one second");
        assertEquals(DayClock.MAX_SECONDS * 20, DayClock.weatherAfter(DayClock.MAX_SECONDS * 20, 1800));
        assertEquals(0, DayClock.weatherSetTo(0));
        assertEquals(20, DayClock.weatherSetTo(1));
        assertEquals(-1, DayClock.weatherSetTo(-5));
        assertEquals(DayClock.MAX_SECONDS * 20, DayClock.weatherSetTo(5_000_000));
    }

    @Test
    void givenEffectChanges_whenClamped_thenRemovedAtZeroAndInfiniteStays() {
        assertEquals(600 + 1200, DayClock.effectAfter(600, 60, false));
        assertEquals(0, DayClock.effectAfter(600, -60, false), "30 s minus a minute removes it");
        assertEquals(DayClock.INFINITE, DayClock.effectAfter(600, 0, true));
        assertEquals(1200, DayClock.effectAfter(-1, 60, false));
        assertNull(DayClock.effectAfter(-1, 0, true));
        assertEquals(DayClock.MAX_SECONDS * 20, DayClock.effectAfter(DayClock.MAX_SECONDS * 20 - 5, 300, false));
        assertArrayEquals(new int[]{60, 0}, DurationPages.effectClick(ClickType.RIGHT));
        assertArrayEquals(new int[]{0, 1}, DurationPages.effectClick(ClickType.DROP));
        assertNull(DurationPages.effectClick(ClickType.LEFT), "left click still removes");
        assertEquals("7:30", DayClock.clock(9000));
        assertEquals("1:00:05", DayClock.clock(72_100));
    }

    @Test
    void givenWeather_whenRemainingRead_thenTheRightCounter() {
        World w = mock(World.class);
        when(w.getClearWeatherDuration()).thenReturn(0);
        when(w.getWeatherDuration()).thenReturn(4000);
        when(w.getThunderDuration()).thenReturn(900);
        assertEquals("clear", DurationActions.weather(w));
        assertEquals(4000, DurationActions.remaining(w), "natural clear weather: the time until rain");
        when(w.getClearWeatherDuration()).thenReturn(1200);
        assertEquals(1200, DurationActions.remaining(w), "after /weather clear: its own counter");
        when(w.hasStorm()).thenReturn(true);
        assertEquals(4000, DurationActions.remaining(w));
        when(w.isThundering()).thenReturn(true);
        assertEquals("thunder", DurationActions.weather(w));
        assertEquals(900, DurationActions.remaining(w), "thunder ends with the earlier counter");
    }

    @Test
    void givenSavedEntries_whenParsed_thenBrokenAndVanillaOnesAreLeftOut() {
        DayLength.Setting s = DayLength.parse(Map.of("world", "w", "day", 20, "night", 5, "stopped", true));
        assertNotNull(s);
        assertEquals(20, s.day);
        assertTrue(s.stopped);
        assertNull(DayLength.parse(Map.of("world", "w", "day", 10, "night", 10)), "vanilla needs no entry");
        assertNull(DayLength.parse(Map.of("world", "w", "day", "x", "night", 5)));
        assertEquals(120, DayLength.parse(Map.of("day", 999, "night", 5)).day);
    }

    @Test
    void givenActionIds_whenMappedToTheCatalog_thenRecentFindsThem() {
        assertEquals("world-daylength", Catalog.ofAction(DurationActions.DAY_LENGTH).id());
        assertEquals("world-weather", Catalog.ofAction(DurationActions.WEATHER_TIME).id());
        assertEquals("player-effect", Catalog.ofAction(PlayerAction.EFFECT.id).id());
        assertEquals("world-daylength", Catalog.search("daylength", Catalog.ALL, e -> "", e -> "").getFirst().id());
        assertEquals("world-time", Catalog.search("/time", Catalog.ALL, e -> "", e -> "").getFirst().id(), "/time still finds the time page first");
    }

    // ---- the driver on mocks

    record Driver(FullMode plugin, DayLength dl, World w, Object[] advance, long[] time, List<Player> players, PluginManager pm) {}

    Driver driver(MockedStatic<Bukkit> bukkit) {
        FullMode plugin = mock(FullMode.class);
        when(plugin.owner()).thenReturn(mock(org.bukkit.plugin.java.JavaPlugin.class));
        Vystorm.vystorm_core.API core = mock(Vystorm.vystorm_core.API.class, RETURNS_DEEP_STUBS);
        when(plugin.core()).thenReturn(core);
        when(plugin.owner().getName()).thenReturn("VystormControl");
        when(plugin.owner().getDataFolder()).thenReturn(new File("build/tmp/day-length-test"));
        when(plugin.owner().getLogger()).thenReturn(java.util.logging.Logger.getLogger("test"));
        WorldsLink worlds = mock(WorldsLink.class);
        when(worlds.managed(anyString())).thenReturn(Map.of());
        when(plugin.worlds()).thenReturn(worlds);
        World w = mock(World.class);
        when(w.getName()).thenReturn("world");
        when(w.getEnvironment()).thenReturn(World.Environment.NORMAL);
        long[] time = {1000};
        when(w.getFullTime()).thenAnswer(i -> time[0]);
        doAnswer(i -> { time[0] = i.getArgument(0); return null; }).when(w).setFullTime(anyLong());
        List<Player> players = new java.util.ArrayList<>();
        when(w.getPlayers()).thenAnswer(i -> players);
        bukkit.when(() -> Bukkit.getWorld("world")).thenReturn(w);
        PluginManager pm = mock(PluginManager.class);
        bukkit.when(Bukkit::getPluginManager).thenReturn(pm);
        var gr = core.compat().gameRules();
        Object[] advance = {Boolean.TRUE};
        when(gr.value(any(), eq(DayLength.ADVANCE))).thenAnswer(i -> Optional.ofNullable(advance[0]));
        when(gr.value(any(), eq(DayLength.SLEEP_PERCENT))).thenReturn(Optional.of(100));
        when(gr.value(any(), eq(DayLength.WEATHER_CYCLE))).thenReturn(Optional.of(Boolean.TRUE));
        when(gr.set(any(), eq(DayLength.ADVANCE), any())).thenAnswer(i -> { advance[0] = i.getArgument(2); return null; });
        when(gr.claims().claims(anyString(), anyString())).thenReturn(List.of());
        return new Driver(plugin, new DayLength(plugin), w, advance, time, players, pm);
    }

    static void tick(DayLength dl, int n) throws Exception {
        var m = DayLength.class.getDeclaredMethod("tick");
        m.setAccessible(true);
        for (int i = 0; i < n; i++) m.invoke(dl);
    }

    @Test
    void givenACustomLength_whenTheDriverTicks_thenTheRuleIsOffAndTimeRunsAtTheChosenSpeed() throws Exception {
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            Driver d = driver(bukkit);
            d.dl().set(d.w(), 20, 10);
            assertEquals(Boolean.FALSE, d.advance()[0], "advance_time is off while the driver runs");
            verify(d.plugin().core().compat().gameRules().claims()).claim(d.plugin().owner(), "world", DayLength.ADVANCE, "day length");
            assertTrue(d.dl().custom(d.w()));
            assertTrue(d.dl().clockRuns(d.w()), "the clock ran before, so it runs on");
            tick(d.dl(), 400);
            assertEquals(1200, d.time()[0], "20-minute day: 200 ticks in 400 server ticks");
            d.dl().clock(d.w(), false);   // the admin stops the clock
            tick(d.dl(), 100);
            assertEquals(1200, d.time()[0], "stopped");
            assertFalse(d.dl().clockRuns(d.w()));
            d.advance()[0] = Boolean.TRUE;   // someone types /gamerule advance_time true
            tick(d.dl(), 21);
            assertEquals(Boolean.FALSE, d.advance()[0], "the rule goes back off");
            assertTrue(d.dl().clockRuns(d.w()), "and the clock runs at the chosen speed");
            d.dl().reset(d.w());
            assertEquals(Boolean.TRUE, d.advance()[0], "vanilla speed gives the rule back as the admin had it");
            verify(d.plugin().core().compat().gameRules().claims()).release(d.plugin().owner(), "world", DayLength.ADVANCE);
            assertFalse(d.dl().custom(d.w()));
        }
    }

    @Test
    void givenAStoppedClock_whenALengthIsSetAndThePluginStops_thenTheStopIsKept() throws Exception {
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            Driver d = driver(bukkit);
            d.advance()[0] = Boolean.FALSE;   // the admin had stopped the clock
            d.dl().set(d.w(), 5, 30);
            assertFalse(d.dl().clockRuns(d.w()));
            tick(d.dl(), 50);
            assertEquals(1000, d.time()[0], "a stopped clock stays stopped at the new speed");
            d.dl().enabled(false);
            assertEquals(Boolean.FALSE, d.advance()[0], "switch off: the rule is the admin's (stopped)");
            assertFalse(d.dl().custom(d.w()));
            d.dl().enabled(true);
            d.dl().clock(d.w(), true);
            tick(d.dl(), 10);
            assertEquals(1020, d.time()[0], "back on: 5-minute day = 2 ticks per tick");
            d.dl().stop();
            assertEquals(Boolean.TRUE, d.advance()[0], "plugin stop: the vanilla clock runs as the admin left it");
        }
    }

    Player sleeper(boolean sleeping, boolean deep, boolean ignored, GameMode mode) {
        Player p = mock(Player.class);
        when(p.isSleeping()).thenReturn(sleeping);
        when(p.getSleepTicks()).thenReturn(deep ? 100 : 40);
        when(p.isSleepingIgnored()).thenReturn(ignored);
        when(p.getGameMode()).thenReturn(mode);
        return p;
    }

    @Test
    void givenEnoughDeepSleepers_whenTheDriverTicks_thenTheNightIsSkippedSleepersWakeAndRainStops() throws Exception {
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            Driver d = driver(bukkit);
            d.time()[0] = 24_000 * 3 + 15_000;   // night of day 3
            when(d.w().hasStorm()).thenReturn(true);
            Player a = sleeper(true, false, false, GameMode.SURVIVAL), spectator = sleeper(false, false, false, GameMode.SPECTATOR);
            d.players().addAll(List.of(a, spectator));
            d.dl().set(d.w(), 10, 30);
            tick(d.dl(), 1);
            assertTrue(d.time()[0] < 24_000 * 4, "not asleep for 100 ticks yet: no skip");
            verify(a, never()).wakeup(anyBoolean());
            when(a.getSleepTicks()).thenReturn(100);
            tick(d.dl(), 1);
            assertEquals(24_000 * 4, d.time()[0], "the next morning, like vanilla");
            verify(a).wakeup(false);
            verify(d.pm()).callEvent(any(org.bukkit.event.world.TimeSkipEvent.class));
            verify(d.w()).setStorm(false);
        }
    }

    @Test
    void givenVanillaWakesTheSleepersFirst_whenTheBedLeaveEventComes_thenTheDriverSkipsTheNightOnce() throws Exception {
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            Driver d = driver(bukkit);
            d.time()[0] = 15_000;
            Player a = sleeper(true, true, false, GameMode.SURVIVAL);
            when(a.getWorld()).thenReturn(d.w());
            d.players().add(a);
            d.dl().set(d.w(), 10, 30);
            org.bukkit.event.player.PlayerBedLeaveEvent leave = mock(org.bukkit.event.player.PlayerBedLeaveEvent.class);
            when(leave.getPlayer()).thenReturn(a);
            d.dl().clock(d.w(), false);
            d.dl().woken(leave);   // a stopped clock: vanilla's behaviour (no skip)
            assertEquals(15_000, d.time()[0]);
            d.dl().clock(d.w(), true);
            d.dl().woken(leave);   // vanilla's wake-up: everyone is still in bed at the first event
            assertEquals(24_000, d.time()[0], "Purpur 26.3 path: the skip comes from the wake-up");
            verify(a, never()).wakeup(anyBoolean());   // vanilla wakes them itself
            d.dl().woken(leave);
            assertEquals(24_000, d.time()[0], "only once per tick");
        }
    }

    @Test
    void givenACancelledSkip_whenTheDriverTicks_thenNobodyWakesAndTheNightGoesOn() throws Exception {
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            Driver d = driver(bukkit);
            d.time()[0] = 15_000;
            doAnswer(i -> { ((org.bukkit.event.world.TimeSkipEvent) i.getArgument(0)).setCancelled(true); return null; }).when(d.pm()).callEvent(any());
            Player a = sleeper(true, true, false, GameMode.SURVIVAL);
            d.players().add(a);
            d.dl().set(d.w(), 10, 30);
            tick(d.dl(), 3);
            assertTrue(d.time()[0] < 15_010);
            verify(a, never()).wakeup(anyBoolean());
        }
    }

    @Test
    void givenAnotherClockOwner_whenTheDayLengthIsSet_thenRefusedButVanillaSpeedStillWorks() {
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            Driver d = driver(bukkit);
            FullMode plugin = d.plugin();
            var lang = mock(Vystorm.vystorm_core.lang.Lang.class);
            when(lang.plain(any(org.bukkit.command.CommandSender.class), anyString(), any(Object[].class))).thenAnswer(i -> i.getArgument(1));
            when(plugin.lang()).thenReturn(lang);
            when(plugin.dayLength()).thenReturn(d.dl());
            when(plugin.owner().getConfig()).thenReturn(new org.bukkit.configuration.file.YamlConfiguration());
            @SuppressWarnings("unchecked") var run = when(plugin.core().admin().actions().run(any(), any(), any(), anyBoolean(), any()));
            run.thenAnswer(i -> ((Supplier<ActionResult>) i.getArgument(4)).get());
            DurationActions actions = new DurationActions(plugin);
            Player admin = mock(Player.class);
            assertTrue(actions.dayLength(admin, d.w(), 20, 5).isOk());
            org.bukkit.plugin.Plugin insomnia = mock(org.bukkit.plugin.Plugin.class);
            when(insomnia.isEnabled()).thenReturn(true);
            when(insomnia.getConfig()).thenReturn(new org.bukkit.configuration.file.YamlConfiguration());
            when(d.pm().getPlugin(DayLength.INSOMNIA)).thenReturn(insomnia);
            assertEquals("Vystorm Insomnia", d.dl().owner(d.w()));
            ActionResult refused = actions.dayLength(admin, d.w(), 30, 5);
            assertFalse(refused.isOk());
            assertEquals("durations.owned", refused.message());
            assertTrue(actions.dayLength(admin, d.w(), 10, 10).isOk(), "back to vanilla speed is always allowed");
            assertFalse(d.dl().custom(d.w()));
            assertEquals(Boolean.TRUE, d.advance()[0]);
            when(d.w().getEnvironment()).thenReturn(World.Environment.NETHER);
            assertEquals("durations.no-cycle", actions.dayLength(admin, d.w(), 20, 5).message());
            when(d.pm().getPlugin(DayLength.INSOMNIA)).thenReturn(null);
            assertEquals("durations.bad-minutes", actions.dayLength(admin, mockWorld(), 0, 5).message());
        }
    }

    @Test void failedClockRestoresVanillaAndAnExplicitRetryDrivesAgain() throws Exception {
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            Driver d = driver(bukkit);
            d.dl().set(d.w(), 5, 10);
            doThrow(new IllegalStateException("clock unavailable")).when(d.w()).setFullTime(anyLong());
            tick(d.dl(), 1);
            assertFalse(d.dl().custom(d.w()));
            assertEquals(Boolean.TRUE, d.advance()[0]);
            d.dl().set(d.w(), 5, 10);
            assertTrue(d.dl().custom(d.w()));
            assertEquals(Boolean.FALSE, d.advance()[0]);
        }
    }

    @Test void refusedWritesKeepClockWeatherAndSyncSettings() throws Exception {
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            Driver d = driver(bukkit);
            d.dl().set(d.w(), 20, 10);
            TimeSync sync = new TimeSync(d.plugin());
            sync.source("old");
            WeatherLengths weather = new WeatherLengths(d.plugin());
            var old = new Sky.Range(10, 15);
            weather.set(d.w(), Sky.Kind.RAIN, old);
            var files = d.plugin().core().data().files();
            doThrow(new java.io.IOException("read only")).when(files).write(any(), any(byte[].class));
            assertThrows(java.io.UncheckedIOException.class, () -> d.dl().reset(d.w()));
            assertEquals(20, d.dl().setting(d.w()).day);
            assertEquals(Boolean.FALSE, d.advance()[0]);
            assertThrows(java.io.UncheckedIOException.class, () -> sync.source("new"));
            assertEquals("old", sync.source());
            assertThrows(java.io.UncheckedIOException.class, () -> weather.reset(d.w()));
            assertEquals(old, weather.ranges(d.w()).get(Sky.Kind.RAIN));
        }
    }

    static World mockWorld() {
        World w = mock(World.class);
        when(w.getName()).thenReturn("other");
        when(w.getEnvironment()).thenReturn(World.Environment.NORMAL);
        return w;
    }

    // ---- pages through Core's panel schema

    @Test
    void givenTimeAndWeatherPages_whenRenderedWithADayLength_thenCoreAcceptsThemInEveryLook() {
        for (var caps : PlayerMenuRenderTest.MODES) {
            Look.force(caps);
            try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
                WorldMenuRenderTest.Setup s = new WorldMenuRenderTest().setup(bukkit);
                when(s.world().getEnvironment()).thenReturn(World.Environment.NORMAL);
                DayLength dl = mock(DayLength.class);
                DayLength.Setting set = new DayLength.Setting();
                set.day = 45;   // not a quick choice: offered as an extra chip
                set.night = 5;
                when(dl.setting(any())).thenReturn(set);
                when(dl.enabled()).thenReturn(true);
                when(dl.custom(any())).thenReturn(true);
                when(dl.clockRuns(any())).thenReturn(true);
                when(s.plugin().dayLength()).thenReturn(dl);
                when(s.plugin().durations()).thenReturn(new DurationActions(s.plugin()));
                when(s.world().getWeatherDuration()).thenReturn(9000);
                ControlState.View v = s.state().of(s.player().getUniqueId());

                v.page = "time";
                JsonObject doc = render(s, "time " + caps);
                for (String id : List.of("daylength-day", "daylength-night", "daylength-day-minutes", "daylength-night-minutes", "daylength-vanilla", "clock"))
                    assertNotNull(PanelTesting.find(doc, id), id + " on the time page " + caps);
                JsonObject minutes = PanelTesting.find(doc, "daylength-day-minutes");
                assertEquals(1, minutes.get("min").getAsDouble());
                assertEquals(120, minutes.get("max").getAsDouble());

                when(dl.owner(any())).thenReturn("Vystorm Insomnia");
                doc = render(s, "time, owned " + caps);
                assertNull(PanelTesting.find(doc, "daylength-day"), "no controls while another plugin drives the clock");
                assertNotNull(PanelTesting.find(doc, "daylength-vanilla"), "but vanilla speed is offered");

                when(s.plugin().dayLength()).thenReturn(null);
                render(s, "time without the driver " + caps);

                v.page = "weather";
                doc = render(s, "weather " + caps);
                for (String id : List.of("weather-time-m1800", "weather-time-m300", "weather-time-p300", "weather-time-p1800", "weather-time-set"))
                    assertNotNull(PanelTesting.find(doc, id), id + " on the weather page " + caps);
            }
        }
    }

    static JsonObject render(WorldMenuRenderTest.Setup s, String what) {
        Panel panel = s.menu().render(WorldMenuRenderTest.ctx(s.player()));
        return assertDoesNotThrow(() -> PanelTesting.render("vystormcontrol:world", panel, s.player()), "Core's schema must accept " + what);
    }

    @Test
    void givenEffectRows_whenTheDurationButtonsAreRendered_thenCoreAcceptsThemAndInfiniteOnesAreOff() {
        for (var caps : PlayerMenuRenderTest.MODES) {
            Look.force(caps);
            Player p = mock(Player.class);
            Ui.Box finite = Ui.row().gap(6), infinite = Ui.row().gap(6);
            ItemForms.durationButtons(finite, WorldMenuRenderTest.ctx(p), "Infinite", 0, false, (d, inf) -> a -> Result.ok());
            ItemForms.durationButtons(infinite, WorldMenuRenderTest.ctx(p), "Infinite", 1, true, (d, inf) -> a -> Result.ok());
            Panel panel = Panel.page("Effects").children(Ui.section("fx").list().child(finite).child(infinite));
            JsonObject doc = assertDoesNotThrow(() -> PanelTesting.render("vystormcontrol:player", panel, p), "effect buttons " + caps);
            for (String id : List.of("fx-p60-0", "fx-p300-0", "fx-m60-0", "fx-inf-0", "fx-inf-1")) assertNotNull(PanelTesting.find(doc, id), id);
            assertFalse(PanelTesting.find(doc, "fx-p60-1").has("disabled") && PanelTesting.find(doc, "fx-p60-1").get("disabled").getAsBoolean(),
                    "a positive step replaces an infinite duration");
        }
    }
}
