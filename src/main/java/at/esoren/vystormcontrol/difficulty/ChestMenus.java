package at.esoren.vystormcontrol.difficulty;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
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
 * The chest menus: the fallback of every panel for players who get neither a screen nor the client mod's panel. Every
 * button runs the same code as the commands, so permissions and the switching rules are checked there.
 */
final class ChestMenus implements InventoryHolder {
    /** Clicks in own menus (an ordinary listener: own menus, not a shared event). */
    static final class Clicks implements Listener {
        @EventHandler public void click(InventoryClickEvent event) {
            if (!(event.getInventory().getHolder() instanceof ChestMenus menu)) return;
            event.setCancelled(true);
            if (!(event.getWhoClicked() instanceof Player p) || event.getClickedInventory() != event.getInventory()) return;
            BiConsumer<Player, ClickType> action = menu.actions.get(event.getRawSlot());
            if (action != null) action.accept(p, event.getClick());
        }

        @EventHandler public void drag(InventoryDragEvent event) {
            if (event.getInventory().getHolder() instanceof ChestMenus) event.setCancelled(true);
        }
    }

    final String page;
    private final Map<Integer, BiConsumer<Player, ClickType>> actions = new HashMap<>();
    private Inventory inventory;

    private ChestMenus(String page) { this.page = page; }

    @Override public Inventory getInventory() { return inventory; }

    private static ChestMenus open(DifficultyPart plugin, Player player, int rows, String page, String titleKey, Object... placeholders) {
        ChestMenus menu = new ChestMenus(page);
        menu.inventory = plugin.core().compat().platform().createInventory(menu, rows * 9, plugin.lang().component(player, titleKey, placeholders));
        return menu;
    }

    private void put(DifficultyPart plugin, int slot, Material material, Component name, List<Component> lore, boolean glint, BiConsumer<Player, ClickType> action) {
        var platform = plugin.core().compat().platform();
        ItemStack item = new ItemStack(material);
        platform.editMeta(item, meta -> {
            platform.displayName(meta, name.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
            platform.lore(meta, lore.stream().map(l -> l.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE)).toList());
            if (glint) meta.setEnchantmentGlintOverride(true);
        });
        inventory.setItem(slot, item);
        if (action != null) actions.put(slot, action);
    }

    private static List<Component> texts(List<String> lines) {
        List<Component> out = new ArrayList<>();
        for (String l : lines) out.add(Component.text(l));
        return out;
    }

    static Material material(Profile p) {
        Material m = Material.matchMaterial(p.icon);
        return m == null || !m.isItem() ? Material.PAPER : m;
    }

    // ---- player page: one item per profile, keep inventory, what applies now

    static void player(DifficultyPart plugin, Player p) { player(plugin, p, 0); }

