package at.esoren.vystormcontrol;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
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
    /** Runs a file write off the server thread. */
    private final java.util.concurrent.Executor async;
    /** Writes a file atomically (temporary file, then moved over the old one). */
    private final Writer files;
    /** The newest copy of each player that is not on disk yet; a write takes it out. */
    private final java.util.Map<UUID, byte[]> pending = new java.util.concurrent.ConcurrentHashMap<>();

    /** How a copy reaches the disk: atomically, through Core's {@code data().files()}. */
    interface Writer { void write(Path file, byte[] bytes) throws IOException; }

    InventoryCopies(FullMode plugin, Path dir) {
        this(plugin, dir, work -> plugin.tasks().async(work), (file, bytes) -> plugin.core().data().files().write(file, bytes));
    }

    InventoryCopies(FullMode plugin, Path dir, java.util.concurrent.Executor async, Writer files) {
        this.plugin = plugin; this.dir = dir; this.async = async; this.files = files;
    }

    boolean saving() { return plugin.owner().getConfig().getBoolean(SWITCH, true); }

    /** The copy of an online player, now. */
    static Copy live(Player p) {
        PlayerInventory inv = p.getInventory();
        return new Copy(-1, inv.getStorageContents(), inv.getArmorContents(), inv.getItemInOffHand(), p.getEnderChest().getStorageContents());
    }

    /**
     * Saves the player's state to {@code inventories/<uuid>.yml}: the items are read and turned into text on the
     * calling (the player's) thread, the file is written off the server thread, atomically.
     */
    void save(Player p) {
        if (!saving()) return;
        try { queue(p.getUniqueId(), text(live(p), System.currentTimeMillis())); }
        catch (RuntimeException failure) { plugin.owner().getLogger().log(Level.WARNING, "Inventory copy of " + p.getName() + " not saved", failure); }
    }

    /** Saves the player's state at once on this thread (shutdown: no later task would run). */
    void saveNow(Player p) {
        if (!saving()) return;
        try {
            pending.remove(p.getUniqueId());
            synchronized (this) { files.write(file(p.getUniqueId()), text(live(p), System.currentTimeMillis()).getBytes(StandardCharsets.UTF_8)); }
        } catch (IOException | RuntimeException failure) { plugin.owner().getLogger().log(Level.WARNING, "Inventory copy of " + p.getName() + " not saved", failure); }
    }

    /** Remembers the text as the player's newest copy and writes it in the background. */
    void queue(UUID id, String text) {
        pending.put(id, text.getBytes(StandardCharsets.UTF_8));
        async.execute(() -> writePending(id));
    }

    /** Writes the newest copy of a player if it is still waiting; one write at a time, so an older copy never wins. */
    private synchronized void writePending(UUID id) {
        byte[] bytes = pending.remove(id);
        if (bytes == null) return;   // a later write already took the newest copy
        try { files.write(file(id), bytes); }
        catch (IOException | RuntimeException failure) { plugin.owner().getLogger().log(Level.WARNING, "Inventory copy " + id + " not saved", failure); }
    }

    /** Writes every waiting copy now (shutdown). */
    void flush() { for (UUID id : java.util.List.copyOf(pending.keySet())) writePending(id); }

    private Path file(UUID id) { return dir.resolve(id + ".yml"); }

    /** Whether there is a saved copy, without reading it. */
    boolean has(UUID id) { return pending.containsKey(id) || Files.isRegularFile(file(id)); }

    static String text(Copy copy, long now) {
        YamlConfiguration y = new YamlConfiguration();
        y.set("saved", now);
        y.set("storage", List.of(nonNull(copy.storage())));
        y.set("armor", List.of(nonNull(copy.armor())));
        y.set("offhand", copy.offhand() == null ? air() : copy.offhand());
        y.set("ender", List.of(nonNull(copy.ender())));
        return y.saveToString();
    }

    /** The saved copy, or null when there is none (or it cannot be read). */
    Copy load(UUID id) {
        flushOne(id);
        return read(dir, id, plugin.owner().getLogger());
    }

    /** A copy that is still waiting is written first, so the view never shows an older one. */
    private void flushOne(UUID id) { if (pending.containsKey(id)) writePending(id); }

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
