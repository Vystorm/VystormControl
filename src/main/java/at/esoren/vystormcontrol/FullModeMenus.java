package at.esoren.vystormcontrol;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/** Menu entry points of {@link FullMode}: permission checks, opening the menus, favourites, recent actions and the log. Server thread only. */
final class FullModeMenus {
    private final FullMode fm;

    FullModeMenus(FullMode fm) { this.fm = fm; }

    /** At least one page of the Server menu. */
    boolean mayServer(Player p) {
        if (p == null || !fm.owner.isEnabled() || fm.serverMenu == null) return false;
        return !fm.serverMenu.visible(p).isEmpty();
    }

    /** {@code /vcontrol server [page]}: the Server menu (on that page). */
    void openServer(CommandSender sender, String page) {
        if (!(sender instanceof Player p)) { fm.lang.send(sender, "console-only-log"); return; }
        if (!fm.mayServer(p)) { fm.lang.send(p, "no-permission"); return; }
        ControlState.View v = fm.state.of(p.getUniqueId());
        if (page != null && !page.isBlank()) {
            ServerPage s = ServerPage.of(page.trim().toLowerCase(java.util.Locale.ROOT));
            if (s == null || !fm.serverMenu.may(p, s)) { fm.lang.send(p, "server.no-page", "page", page); return; }
            ServerMenu.applyArg(v, s.key());
        }
        v.notice = null;
        fm.serverMenu.open(p);
    }

    /** At least one World page. */
    boolean mayWorld(Player p) {
        if (p == null || !fm.owner.isEnabled()) return false;
        for (Section s : Section.WORLD) if (fm.core.admin().actions().missing(p, s.nodes()) == null) return true;
        return false;
    }

    /** At least one action of the player page. */
    boolean mayPlayers(Player p) {
        if (p == null || !fm.owner.isEnabled()) return false;
        for (PlayerAction a : PlayerAction.values()) if (fm.core.admin().actions().missing(p, a.nodes) == null) return true;
        return false;
    }

    /** {@code /vcontrol}: the home page. */
    void openHome(CommandSender sender) {
        if (!(sender instanceof Player p)) { fm.lang.send(sender, "console-only-log"); return; }
        if (!fm.mayOpen(p)) { fm.lang.send(p, "no-permission"); return; }
        fm.state.of(p.getUniqueId()).notice = null;
        fm.home.open(p);
    }

    /** {@code /vcontrol world [world]}: the World menu. */
    void openMenu(CommandSender sender, String world) {
        if (!(sender instanceof Player p)) { fm.lang.send(sender, "console-only-log"); return; }
        if (!fm.mayWorld(p)) { fm.lang.send(p, "no-permission"); return; }
        ControlState.View v = fm.state.of(p.getUniqueId());
        if (world != null) {
            if (Bukkit.getWorld(world) == null) { fm.lang.send(p, "menu.no-world", "world", world); return; }
            v.world = world;
        }
        v.notice = null;
        fm.menu.open(p);
    }

    /** {@code /vcontrol player [name]}: the player page of an online or known player; without a name the player picker. */
    /** {@code /vcontrol inventory <player> [ender]}: the read-only view (live when online, the copy saved at logout when not). */
    void openInventory(CommandSender sender, String name, String which) {
        if (!(sender instanceof Player p)) { fm.lang.send(sender, "console-only-log"); return; }
        if (!p.hasPermission(InventoryCopies.NODE)) { fm.lang.send(p, "no-permission"); return; }
        if (name == null || name.isBlank()) { fm.lang.send(p, "player.unknown", "player", "?"); return; }
        Player online = Bukkit.getPlayerExact(name);
        UUID id = online != null ? online.getUniqueId() : fm.core.data().knownPlayers().byName(name).map(k -> k.id()).orElse(null);
        String shown = online != null ? online.getName() : fm.core.data().knownPlayers().byName(name).map(k -> k.name()).orElse(name);
        if (id == null) { fm.lang.send(p, "player.unknown", "player", name); return; }
        fm.inventoryCopies.open(p, id, shown, which != null && which.toLowerCase(java.util.Locale.ROOT).startsWith("e"));
    }

    void openPlayer(CommandSender sender, String name) {
        if (!(sender instanceof Player p)) { fm.lang.send(sender, "console-only-log"); return; }
        if (!fm.mayPlayers(p)) { fm.lang.send(p, "no-permission"); return; }
        if (name == null || name.isBlank()) { fm.playerMenu.pick(p, null, false); return; }
        Player online = Bukkit.getPlayerExact(name);
        UUID id = online != null ? online.getUniqueId() : fm.core.data().knownPlayers().byName(name).map(k -> k.id()).orElse(null);
        String shown = online != null ? online.getName() : fm.core.data().knownPlayers().byName(name).map(k -> k.name()).orElse(name);
        if (id == null) { fm.lang.send(p, "player.unknown", "player", name); return; }
        fm.playerMenu.open(p, id, shown);
    }

    List<Catalog.Used> recent(Player p) {
        try { return Catalog.decode(fm.core.settings().prefs().text(fm.owner, p, FullMode.RECENT_PREF, ""), Catalog.RECENT); }
        catch (RuntimeException | LinkageError unreadable) { return List.of(); }
    }

    List<Catalog.Used> favouriteActions(Player p) {
        try { return Catalog.decode(fm.core.settings().prefs().text(fm.owner, p, fm.FAVOURITES_PREF, ""), Catalog.FAVOURITES); }
        catch (RuntimeException | LinkageError unreadable) { return List.of(); }
    }

