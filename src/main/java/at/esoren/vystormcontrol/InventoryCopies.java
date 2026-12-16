package at.esoren.vystormcontrol;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.logging.Level;
import org.bukkit.Material;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

/**
 * Read-only views of a player's inventory and ender chest for admins. An online player's view is a copy taken when
 * it opens; for an offline player Control shows the copy it saved when the player left (switch
 * {@code inventory-copies}), because the server's own player files cannot be read through the Bukkit API on every
 * platform. Nothing in a view can be taken or changed: it is a {@link ControlChest}, whose clicks are cancelled.
 */
final class InventoryCopies {
    /** One saved state; {@code saved} is -1 for a copy of an online player taken just now. */
    record Copy(long saved, ItemStack[] storage, ItemStack[] armor, ItemStack offhand, ItemStack[] ender) {}

    static final String SWITCH = "inventory-copies";
    static final String NODE = "vystormcontrol.player.inventory";
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT).withZone(ZoneId.systemDefault());

    private final FullMode plugin;
    private final Path dir;

    InventoryCopies(FullMode plugin, Path dir) { this.plugin = plugin; this.dir = dir; }

    boolean saving() { return plugin.owner().getConfig().getBoolean(SWITCH, true); }

    /** The copy of an online player, now. */
    static Copy live(Player p) {
        PlayerInventory inv = p.getInventory();
        return new Copy(-1, inv.getStorageContents(), inv.getArmorContents(), inv.getItemInOffHand(), p.getEnderChest().getStorageContents());
    }

    /** Saves the player's state to {@code inventories/<uuid>.yml} (written to a temporary file, then moved over the old one). */
    void save(Player p) {
        if (!saving()) return;
        try { write(dir, p.getUniqueId(), live(p), System.currentTimeMillis()); }
        catch (IOException | RuntimeException failure) { plugin.owner().getLogger().log(Level.WARNING, "Inventory copy of " + p.getName() + " not saved", failure); }
    }

    static void write(Path dir, UUID id, Copy copy, long now) throws IOException {
        YamlConfiguration y = new YamlConfiguration();
        y.set("saved", now);
        y.set("storage", List.of(nonNull(copy.storage())));
        y.set("armor", List.of(nonNull(copy.armor())));
        y.set("offhand", copy.offhand() == null ? air() : copy.offhand());
        y.set("ender", List.of(nonNull(copy.ender())));
        Files.createDirectories(dir);
        Path target = dir.resolve(id + ".yml");
        Path tmp = dir.resolve(id + ".yml.tmp");
        Files.writeString(tmp, y.saveToString(), StandardCharsets.UTF_8);
        try { Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
        catch (AtomicMoveNotSupportedException noAtomic) { Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING); }
    }

    /** The saved copy, or null when there is none (or it cannot be read). */
    Copy load(UUID id) { return read(dir, id, plugin.owner().getLogger()); }

    static Copy read(Path dir, UUID id, java.util.logging.Logger log) {
        File f = dir.resolve(id + ".yml").toFile();
        if (!f.isFile()) return null;
        YamlConfiguration y = new YamlConfiguration();
        try { y.load(f); }
        catch (IOException | InvalidConfigurationException | RuntimeException failure) {
            if (log != null) log.log(Level.WARNING, "Inventory copy " + f.getName() + " cannot be read", failure);
            return null;
        }
        ItemStack off = y.getItemStack("offhand");
        return new Copy(y.getLong("saved", 0), items(y.getList("storage"), 36), items(y.getList("armor"), 4), off, items(y.getList("ender"), 27));
    }

    private static ItemStack[] items(List<?> list, int size) {
        ItemStack[] out = new ItemStack[size];
        if (list != null) for (int i = 0; i < Math.min(size, list.size()); i++) if (list.get(i) instanceof ItemStack s && s.getType() != Material.AIR) out[i] = s;
        return out;
    }

    private static ItemStack[] nonNull(ItemStack[] in) {
        ItemStack[] out = new ItemStack[in == null ? 0 : in.length];
        for (int i = 0; i < out.length; i++) out[i] = in[i] == null ? air() : in[i];
        return out;
    }

    private static ItemStack air() { return new ItemStack(Material.AIR); }

    /** Chest slot of each inventory slot: rows 1 to 3 the main inventory (9 to 35), row 4 the hotbar (0 to 8). */
    static int chestSlot(int storageSlot) { return storageSlot < 9 ? 27 + storageSlot : storageSlot - 9; }

    // ---- the view

    /** Opens the view; says why when there is nothing to show. */
    void open(Player viewer, UUID id, String name, boolean ender) {
        if (!viewer.hasPermission(NODE)) { plugin.lang().send(viewer, "no-permission"); return; }
        Player online = org.bukkit.Bukkit.getPlayer(id);
        Copy copy = online != null && online.isOnline() ? live(online) : load(id);
        if (copy == null) { plugin.lang().send(viewer, "player.inventory-none", "player", name); return; }
        ControlChest c = ControlChest.create(plugin, viewer, 6, ender ? "player.ender-title" : "player.inventory-title", "player", name);
        var inv = c.getInventory();
        if (ender) {
            for (int i = 0; i < Math.min(27, copy.ender().length); i++) inv.setItem(i, copy.ender()[i]);
        } else {
            for (int i = 0; i < Math.min(36, copy.storage().length); i++) inv.setItem(chestSlot(i), copy.storage()[i]);
            ItemStack[] armor = copy.armor();
            for (int i = 0; i < Math.min(4, armor.length); i++) inv.setItem(36 + i, armor[armor.length - 1 - i]); // helmet first
            inv.setItem(40, copy.offhand());
        }
        String state = copy.saved() < 0 ? c.t(viewer, "player.inventory-live") : c.t(viewer, "player.inventory-saved", "player", name, "time", WHEN.format(Instant.ofEpochMilli(copy.saved())));
        c.put(45, Material.PAPER, state, List.of(c.t(viewer, "player.inventory-readonly")), null);
        c.put(49, ender ? Material.CHEST : Material.ENDER_CHEST, c.t(viewer, ender ? "player.inventory-show-main" : "player.inventory-show-ender"), List.of(),
                (v, click) -> open(v, id, name, !ender));
        c.put(53, Material.ARROW, c.t(viewer, "chest.back"), List.of(), (v, click) -> { v.closeInventory(); plugin.playerMenu().open(v, id, name); });
        c.show(viewer);
    }
}
