package at.esoren.vystormcontrol.difficulty;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.io.IOException;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * The difficulty commands that change other players or the shared profiles: they need the admin permission, a review
 * that went stale while its dialog was open changes nothing, and a profile is deleted only when it is named twice.
 */
class CommandActionsTest {
    private final DifficultyPart part = mock(DifficultyPart.class, CALLS_REAL_METHODS);
    private final Vystorm.vystorm_core.API api = mock(Vystorm.vystorm_core.API.class, RETURNS_DEEP_STUBS);
    private final Player player = PanelsTest.player();

    CommandActionsTest() throws ReflectiveOperationException {
        var bundle = DifficultyPart.class.getDeclaredField("lang");
        bundle.setAccessible(true);
        bundle.set(part, mock(PartLang.class));
        part.worlds = new WorldSettings();
        part.profiles = mock(ProfileRegistry.class);
        part.store = mock(PlayerStore.class);
        part.core = api;
        doReturn(api).when(part).core();
        when(part.profiles.get("hard")).thenReturn(RulesTest.ALL.get("hard"));
        when(part.profiles.get("vanilla")).thenReturn(RulesTest.ALL.get("vanilla"));
        when(part.profiles.ids()).thenReturn(java.util.List.of("vanilla", "hard"));
    }

    private void withoutAdmin() { when(player.hasPermission(DifficultyPart.ADMIN)).thenReturn(false); }

    @Test void changingAnotherPlayerNeedsTheAdminPermission() {
        withoutAdmin();
        part.set(player, "hard", "Alex");
        part.keep(player, true, "Alex");
        part.info(player, "Alex");
        verify(part.lang(), times(3)).send(player, "no-permission");
        verify(part, never()).choose(any(), any(), any(), any(), anyBoolean());
        verify(part, never()).keepInventory(any(), any(), any(), anyBoolean(), anyBoolean());
        verifyNoInteractions(part.store);
    }

    @Test void profileAdminCommandsNeedTheAdminPermission() throws IOException {
        withoutAdmin();
        part.profileCreate(player, "nightmare", "hard");
        part.requestDelete(player, "hard", "hard", () -> { });
        assertFalse(part.saveWorld(player, "default", WorldSettings.World.VANILLA.withBase("hard")));
        verify(part.lang(), times(3)).send(player, "no-permission");
        verify(part.profiles, never()).save(any());
        verify(part.profiles, never()).delete(anyString());
        verify(part, never()).saveWorlds();
        assertFalse(part.worlds.explicit().containsKey("default"));
    }

    @Test void allowedListReviewIsDroppedWhenTheWorldChangedWhileItWasOpen() {
        var before = WorldSettings.World.VANILLA;
        var after = before.withAllowed(java.util.Set.of("hard"));
        part.worlds.put("default", before);
        doReturn(true).when(part).saveWorlds();
        doNothing().when(part).profilesChanged();
        Runnable back = mock(Runnable.class);
        part.confirmAllowed(player, "default", before, after, back);
        ArgumentCaptor<Runnable> yes = ArgumentCaptor.forClass(Runnable.class);
        verify(api.dialogs()).confirm(any(), eq(player), any(), any(), yes.capture(), eq(back), any());
        var meanwhile = before.withBase("hard"); // another admin changed the world in the meantime
        part.worlds.put("default", meanwhile);
        yes.getValue().run();
        verify(part.lang()).send(player, "changed-review");
        verify(part, never()).saveWorlds();
        assertEquals(meanwhile, part.settings("default"));
        verify(back).run();

        part.worlds.put("default", before);
        part.confirmAllowed(player, "default", before, after, back);
        verify(api.dialogs(), times(2)).confirm(any(), eq(player), any(), any(), yes.capture(), eq(back), any());
        yes.getValue().run();
        assertEquals(after, part.settings("default"));
    }

    @Test void consoleDeletesOnlyWithTheIdTypedAgainAndNeverVanilla() throws IOException {
        ConsoleCommandSender console = mock(ConsoleCommandSender.class);
        when(console.hasPermission(anyString())).thenReturn(true);
        when(part.profiles.delete("hard")).thenReturn(true);
        doNothing().when(part).profilesChanged();
        part.requestDelete(console, "hard", null, () -> { });
        part.requestDelete(console, "hard", "normal", () -> { });
        verify(part.profiles, never()).delete(anyString());
        verify(part.lang(), times(2)).send(console, "delete-command", "id", "hard");
        part.requestDelete(console, "vanilla", "vanilla", () -> { });
        verify(part.lang()).send(console, "profile-vanilla");
        verify(part.profiles, never()).delete("vanilla");
        part.requestDelete(console, "hard", "hard", () -> { });
        verify(part.profiles).delete("hard");
    }

    @Test void deleteConfirmedAfterAReloadReplacedTheProfileChangesNothing() throws IOException {
        Runnable back = mock(Runnable.class);
        part.requestDelete(player, "hard", null, back);
        ArgumentCaptor<Runnable> yes = ArgumentCaptor.forClass(Runnable.class);
        verify(api.dialogs()).confirm(any(), eq(player), any(), any(), yes.capture(), eq(back), any());
        when(part.profiles.get("hard")).thenReturn(RulesTest.ALL.get("hard").withId("hard", null)); // reloaded from disk
        yes.getValue().run();
        verify(part.profiles, never()).delete(anyString());
        verify(part.lang()).send(player, "changed-review");
    }

    @Test void badProfileValuesAreRefusedAndAFailedSaveSaysSo() throws IOException {
        part.profileSet(player, "hard", Setting.MOB_HEALTH.key, "lots");
        verify(part.lang()).send(player, "bad-number", "value", "lots");
        part.profileSet(player, "hard", "mobs.colour", "1");
        verify(part.lang()).send(player, "unknown-setting", "key", "mobs.colour");
        part.profileCreate(player, "hard", null);
        verify(part.lang()).send(player, "profile-exists", "id", "hard");
        part.profileCreate(player, "no spaces!", null);
        verify(part.lang()).send(player, "bad-id", "id", "no spaces!");
        verify(part.profiles, never()).save(any());

        doThrow(new IOException("disk full")).when(part.profiles).save(any());
        doReturn(java.util.logging.Logger.getAnonymousLogger()).when(part).getLogger();
        part.profileSet(player, "hard", Setting.MOB_HEALTH.key, "2");
        verify(part.lang()).send(player, "save-failed");
        verify(part, never()).profilesChanged();
    }
}