    static void player(DifficultyPart plugin, Player p, int requested) {
        if (!p.hasPermission(DifficultyPart.USE)) { plugin.lang().send(p, "no-permission"); return; }
        var lang = plugin.lang();
        ChestMenus menu = open(plugin, p, 4, "player", "menu.title");
        Resolver.Effective e = plugin.effective(p);
        Profile current = plugin.current(p);
        menu.put(plugin, 4, Material.BOOK, lang.component(p, "menu.now", "profile", plugin.name(p, e.profile()), "source", lang.plain(p, "source." + e.source().id())),
                waitLines(plugin, p, current), false, null);
        Set<String> allowed = plugin.world(p.getWorld()).allowed();
        var eligible = plugin.profiles.all().stream().filter(pr -> Resolver.allowed(allowed, pr.id)).toList();
        int page = page(requested, eligible.size(), 14);
        int slot = 10;
        for (Profile pr : eligible.stream().skip(page * 14L).limit(14).toList()) {
            List<Component> lore = new ArrayList<>(texts(plugin.summary(p, pr)));
            lore.add(Component.empty());
            lore.add(lang.component(p, pr.id.equals(current.id) ? "chest.chosen" : "chest.click-choose"));
            lore.add(lang.component(p, "preview-click"));
            menu.put(plugin, slot, material(pr), Component.text((pr.id.equals(current.id) ? "✔ " : "") + plugin.name(p, pr)), lore, pr.id.equals(current.id),
                    (who, click) -> {
                        if (click.isRightClick()) { who.closeInventory(); plugin.simulate(who, pr.id); }
                        else { plugin.choose(who, who, who.getUniqueId(), pr, false); player(plugin, who, page); }
                    });
            slot += slot % 9 == 7 ? 3 : 1;
        }
        if (plugin.keepAllowed(p)) {
            PlayerState s = plugin.store.peek(p.getUniqueId());
            boolean on = s != null && s.keepInventory;
            menu.put(plugin, 31, on ? Material.LIME_DYE : Material.GRAY_DYE, lang.component(p, on ? "chest.keep-on" : "chest.keep-off"),
                    List.of(Component.text(plugin.retentionText(p, p))), on,
                    (who, click) -> { plugin.keepInventory(who, who, who.getUniqueId(), !on, false); player(plugin, who, page); });
        }
        menu.put(plugin, 30, Material.COMPASS, lang.component(p, "follow", "profile", plugin.name(p, plugin.profiles.orVanilla(plugin.world(p.getWorld()).baseProfile()))),
                List.of(), false, (who, click) -> { plugin.followWorld(who); player(plugin, who, page); });
        menu.pager(plugin, p, 28, 34, page, eligible.size(), 14, n -> player(plugin, p, n));
        menu.put(plugin, 27, Material.ARROW, lang.component(p, "back-character"), List.of(), false, (who, click) -> plugin.openCharacter(who));
        p.openInventory(menu.inventory);
    }

    static int page(int requested, int count, int size) {
        return Math.clamp(requested, 0, Math.max(0, (count - 1) / size));
    }

    private void pager(DifficultyPart plugin, Player p, int prev, int next, int page, int count, int size, java.util.function.IntConsumer open) {
        int last = page(Integer.MAX_VALUE, count, size);
        var label = plugin.lang().component(p, "page", "page", page + 1, "pages", last + 1);
        put(plugin, prev, Material.ARROW, plugin.lang().component(p, "previous"), List.of(label), false,
                page == 0 ? null : (who, click) -> open.accept(page - 1));
        put(plugin, next, Material.ARROW, plugin.lang().component(p, "next"), List.of(label), false,
                page == last ? null : (who, click) -> open.accept(page + 1));
    }

    private static List<Component> waitLines(DifficultyPart plugin, Player p, Profile current) {
        List<Component> out = new ArrayList<>();
        PlayerState s = plugin.store.peek(p.getUniqueId());
        if (s == null) return out;
        Switching.Decision d = Switching.profile(s, current, plugin.lowest(), System.currentTimeMillis(), plugin.rules, p.hasPermission(DifficultyPart.BYPASS));
        if (!d.allowed() && d.outcome() != Switching.Outcome.SAME) out.add(plugin.lang().component(p, "menu.wait", "time", DifficultyPart.waitText(d)));
        return out;
    }

    // ---- admin page: the world's base profile, allowed profiles, keep inventory, the profile editor