    /** Remembers a successful action for the admin's Recent list (newest first, at most 10). */
    void used(Player admin, Catalog.Entry entry, String target, String name) {
        if (entry == null || admin == null) return;
        try {
            List<Catalog.Used> list = Catalog.push(fm.recent(admin), new Catalog.Used(entry.id(), target, name), Catalog.RECENT);
            fm.core.settings().prefs().setText(fm.owner, admin, FullMode.RECENT_PREF, Catalog.encode(list));
        } catch (RuntimeException | LinkageError unsaved) { fm.owner.getLogger().fine("Recent not saved: " + unsaved); }
    }

    void toggleFavouriteAction(Player admin, String id) {
        try { fm.core.settings().prefs().setText(fm.owner, admin, fm.FAVOURITES_PREF, Catalog.encode(Catalog.toggle(fm.favouriteActions(admin), id))); }
        catch (RuntimeException | LinkageError unsaved) { fm.owner.getLogger().fine("Favourite not saved: " + unsaved); }
    }

    /** Vystorm Chat runs and the viewer may mute there (its own node; the mute itself is Chat's). */
    boolean chatMute(Player viewer) {
        Plugin chat = Bukkit.getPluginManager().getPlugin("VystormChat");
        return chat != null && chat.isEnabled() && viewer.hasPermission("vystormchat.mute");
    }

    void showLog(CommandSender sender, String args) {
        if (!fm.core.admin().actions().allowed(sender, Section.LOG.node)) { fm.lang.send(sender, "no-permission"); return; }
        fm.core.admin().actions().log(fm.owner).readNode(Section.LOG.node);
        int page = 1;
        List<String> words = new ArrayList<>(List.of(args == null || args.isBlank() ? new String[0] : args.trim().split("\\s+")));
        if (!words.isEmpty() && words.getLast().matches("\\d{1,5}")) page = Integer.parseInt(words.removeLast());
        String filter = words.isEmpty() ? null : String.join(" ", words);
        int shown = page;
        fm.core.admin().actions().log(fm.owner).query(new Vystorm.vystorm_core.actions.LogQuery(filter, page, 10), entries -> {
            fm.lang.send(sender, "log.header", "page", shown, "filter", filter == null ? "-" : LogLines.clean(filter));
            if (entries.isEmpty()) fm.lang.send(sender, "log.empty");
            for (var e : entries) sender.sendMessage(LogLines.line(e));
        });
    }

    void reload(CommandSender sender) {
        if (!fm.core.admin().actions().allowed(sender, "vystormcontrol.world.*")) { fm.lang.send(sender, "no-permission"); return; }
        if (fm.difficulty != null) fm.difficulty.reload(sender);
        else { fm.loadSettings(); fm.lang.send(sender, "reloaded"); }
    }

    /** Vystorm's English label of a rule, for the search (the viewer's own language is searched too). */
    String english(String id) {
        try {
            var l = Vystorm.vystorm_core.lang.Localization.get().core();
            String key = "game-rules.rule." + id + ".name";
            return l.has(key) ? l.plain("en", key) : id;
        } catch (RuntimeException | LinkageError failure) { return id; }
    }

    /** Vystorm Portals' spawn function (1.28.0+) is on: its /spawn and first-join spawn take precedence over the vanilla world spawn. */
    boolean portalsSpawn() {
        Plugin p = Bukkit.getPluginManager().getPlugin("VystormPortals");
        return p != null && p.isEnabled() && p.getConfig().isConfigurationSection("spawn") && p.getConfig().getBoolean("spawn.enabled", true);
    }

    /** "Changed back within 10 s": another plugin set the rule back after a menu write (until it adopts rule claims). */
    void watchRevert(CommandSender actor, World w, String rule, Object value) {
        if (!(actor instanceof Player p)) return;
        UUID id = p.getUniqueId();
        String world = w.getName();
        fm.tasks().later(200L, () -> {
            World now = Bukkit.getWorld(world);
            if (now == null) return;
            Object v = fm.core.compat().gameRules().value(now, rule).orElse(null);
            if (v == null || v.equals(value)) return;
            Player online = Bukkit.getPlayer(id);
            if (online == null) return;
            String text = fm.lang.plain(online, "rules.reverted", "rule", rule, "world", world, "value", fm.actions.show(online, v));
            ControlState.View view = fm.state.peek(id);
            if (view != null) view.notice = text;
            online.sendMessage(LogLines.clean(text));
        });
    }

    void toggleFavourite(Player p, String rule) {
        ControlState.View v = fm.state.of(p.getUniqueId());
        v.toggleFavourite(rule);
        fm.favourites.put(p.getUniqueId(), List.copyOf(v.favourites));
        saveFavourites();
    }

    void loadFavourites() {
        YamlConfiguration y = fm.core.data().files().readYaml(fm.favouritesFile(), fm.owner.getLogger());
        if (y == null) return;
        for (String key : y.getKeys(false)) {
            try { fm.favourites.put(UUID.fromString(key), List.copyOf(y.getStringList(key))); } catch (IllegalArgumentException ignored) { }
        }
        fm.state.favourites(fm.favourites);
    }

    void saveFavourites() {
        YamlConfiguration y = new YamlConfiguration();
        fm.favourites.forEach((id, list) -> y.set(id.toString(), list));
        try { fm.core.data().files().write(fm.favouritesFile(), y.saveToString().getBytes(StandardCharsets.UTF_8)); }
        catch (IOException failure) { fm.owner.getLogger().warning("Cannot save favourites: " + failure.getMessage()); }
    }
}
