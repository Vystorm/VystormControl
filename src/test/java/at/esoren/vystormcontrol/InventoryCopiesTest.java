package at.esoren.vystormcontrol;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

final class InventoryCopiesTest {
    @Test
    void theHotbarIsTheFourthRowAndTheMainInventoryTheThreeAbove() {
        assertEquals(27, InventoryCopies.chestSlot(0));
        assertEquals(35, InventoryCopies.chestSlot(8));
        assertEquals(0, InventoryCopies.chestSlot(9));
        assertEquals(26, InventoryCopies.chestSlot(35));
        Set<Integer> used = new HashSet<>();
        for (int i = 0; i < 36; i++) assertTrue(used.add(InventoryCopies.chestSlot(i)), "slot " + i);
        // armour (36 to 39), off hand (40) and the bottom row stay free
        for (int s : used) assertTrue(s >= 0 && s < 36);
    }

    @Test
    void aPlayerWithoutACopyHasNone(@TempDir Path dir) {
        assertNull(InventoryCopies.read(dir, UUID.randomUUID(), null));
    }

    @Test
    void aBrokenFileCountsAsNoCopyInsteadOfFailing(@TempDir Path dir) throws Exception {
        UUID id = UUID.randomUUID();
        Files.writeString(dir.resolve(id + ".yml"), "saved: [unclosed\n  storage: {");
        assertNull(InventoryCopies.read(dir, id, null));
    }

    @Test
    void aCopyWithoutItemsReadsAsEmptySlots(@TempDir Path dir) throws Exception {
        UUID id = UUID.randomUUID();
        Files.writeString(dir.resolve(id + ".yml"), "saved: 1700000000000\nstorage: []\narmor: []\nender: []\n");
        InventoryCopies.Copy c = InventoryCopies.read(dir, id, null);
        assertNotNull(c);
        assertEquals(1700000000000L, c.saved());
        assertEquals(36, c.storage().length);
        assertEquals(4, c.armor().length);
        assertEquals(27, c.ender().length);
        assertNull(c.storage()[0]);
        assertNull(c.offhand());
    }

    @Test
    void aCopyOfAPlayerWhoLeftIsWrittenInTheBackgroundAndCountsAsSavedAtOnce(@TempDir Path dir) throws Exception {
        java.util.List<Runnable> background = new java.util.ArrayList<>();
        java.util.List<String> writes = new java.util.ArrayList<>();
        InventoryCopies copies = new InventoryCopies(null, dir, background::add, (file, bytes) -> {
            writes.add(file.getFileName().toString());
            Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFiles.write(file, bytes);
        });
        UUID id = UUID.randomUUID();
        copies.queue(id, "saved: 1700000000000\nstorage: []\narmor: []\nender: []\n");
        assertFalse(Files.exists(dir.resolve(id + ".yml")), "nothing is written on the player's thread");
        assertTrue(copies.has(id), "the player page offers the copy before it reaches the disk");
        background.forEach(Runnable::run);
        assertEquals(java.util.List.of(id + ".yml"), writes);
        assertEquals(1700000000000L, InventoryCopies.read(dir, id, null).saved());
        assertTrue(copies.has(id));
        assertFalse(copies.has(UUID.randomUUID()));
    }

    @Test
    void aPlayerWhoLeavesTwiceBeforeTheDiskCatchesUpKeepsTheNewerCopy(@TempDir Path dir) throws Exception {
        java.util.List<Runnable> background = new java.util.ArrayList<>();
        InventoryCopies copies = new InventoryCopies(null, dir, background::add, Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFiles::write);
        UUID id = UUID.randomUUID();
        copies.queue(id, "saved: 1\n");
        copies.queue(id, "saved: 2\n");
        background.get(1).run();   // the later task may run first
        background.get(0).run();
        assertEquals(2L, InventoryCopies.read(dir, id, null).saved());
    }

    @Test
    void waitingCopiesAreWrittenOnShutdown(@TempDir Path dir) throws Exception {
        InventoryCopies copies = new InventoryCopies(null, dir, work -> { }, Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFiles::write);
        UUID id = UUID.randomUUID();
        copies.queue(id, "saved: 3\n");
        copies.flush();
        assertEquals(3L, InventoryCopies.read(dir, id, null).saved());
    }
}