    static void admin(DifficultyPart plugin, Player p) {
        if (!p.hasPermission(DifficultyPart.ADMIN)) { plugin.lang().send(p, "no-permission"); return; }
        var lang = plugin.lang();
        String key = plugin.adminWorld(p);
        WorldSettings.World ws = plugin.settings(key);
        ChestMenus menu = open(plugin, p, 6, "admin", "admin.title");
        List<Profile> all = plugin.profiles.all();
        int page = page(plugin.adminPage(p), all.size(), 18);
        menu.pager(plugin, p, 45, 53, page, all.size(), 18, n -> { plugin.adminPage(p, n); admin(plugin, p); });
        menu.put(plugin, 0, Material.GRASS_BLOCK, lang.component(p, "admin.world", "world", key), List.of(lang.component(p, "pick-world")), false,
                (who, click) -> worlds(plugin, who, 0));
        menu.put(plugin, 8, Material.WRITABLE_BOOK, lang.component(p, "create"), List.of(), false,
                (who, click) -> plugin.newProfile(who, null, () -> admin(plugin, who)));
        Profile base = plugin.profiles.orVanilla(ws.baseProfile());
        menu.put(plugin, 4, material(base), lang.component(p, "chest.base", "world", key, "profile", plugin.name(p, base)), lang.lines(p, "chest.base-lore"), false,
                (who, click) -> {
                    int i = Math.max(0, all.indexOf(plugin.profiles.orVanilla(plugin.settings(key).baseProfile())));
                    int next = Math.floorMod(i + (click.isRightClick() ? -1 : 1), all.size());
                    plugin.saveWorld(who, key, plugin.settings(key).withBase(all.get(next).id));
                    admin(plugin, who);
                });
        int slot = 18;
        for (Profile pr : all.stream().skip(page * 18L).limit(18).toList()) {
            boolean allowed = Resolver.allowed(ws.allowed(), pr.id);
            List<Component> lore = new ArrayList<>(texts(plugin.summary(p, pr)));
            lore.add(Component.empty());
            lore.add(lang.component(p, allowed ? "chest.allowed" : "chest.not-allowed"));
            lore.add(lang.component(p, "chest.admin-profile-hint"));
            lore.add(lang.component(p, "manage-click"));
            menu.put(plugin, slot++, material(pr), Component.text(plugin.name(p, pr)), lore, allowed, (who, click) -> {
                if (click.isShiftClick()) {
                    Runnable back = () -> admin(plugin, who);
                    if (click.isRightClick()) plugin.requestDelete(who, pr.id, null, back);
                    else plugin.newProfile(who, pr.id, back);
                } else if (click.isRightClick()) {
                    WorldSettings.World now = plugin.settings(key);
                    plugin.confirmAllowed(who, key, now, plugin.allowedProfile(now, pr.id, !Resolver.allowed(now.allowed(), pr.id)), () -> admin(plugin, who));
                } else editor(plugin, who, pr);
            });
        }
        menu.put(plugin, 48, ws.keepChoice() ? Material.LIME_DYE : Material.GRAY_DYE, lang.component(p, ws.keepChoice() ? "chest.world-keep-on" : "chest.world-keep-off"),
                lang.lines(p, "chest.world-keep-lore", "mode", lang.plain(p, "keep-mode." + ws.keepMode().id()), "percent", ws.keepPercent()), false, (who, click) -> {
                    WorldSettings.World now = plugin.settings(key);
                    if (click.isRightClick()) {
                        DeathLoss.KeepMode[] modes = DeathLoss.KeepMode.values();
                        plugin.saveWorld(who, key, now.withKeep(now.keepChoice(), modes[(now.keepMode().ordinal() + 1) % modes.length], now.keepPercent()));
                    } else plugin.saveWorld(who, key, now.withKeep(!now.keepChoice(), now.keepMode(), now.keepPercent()));
                    admin(plugin, who);
                });
        menu.put(plugin, 50, Material.COMPARATOR, lang.component(p, "admin.caps"), List.of(
                Component.text(lang.plain(p, "admin.cap-mob-health") + ": x" + DifficultyPart.fmt(plugin.caps.mobHealth())),
                Component.text(lang.plain(p, "admin.cap-mob-damage") + ": x" + DifficultyPart.fmt(plugin.caps.mobDamage())),
                Component.text(lang.plain(p, "admin.cap-player-damage") + ": x" + DifficultyPart.fmt(plugin.caps.playerDamageTaken())),
                Component.text(lang.plain(p, "admin.cap-xp") + ": x" + DifficultyPart.fmt(plugin.caps.xp())),
                lang.component(p, "admin.caps-hint")), false, null);
        p.openInventory(menu.inventory);
    }

