package at.esoren.vystormcontrol;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.actions.ActionResult;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.schedule.TaskGroup;
import Vystorm.vystorm_core.schedule.internal.Dispatchers;
import Vystorm.vystorm_core.screen.ScreenSession;
import Vystorm.vystorm_core.screen.Screens;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import java.util.logging.Logger;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerTeleportEvent.TeleportCause;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

/**
 * Bot test 2026-12-15 on Folia: "Go to <player>" logged ok and nothing moved. Folia's teleport starts with a dismount,
 * and the admin's open screen menu holds him on its seat and refused it; the answer (false) was thrown away. The
 * teleport now reads the target's spot on his thread, closes the mover's screen first on the mover's thread and
 * answers with the server's result. Also: a picker's way back runs on the admin's thread, not Folia's global one.
 */
class FoliaMoveTest {
    final World world = mock(World.class);
    final Location spot = new Location(world, 3030, 100, -6);
    final FullMode plugin = mock(FullMode.class);
    final API core = mock(API.class, RETURNS_DEEP_STUBS);
    final TaskGroup tasks = mock(TaskGroup.class);
    final Screens screens = mock(Screens.class);
    final Player admin = mock(Player.class), target = mock(Player.class);
    final List<String> order = new ArrayList<>();

    @AfterEach
    void restore() { Dispatchers.useForTests(null, null); }

    @SuppressWarnings("unchecked")
    void folia(CompletableFuture<Boolean> serverAnswer) {
        Dispatchers.useForTests(null, true);
        org.bukkit.plugin.java.JavaPlugin owner = mock(org.bukkit.plugin.java.JavaPlugin.class);
        when(owner.getLogger()).thenReturn(Logger.getLogger("FoliaMoveTest"));
        when(plugin.owner()).thenReturn(owner);
        when(plugin.core()).thenReturn(core);
        when(plugin.tasks()).thenReturn(tasks);
        Lang lang = mock(Lang.class);
        when(lang.plain(any(org.bukkit.command.CommandSender.class), anyString(), any(Object[].class))).thenAnswer(i -> i.getArgument(1));
        when(plugin.lang()).thenReturn(lang);
        // the thread that owns the entity: here at once, with a note which entity's thread it was
        when(tasks.call(any(Entity.class), any(Supplier.class))).thenAnswer(i -> {
            order.add("thread of " + ((Entity) i.getArgument(0)).getName());
            return CompletableFuture.completedFuture(((Supplier<?>) i.getArgument(1)).get());
        });
        when(core.gui().screens().of(owner)).thenReturn(screens);
        when(screens.session(admin)).thenReturn(Optional.of(mock(ScreenSession.class)));
        doAnswer(i -> order.add("screen closed")).when(screens).close(admin);
        when(core.compat().platform().teleportAsync(eq(admin), any(Location.class), eq(TeleportCause.PLUGIN))).thenAnswer(i -> {
            order.add("teleport to " + ((Location) i.getArgument(1)).getBlockX());
            return serverAnswer;
        });
        when(admin.getName()).thenReturn("Admin");
        when(admin.isOnline()).thenReturn(true);
        when(target.getName()).thenReturn("Stranger");
        when(target.getLocation()).thenAnswer(i -> { order.add("spot read"); return spot; });
    }

    @Test
    void givenFoliaAndAnOpenScreen_whenAdminGoesToAPlayer_thenSpotIsReadOnHisThreadScreenClosesAndTheTeleportRuns() {
        folia(CompletableFuture.completedFuture(true));
        CompletableFuture<Boolean> moving = FullMode.teleport(plugin, admin, target, target::getLocation);
        assertTrue(moving.join());
        assertEquals(List.of("thread of Stranger", "spot read", "thread of Admin", "screen closed", "teleport to 3030"), order);
        ActionResult r = FullMode.moved(plugin, admin, moving, () -> ActionResult.ok("landed"));
        assertTrue(r.isOk());
        assertEquals("landed", r.message());
    }

    @Test
    void givenFolia_whenTheServerRefusesTheTeleport_thenTheActionSaysRefusedInsteadOfOk() {
        folia(CompletableFuture.completedFuture(false));
        ActionResult r = FullMode.moved(plugin, admin, FullMode.teleport(plugin, admin, target, target::getLocation), () -> ActionResult.ok("landed"));
        assertFalse(r.isOk());
        assertEquals("player.refused.teleport", r.message());
        assertFalse(FullMode.move(plugin, admin, spot), "the old boolean path reports the refusal too");
    }

    @Test
    void givenFoliaAndATeleportIntoAnotherRegion_whenItIsRefusedLater_thenTheAdminIsToldInChat() {
        CompletableFuture<Boolean> later = new CompletableFuture<>();
        folia(later);
        ActionResult r = FullMode.moved(plugin, admin, FullMode.teleport(plugin, admin, target, target::getLocation), () -> ActionResult.ok("landed"));
        assertTrue(r.isOk());
        assertEquals("action.done", r.message());
        verify(admin, never()).sendMessage(anyString());
        later.complete(false);
        verify(admin).sendMessage("player.refused.teleport");
    }

    @Test
    void givenFolia_whenThePlayerWhoseSpotItIsLeftFirst_thenTheAnswerIsFalse() {
        folia(CompletableFuture.completedFuture(true));
        when(tasks.call(eq(target), any())).thenReturn(CompletableFuture.failedFuture(new IllegalStateException("Entity removed")));
        assertFalse(FullMode.teleport(plugin, admin, target, target::getLocation).join());
        verify(core.compat().platform(), never()).teleportAsync(any(), any(), any());
    }

    @Test
    void givenPaper_whenMoved_thenTheSynchronousTeleportAnswersAtOnceWithoutTasksOrScreens() {
        Dispatchers.useForTests(null, false);
        when(target.getLocation()).thenReturn(spot);
        when(admin.teleport(spot)).thenReturn(true);
        assertTrue(FullMode.teleport(plugin, admin, target, target::getLocation).join());
        verify(admin).teleport(spot);
        verifyNoInteractions(tasks);
        verify(plugin, never()).core();
    }

    @Test
    void givenFolia_whenAPickerReturns_thenTheMenuReopensOnTheAdminsThread() {
        folia(CompletableFuture.completedFuture(true));
        List<String> reopened = new ArrayList<>();
        when(tasks.runFor(eq(admin), any(Runnable.class))).thenAnswer(i -> { order.add("thread of Admin"); ((Runnable) i.getArgument(1)).run(); return false; });
        FullMode.back(plugin, p -> reopened.add(p.getName())).go(admin, null);
        assertEquals(List.of("thread of Admin"), order);
        assertEquals(List.of("Admin"), reopened);
        InOrder inOrder = inOrder(tasks);
        inOrder.verify(tasks).runFor(eq(admin), any(Runnable.class));
    }
}
