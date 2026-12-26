package at.esoren.vystormcontrol;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

/**
 * The chest player page for spectators and players without the resource pack: clearing an inventory or killing a
 * player needs a second click on the same tile, a click on another danger tile does not count as that second click,
 * and staff never get kick or ban tiles for themselves or tiles they have no permission for.
 */
class PlayerChestTest {
    private final PlayerMenuRenderTest pages = new PlayerMenuRenderTest();
    private final java.util.function.Function<org.bukkit.Material, org.bukkit.inventory.ItemStack> originalItems = ControlChest.items;
    private final List<ControlChest> shown = new ArrayList<>();
    private final Inventory inventory = mock(Inventory.class);

    @BeforeEach void seams() {
        pages.registries();
        ControlChest.items = m -> mock(org.bukkit.inventory.ItemStack.class);
    }

    @AfterEach void reset() {
        pages.reset();
        ControlChest.items = originalItems;
    }

    private PlayerMenuRenderTest.Setup open(MockedStatic<Bukkit> bukkit) {
        PlayerMenuRenderTest.Setup s = pages.setup(bukkit, true, false);
        PlayerMenuRenderTest.runnerLikeCore(s.plugin().core());
        when(inventory.getSize()).thenReturn(54);
        when(s.plugin().core().compat().platform().createInventory(any(), anyInt(), nullable(net.kyori.adventure.text.Component.class))).thenAnswer(call -> {
            InventoryHolder holder = call.getArgument(0);
            shown.add((ControlChest) holder);
            when(inventory.getHolder()).thenReturn(holder);
            return inventory;
        });
        var view = s.state().of(s.viewer().getUniqueId());
        view.target = s.target().getUniqueId();
        view.targetName = "Alex";
        PlayerChest.player(s.plugin(), s.viewer());
        return s;
    }

    private void click(Player who, int slot) {
        InventoryClickEvent event = mock(InventoryClickEvent.class);
        when(event.getInventory()).thenReturn(inventory);
        when(event.getClickedInventory()).thenReturn(inventory);
        when(event.getWhoClicked()).thenReturn(who);
        when(event.getClick()).thenReturn(ClickType.LEFT);
        when(event.getRawSlot()).thenReturn(slot);
        new ControlChest.Clicks().click(event);
    }

    @Test void clearRunsOnlyOnTheSecondClickOfTheSameTile() {
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            var s = open(bukkit);
            assertTrue(shown.getLast().names.containsKey(23), "clear tile");
            click(s.viewer(), 23);
            verify(s.target().getInventory(), never()).clear();
            verify(s.viewer()).sendMessage("chest.click-again");
            click(s.viewer(), 23);
            verify(s.target().getInventory(), times(1)).clear();
            click(s.viewer(), 23); // a third click starts over
            verify(s.target().getInventory(), times(1)).clear();
        }
    }

    @Test void aClickOnAnotherDangerTileIsNoConfirmation() {
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            var s = open(bukkit);
            click(s.viewer(), 23); // arms clear
            click(s.viewer(), 24); // arms kill instead
            click(s.viewer(), 23); // arms clear again
            verify(s.target().getInventory(), never()).clear();
            verify(s.target(), never()).setHealth(anyDouble());
            click(s.viewer(), 23);
            verify(s.target().getInventory()).clear();
            verify(s.target(), never()).setHealth(anyDouble());
        }
    }

    @Test void noKickOrBanTileForYourselfAndNoTileWithoutPermission() {
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            var s = open(bukkit);
            assertTrue(shown.getLast().names.containsKey(29) && shown.getLast().names.containsKey(30), "kick and ban for another player");
            var view = s.state().of(s.viewer().getUniqueId());
            view.target = s.viewer().getUniqueId();
            view.targetName = "Admin1";
            bukkit.when(() -> Bukkit.getPlayer(s.viewer().getUniqueId())).thenReturn(s.viewer());
            bukkit.when(() -> Bukkit.getOfflinePlayer(s.viewer().getUniqueId())).thenReturn(s.viewer());
            when(s.viewer().isOnline()).thenReturn(true);
            var sameItems = s.target().getInventory();
            when(s.viewer().getInventory()).thenReturn(sameItems);
            PlayerChest.player(s.plugin(), s.viewer());
            assertFalse(shown.getLast().names.containsKey(29), "no kick tile for yourself");
            assertFalse(shown.getLast().names.containsKey(30), "no ban tile for yourself");

            view.target = s.target().getUniqueId();
            when(s.plugin().core().admin().actions().missing(any(), eq(PlayerAction.CLEAR.nodes))).thenReturn(PlayerAction.CLEAR.nodes.getFirst());
            PlayerChest.player(s.plugin(), s.viewer());
            assertFalse(shown.getLast().names.containsKey(23), "hidden without the clear permission");
            assertTrue(shown.getLast().names.containsKey(24), "kill stays");
        }
    }
}