    private static void worlds(DifficultyPart plugin, Player p, int requested) {
        if (!p.hasPermission(DifficultyPart.ADMIN)) { plugin.lang().send(p, "no-permission"); return; }
        ChestMenus menu = open(plugin, p, 6, "worlds", "pick-world");
        List<String> names = plugin.worldNames();
        int page = page(requested, names.size(), 45);
        int slot = 0;
        for (String key : names.stream().skip(page * 45L).limit(45).toList()) {
            menu.put(plugin, slot++, Material.GRASS_BLOCK, Component.text(key), List.of(), key.equals(plugin.adminWorld(p)),
                    (who, click) -> { plugin.selectWorld(who, key); admin(plugin, who); });
        }
        menu.pager(plugin, p, 48, 50, page, names.size(), 45, n -> worlds(plugin, p, n));
        menu.put(plugin, 45, Material.ARROW, plugin.lang().component(p, "editor.back"), List.of(), false, (who, click) -> admin(plugin, who));
        p.openInventory(menu.inventory);
    }

    // ---- profile editor: one item per setting; left click up, right click down, shift = five steps

    static void editor(DifficultyPart plugin, Player p, Profile profile) {
        if (!p.hasPermission(DifficultyPart.ADMIN)) { plugin.lang().send(p, "no-permission"); return; }
        var lang = plugin.lang();
        ChestMenus menu = open(plugin, p, 6, "editor", "editor.title-of", "profile", plugin.name(p, profile));
        int slot = 0;
        for (Setting.Group g : Setting.Group.values()) {
            for (Setting s : g.settings()) {
                double v = profile.get(s);
                List<Component> lore = new ArrayList<>(lang.lines(p, s.description()));
                lore.add(lang.component(p, "chest.value", "value", s.flag ? lang.plain(p, v >= 0.5 ? "yes" : "no") : ProfileFiles.format(s, v)));
                lore.add(lang.component(p, s.flag ? "chest.toggle-hint" : "chest.slider-hint"));
                menu.put(plugin, slot++, icon(g), lang.component(p, "chest.setting", "group", lang.plain(p, "groups." + g.id()), "setting", lang.plain(p, s.label())), lore, false,
                        (who, click) -> {
                            Profile now = plugin.profiles.get(profile.id);
                            if (now == null) { admin(plugin, who); return; }
                            double next = s.flag ? (now.flag(s) ? 0 : 1) : now.get(s) + (click.isRightClick() ? -1 : 1) * s.step * (click.isShiftClick() ? 5 : 1);
                            String error = plugin.setValue(who, now, s, Math.round(next * 1000) / 1000.0);
                            if (error != null) plugin.core().compat().platform().sendMessage(who, Component.text(error));
                            editor(plugin, who, plugin.profiles.orVanilla(profile.id));
                        });
            }
        }
        menu.put(plugin, 49, Material.ARROW, lang.component(p, "editor.back"), List.of(), false, (who, click) -> admin(plugin, who));
        p.openInventory(menu.inventory);
    }

    private static Material icon(Setting.Group g) {
        return switch (g) {
            case MOBS -> Material.ZOMBIE_HEAD;
            case PLAYERS -> Material.GOLDEN_APPLE;
            case DEATH -> Material.TOTEM_OF_UNDYING;
            case REWARDS -> Material.EXPERIENCE_BOTTLE;
        };
    }

    /** What the menu shows, for the server proof: slot, item and name per filled slot. */
    List<String> describe() {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < inventory.getSize(); i++) {
            ItemStack item = inventory.getItem(i);
            if (item != null) out.add(i + "=" + item.getType().name());
        }
        return out;
    }
}
