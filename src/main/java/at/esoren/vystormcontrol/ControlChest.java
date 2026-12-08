package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.actions.ActionLogEntry;
import Vystorm.vystorm_core.actions.ActionResult;
import Vystorm.vystorm_core.compat.gamerule.GameRuleInfo;
import Vystorm.vystorm_core.compat.gamerule.GameRuleKind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiConsumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

/**
 * The chest version of the World menu, for spectators (a screen cannot open for them), players without the resource
 * pack and servers with screens off. Game rules share the screen’s per-world batch. Each applied rule uses {@link WorldActions}.
 */
final class ControlChest implements InventoryHolder {
    static final class Clicks implements Listener {
        @EventHandler public void click(InventoryClickEvent event) {
            if (!(event.getInventory().getHolder() instanceof ControlChest menu)) return;
            event.setCancelled(true);
            if (!(event.getWhoClicked() instanceof Player p) || event.getClickedInventory() != event.getInventory()) return;
            BiConsumer<Player, ClickType> action = menu.actions.get(event.getRawSlot());
            if (action != null) action.accept(p, event.getClick());
        }

        @EventHandler public void drag(InventoryDragEvent event) {
            if (event.getInventory().getHolder() instanceof ControlChest) event.setCancelled(true);
        }
    }

    private final FullMode plugin;
    private final Map<Integer, BiConsumer<Player, ClickType>> actions = new HashMap<>();
    /** Slot -> tile name as drawn (the chest tests check that every control has its tile). */
    final Map<Integer, String> names = new HashMap<>();
    /** Test seam: the tile item (a real ItemStack needs the server registries). */
    static java.util.function.Function<Material, ItemStack> items = ItemStack::new;
    private Inventory inventory;

    private ControlChest(FullMode plugin) { this.plugin = plugin; }

    @Override public Inventory getInventory() { return inventory; }

    static ControlChest create(FullMode plugin, Player p, int rows, String titleKey, Object... placeholders) {
        ControlChest c = new ControlChest(plugin);
        c.inventory = plugin.core().compat().platform().createInventory(c, rows * 9, plugin.lang().component(p, titleKey, placeholders));
        return c;
    }

    void put(int slot, Material material, String name, List<String> lore, BiConsumer<Player, ClickType> action) {
        var platform = plugin.core().compat().platform();
        ItemStack item = items.apply(material);
        platform.editMeta(item, meta -> {
            platform.displayName(meta, Component.text(LogLines.clean(name)).decoration(TextDecoration.ITALIC, false));
            List<Component> l = new ArrayList<>();
            for (String s : lore) l.add(Component.text(LogLines.clean(s), NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false));
            platform.lore(meta, l);
        });
        inventory.setItem(slot, item);
        names.put(slot, name);
        if (action != null) actions.put(slot, action);
    }

    String t(Player p, String key, Object... args) { return plugin.lang().plain(p, key, args); }

    void after(Player p, ActionResult r, Runnable reopen) {
        if (!r.isOk()) p.sendMessage(LogLines.clean(r.message().isEmpty() ? t(p, "result." + r.code()) : r.message()));
        reopen.run();
    }

    private World world(Player p) { return plugin.menu().world(p, plugin.state().of(p.getUniqueId())); }

    private void back(Player p) { put(inventory.getSize() - 9, Material.ARROW, t(p, "chest.back"), List.of(), (v, c) -> home(plugin, v)); }

    // ---- home

