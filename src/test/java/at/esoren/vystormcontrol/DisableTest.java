package at.esoren.vystormcontrol;

import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.schedule.TaskGroup;
import java.nio.file.Path;
import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Disabling or reloading closes Control's chest menus: without their click listener the icons could be taken out. */
class DisableTest {
    @TempDir Path folder;

    @SuppressWarnings("unchecked")
    @Test void disablingClosesControlAndDifficultyChestMenus() throws Exception {
        JavaPlugin owner = mock(JavaPlugin.class);
        when(owner.getDataFolder()).thenReturn(folder.toFile());
        FullMode plugin = new FullMode(owner);
        API core = mock(API.class, RETURNS_DEEP_STUBS);
        plugin.core = core;
        Player player = mock(Player.class), elsewhere = mock(Player.class);
        InventoryView view = mock(InventoryView.class);
        Inventory inventory = mock(Inventory.class);
        when(player.getOpenInventory()).thenReturn(view);
        when(elsewhere.getOpenInventory()).thenReturn(view);
        when(core.compat().inventory().top(view)).thenReturn(inventory);
        var difficultyMenu = mock((Class<InventoryHolder>) Class.forName("at.esoren.vystormcontrol.difficulty.ChestMenus"));
        try (var bukkit = mockStatic(Bukkit.class); var tasks = mockStatic(TaskGroup.class)) {
            bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of(player, elsewhere));
            tasks.when(() -> TaskGroup.owns(player)).thenReturn(true);
            for (InventoryHolder holder : List.<InventoryHolder>of(mock(ControlChest.class), difficultyMenu, mock(org.bukkit.block.Chest.class))) {
                when(inventory.getHolder()).thenReturn(holder);
                plugin.onDisable();
            }
        }
        verify(player, times(2)).closeInventory();   // both Control menus, not a chest of the world
        verify(elsewhere, never()).closeInventory(); // Folia: a player of another region is not touched
    }
}
