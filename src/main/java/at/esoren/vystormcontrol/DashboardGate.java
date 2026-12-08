package at.esoren.vystormcontrol;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import org.bukkit.entity.Player;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.plugin.Plugin;

/**
 * Core's /vadmin shows a module to holders of ONE permission node, but Control is for anyone with any of its areas
 * (World, Players, Server). So Control keeps its own node {@link #NODE} on exactly those players through a permission
 * attachment, refreshed on join, before /vadmin and on a timer. The node is declared {@code default: false}; nothing
 * else reads it, and the menus check their own nodes every time.
 */
final class DashboardGate {
    static final String NODE = "vystormcontrol.dashboard";

    private final Plugin owner;
    private final Predicate<Player> may;
    private final Map<UUID, PermissionAttachment> held = new ConcurrentHashMap<>();

    DashboardGate(Plugin owner, Predicate<Player> may) {
        this.owner = owner;
        this.may = may;
    }

    /** Gives or takes the node to match whether the player may use any Control page now. */
    void refresh(Player p) {
        if (p == null || !p.isOnline()) return;
        boolean allowed = may.test(p);
        PermissionAttachment a = held.get(p.getUniqueId());
        if (allowed && a == null) {
            a = p.addAttachment(owner);
            if (a == null) return;
            a.setPermission(NODE, true);
            held.put(p.getUniqueId(), a);
        } else if (!allowed && a != null) {
            held.remove(p.getUniqueId());
            try { p.removeAttachment(a); } catch (IllegalArgumentException gone) { /* already removed */ }
        }
    }

    boolean holds(UUID id) { return held.containsKey(id); }

    /** The player left: the server drops the attachment with the player. */
    void forget(UUID id) { held.remove(id); }

    /** Plugin stop: takes the node from everyone still online. */
    void clear(java.util.function.Function<UUID, Player> online) {
        for (var e : held.entrySet()) {
            Player p = online.apply(e.getKey());
            if (p != null) try { p.removeAttachment(e.getValue()); } catch (IllegalArgumentException gone) { /* already removed */ }
        }
        held.clear();
    }
}