    static void home(FullMode plugin, Player p) {
        if (!plugin.mayWorld(p)) { plugin.lang().send(p, "no-permission"); return; }
        ControlChest c = create(plugin, p, 3, "chest.title", "world", "");
        World w = c.world(p);
        c.inventory = plugin.core().compat().platform().createInventory(c, 27, plugin.lang().component(p, "chest.title", "world", w.getName()));
        List<World> worlds = Bukkit.getWorlds();
        c.put(4, Material.GRASS_BLOCK, c.t(p, "chest.world", "world", w.getName()), List.of(c.t(p, "chest.world-hint")), (v, click) -> {
            int i = worlds.indexOf(w);
            plugin.state().of(v.getUniqueId()).world = worlds.get((i + 1) % worlds.size()).getName();
            home(plugin, v);
        });
        Material[] icons = {Material.COMMAND_BLOCK, Material.CLOCK, Material.WATER_BUCKET, Material.ZOMBIE_HEAD, Material.IRON_BARS, Material.RED_BED, Material.COMPASS, Material.TNT, Material.BOOK};
        int slot = 9;   // nine pages since 0.5.0: 9..17, the home arrow keeps 18
        for (int i = 0; i < Section.WORLD.size(); i++) {
            Section s = Section.WORLD.get(i);
            String missing = plugin.core().admin().actions().missing(p, s.nodes());
            if (missing != null && plugin.hideDenied()) continue;
            List<String> lore = missing == null ? List.of() : List.of(c.t(p, "menu.denied", "node", missing));
            c.put(slot++, icons[i], c.t(p, "tab." + s.key()), lore, missing != null ? null : (v, click) -> c.open(v, s));
        }
        c.put(18, Material.ARROW, c.t(p, "chest.home"), List.of(), (v, click) -> PlayerChest.home(plugin, v));
        p.openInventory(c.inventory);
    }

    /** Shows the chest to the player. */
    void show(Player p) { p.openInventory(inventory); }

    int size() { return inventory.getSize(); }

    private void open(Player p, Section s) {
        switch (s) {
            case RULES -> rules(plugin, p, 0);
            case TIME -> time(plugin, p);
            case WEATHER -> weather(plugin, p);
            case DIFFICULTY -> difficulty(plugin, p);
            case BORDER -> border(plugin, p);
            case SPAWN -> spawn(plugin, p);
            case LOCATE -> EntryChest.locate(plugin, p, 0);
            case ENTITIES -> EntryChest.entities(plugin, p);
            case LOG -> log(plugin, p);
        }
    }

    private boolean managedTile(Player p, World w, WorldsLink.Aspect a, int slot) {
        String v = plugin.worlds().managed(w.getName()).get(a);
        if (v == null) return false;
        put(slot, Material.FILLED_MAP, t(p, "managed.title"), List.of(t(p, "managed.text", "world", w.getName(), "value", v), t(p, "managed.open")),
                (viewer, c) -> { viewer.closeInventory(); plugin.worlds().open(plugin, viewer, w.getName()); });
        return true;
    }

    // ---- rules: 45 per page with per-world review and numeric input

    static void rules(FullMode plugin, Player p, int page) {
        ControlChest c = create(plugin, p, 6, "chest.rules", "page", page + 1);
        World w = c.world(p);
        var gr = plugin.core().compat().gameRules();
        List<GameRuleInfo> all = gr.rules(w);
        int pages = Math.max(1, (all.size() + 44) / 45), pg = Math.clamp(page, 0, pages - 1);
        List<GameRuleInfo> shown = all.subList(pg * 45, Math.min(all.size(), pg * 45 + 45));
        ControlState.View view = plugin.state().of(p.getUniqueId());
        var pending = view.pending(w.getName());
        for (int i = 0; i < shown.size(); i++) {
            GameRuleInfo r = shown.get(i);
            boolean bool = r.kind() == GameRuleKind.BOOLEAN;
            Material m = bool ? (Boolean.TRUE.equals(r.value()) ? Material.LIME_DYE : Material.GRAY_DYE) : Material.PAPER;
            List<String> lore = new ArrayList<>();
            lore.add(r.vanillaId() + (r.legacyName() != null && !r.legacyName().equals(r.vanillaId()) ? " (1.20.6: " + r.legacyName() + ")" : ""));
            lore.add(c.t(p, "detail.now") + ": " + plugin.actions().show(p, r.value()) + "   " + c.t(p, "detail.default") + ": " + plugin.actions().show(p, r.defaultValue()));
            lore.add(gr.description(p, r.id()));
            lore.add(c.t(p, bool ? "chest.rule-toggle" : "chest.rule-number"));
            if (pending.containsKey(r.id())) lore.add("→ " + plugin.actions().show(p, pending.get(r.id())));
            c.put(i, m, gr.label(p, r.id()), lore, (v, click) -> {
                Object now = gr.value(w, r.id()).orElse(r.value());
                Object staged = pending.getOrDefault(r.id(), now);
                Runnable reopen = () -> rules(plugin, v, pg);
                if (bool) {
                    view.stage(w.getName(), r.id(), now, !Boolean.TRUE.equals(staged));
                    reopen.run();
                } else plugin.core().dialogs().prompt(plugin.owner(), v, gr.label(v, r.id()), r.min() + " … " + r.max(),
                        String.valueOf(staged), typed -> {
                            try {
                                int value = Integer.parseInt(typed == null ? "" : typed.trim());
                                if (value < r.min() || value > r.max()) throw new NumberFormatException();
                                view.stage(w.getName(), r.id(), gr.value(w, r.id()).orElse(now), value);
                            } catch (NumberFormatException invalid) { v.sendMessage(r.min() + " … " + r.max()); }
                            reopen.run();
                        }, reopen, Player::isOnline);
            });
        }
        if (!pending.isEmpty()) {
            var snapshot = java.util.Map.copyOf(pending);
            List<String> review = pending.entrySet().stream().map(e -> e.getKey() + " = " + e.getValue()).toList();
            c.put(47, Material.BARRIER, c.t(p, "footer.discard"), review, (v, click) -> { pending.clear(); rules(plugin, v, pg); });
            c.put(51, Material.LIME_DYE, c.t(p, "footer.apply", "count", pending.size()), review, (v, click) -> {
                Runnable back = () -> rules(plugin, v, pg);
                plugin.core().dialogs().confirm(plugin.owner(), v, plugin.lang().ref("footer.confirm-title"),
                        c.t(v, "footer.confirm-text", "world", w.getName(), "changes", String.join(", ", review)), () -> {
                            if (snapshot.equals(pending)) v.sendMessage(LogLines.clean(plugin.menu().applyPending(v, w)));
                            back.run();
                        }, back, Player::isOnline);
            });
        }
        c.back(p);
        if (pg > 0) c.put(48, Material.ARROW, c.t(p, "chest.previous"), List.of(), (v, click) -> rules(plugin, v, pg - 1));
        if (pg < pages - 1) c.put(50, Material.ARROW, c.t(p, "chest.next"), List.of(), (v, click) -> rules(plugin, v, pg + 1));
        c.put(53, Material.BOOK, c.t(p, "chest.vanilla"), List.of(c.t(p, "rules.vanilla-note")), null);
        p.openInventory(c.inventory);
    }

    // ---- time and weather

    /** The Time chest (6 rows since 0.5.0): time tiles, day length, clock, hours, day, moon, sleep, all worlds. */
    static void time(FullMode plugin, Player p) {
        ControlChest c = create(plugin, p, 6, "chest.time", "world", "");
        World w = c.world(p);
        boolean time = plugin.core().admin().actions().missing(p, Section.TIME.nodes()) == null;
        if (time && !c.managedTile(p, w, WorldsLink.Aspect.TIME, 4)) {
            int slot = 2;
            for (String k : List.of("day", "noon", "sunset", "night", "midnight"))
                c.put(slot++, Material.CLOCK, c.t(p, "time." + k), List.of(Long.toString(WorldMenu.TIMES.get(k))),
                        (v, click) -> c.after(v, plugin.actions().time(v, w, WorldMenu.TIMES.get(k)), () -> time(plugin, v)));
            boolean runs = plugin.dayLength() != null ? plugin.dayLength().clockRuns(w) : Boolean.TRUE.equals(plugin.core().compat().gameRules().value(w, "advance_time").orElse(true));
            c.put(13, runs ? Material.LIME_DYE : Material.GRAY_DYE, c.t(p, "time.clock"), List.of(c.t(p, "time.clock-desc")),
                    (v, click) -> c.after(v, plugin.actions().clock(v, w, !runs), () -> time(plugin, v)));
            SkyChest.time(plugin, c, p, w, () -> time(plugin, p));   // hours, day, moon, sleep, all worlds (0.5.0)
        }
        DurationPages.chest(plugin, c, p, w, time, false, () -> time(plugin, p));   // day length (0.5.0)
        c.back(p);
        p.openInventory(c.inventory);
    }

    /** The Weather chest (own chest since 0.5.0): weather tiles, cycle, lock, thunder, lengths, remaining time, lightning. */
    static void weather(FullMode plugin, Player p) {
        ControlChest c = create(plugin, p, 6, "chest.weather", "world", "");
        World w = c.world(p);
        boolean weather = plugin.core().admin().actions().missing(p, Section.WEATHER.nodes()) == null;
        if (weather && !c.managedTile(p, w, WorldsLink.Aspect.WEATHER, 4)) {
            int secs = plugin.state().of(p.getUniqueId()).weatherSeconds;
            Material[] icons = {Material.SUNFLOWER, Material.WATER_BUCKET, Material.TRIDENT};
            for (int i = 0; i < 3; i++) {
                String k = WorldActions.WEATHERS.get(i);
                c.put(1 + i, icons[i], c.t(p, "weather." + k), List.of(c.t(p, "weather.minutes", "minutes", secs / 60)),
                        (v, click) -> c.after(v, plugin.actions().weather(v, w, k, secs), () -> weather(plugin, v)));
            }
            c.put(4, Material.COMPASS, c.t(p, "weather.duration"), List.of(c.t(p, "weather.minutes", "minutes", secs / 60)), (v, click) -> {
                var view = plugin.state().of(v.getUniqueId());
                int i = WorldMenu.DURATIONS.indexOf(view.weatherSeconds);
                view.weatherSeconds = WorldMenu.DURATIONS.get((i + 1) % WorldMenu.DURATIONS.size());
                weather(plugin, v);
            });
            SkyChest.weather(plugin, c, p, w, () -> weather(plugin, p));   // cycle, lock, thunder, lengths, lightning (0.5.0)
        }
        DurationPages.chest(plugin, c, p, w, false, weather, () -> weather(plugin, p));   // remaining weather (0.5.0)
        c.back(p);
        p.openInventory(c.inventory);
    }

    // ---- difficulty

    static void difficulty(FullMode plugin, Player p) {
        ControlChest c = create(plugin, p, 3, "chest.difficulty", "world", "");
        World w = c.world(p);
        if (!c.managedTile(p, w, WorldsLink.Aspect.DIFFICULTY, 4)) {
            int slot = 2;
            for (Difficulty d : Difficulty.values()) {
                String k = d.name().toLowerCase(Locale.ROOT);
                c.put(slot, w.getDifficulty() == d ? Material.LIME_DYE : Material.GRAY_DYE, c.t(p, "vanilla-difficulty." + k), List.of(c.t(p, "vanilla-difficulty.command-note")),
                        (v, click) -> c.after(v, plugin.actions().difficulty(v, w, d), () -> difficulty(plugin, v)));
                slot += 2;
            }
        }
        var part = plugin.difficulty();
        if (part != null && part.switchedOn()) {
            List<String> lore = new ArrayList<>(List.of(c.t(p, "chest.per-player-lore")));
            for (String[] r : PerPlayer.rows(plugin, p)) lore.add(r[0] + ": " + r[1]);
            if (PerPlayer.admin(p)) c.put(24, Material.COMPARATOR, c.t(p, "vanilla-difficulty.open-admin"), List.of(),
                    (v, click) -> part.openAdminPage(v, w.getName()));
            c.put(22, Material.IRON_SWORD, c.t(p, "chest.per-player"), lore, (v, click) -> { v.closeInventory(); part.openPage(v); });
        }
        c.back(p);
        p.openInventory(c.inventory);
    }

    // ---- border: size halves/doubles; shrinking with players outside asks for a second click

    static void border(FullMode plugin, Player p) {
        ControlChest c = create(plugin, p, 3, "chest.border", "world", "");
        World w = c.world(p);
        if (!c.managedTile(p, w, WorldsLink.Aspect.BORDER, 4)) {
            var b = w.getWorldBorder();
            double size = Math.round(b.getSize());
            c.put(4, Material.IRON_BARS, c.t(p, "border.size") + ": " + WorldActions.fmt(size), List.of(c.t(p, "chest.border-hint")), null);
            for (double factor : new double[]{0.5, 2}) {
                double next = Math.clamp(Math.round(size * factor), 1, WorldActions.MAX_BORDER);
                var preview = plugin.actions().borderSizePreview(p, w, next, 0);
                int slot = factor < 1 ? 3 : 5;
                c.put(slot, factor < 1 ? Material.RED_DYE : Material.LIME_DYE, WorldActions.fmt(next), List.of(preview.text()), (v, click) -> {
                    // dangerous: a second click on the same tile within 10 s confirms (the token lives on the server)
                    String token = "border-size:" + w.getName() + ":" + next;
                    ActionResult r = plugin.actions().borderSize(v, w, next, 0, false);
                    if (r.code().equals(ActionResult.NEEDS_CONFIRM)) {
                        if (plugin.state().of(v.getUniqueId()).confirm(token, System.currentTimeMillis())) r = plugin.actions().borderSize(v, w, next, 0, true);
                        else { v.sendMessage(LogLines.clean(c.t(v, "chest.click-confirm", "text", preview.text()))); r = ActionResult.ok(""); }
                    }
                    c.after(v, r, () -> border(plugin, v));
                });
            }
            c.put(13, Material.COMPASS, c.t(p, "border.center-here"), List.of(), (v, click) -> {
                Location l = v.getLocation();
                if (!w.equals(l.getWorld())) { v.sendMessage(c.t(v, "spawn.other-world")); return; }
                double x = l.getBlockX() + 0.5, z = l.getBlockZ() + 0.5;
                ActionResult r = plugin.actions().borderCenter(v, w, x, z, false);
                if (r.code().equals(ActionResult.NEEDS_CONFIRM)) {
                    if (plugin.state().of(v.getUniqueId()).confirm("border-center:" + w.getName() + ":" + x + ":" + z, System.currentTimeMillis()))
                        r = plugin.actions().borderCenter(v, w, x, z, true);
                    else { v.sendMessage(LogLines.clean(c.t(v, "chest.click-confirm", "text", c.t(v, "border.center-here")))); r = ActionResult.ok(""); }
                }
                c.after(v, r, () -> border(plugin, v));
            });
        }
        c.back(p);
        p.openInventory(c.inventory);
    }

    // ---- spawn and default game mode

    static void spawn(FullMode plugin, Player p) {
        ControlChest c = create(plugin, p, 3, "chest.spawn", "world", "");
        World w = c.world(p);
        if (plugin.portalsSpawn()) c.put(0, Material.END_PORTAL_FRAME, c.t(p, "spawn.portals-title"), List.of(c.t(p, "spawn.portals")), null);
        if (!c.managedTile(p, w, WorldsLink.Aspect.SPAWN, 4))
            c.put(4, Material.RED_BED, c.t(p, "spawn.here"), List.of(), (v, click) -> c.after(v, plugin.actions().spawn(v, w, v.getLocation()), () -> spawn(plugin, v)));
        if (plugin.core().admin().actions().missing(p, Section.DEFAULT_GAME_MODE) == null) {
            int slot = 11;
            for (GameMode m : List.of(GameMode.SURVIVAL, GameMode.CREATIVE, GameMode.ADVENTURE, GameMode.SPECTATOR)) {
                c.put(slot, Bukkit.getDefaultGameMode() == m ? Material.LIME_DYE : Material.GRAY_DYE, c.t(p, "spawn.default-mode") + ": " + c.t(p, "mode." + m.name().toLowerCase(Locale.ROOT)),
                        List.of(), (v, click) -> c.after(v, plugin.actions().defaultGameMode(v, m), () -> spawn(plugin, v)));
                slot += 2;
            }
        }
        c.back(p);
        p.openInventory(c.inventory);
    }

    // ---- log

    static void log(FullMode plugin, Player p) {
        ControlChest c = create(plugin, p, 3, "chest.log", "world", "");
        List<ActionLogEntry> recent = plugin.core().admin().actions().log(plugin.owner()).recent(18);
        for (int i = 0; i < recent.size(); i++) {
            ActionLogEntry e = recent.get(i);
            c.put(i, e.result().equals("ok") ? Material.PAPER : Material.RED_DYE, LogLines.when(e) + " " + e.actorName(), List.of(LogLines.what(e), e.result()), null);
        }
        c.back(p);
        p.openInventory(c.inventory);
    }
}
