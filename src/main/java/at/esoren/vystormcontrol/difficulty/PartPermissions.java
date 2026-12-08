package at.esoren.vystormcontrol.difficulty;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.plugin.PluginManager;

/**
 * The nodes of the former plugin Vystorm Difficulty, with exactly its descriptions, defaults and children. They are
 * registered when the part starts (not in Control's plugin.yml): while the standalone plugin is still installed it owns
 * them and the part does not start, so the server never sees them twice.
 */
final class PartPermissions {
    private PartPermissions() {}

    static List<Permission> all() {
        List<Permission> out = new ArrayList<>();
        out.add(new Permission(DifficultyPart.USE, "Choose an own difficulty profile with /difficulty.", PermissionDefault.TRUE));
        out.add(new Permission(DifficultyPart.KEEP, "Switch keep inventory on for oneself, where the world allows it.", PermissionDefault.TRUE));
        out.add(new Permission(DifficultyPart.BYPASS, "Change to an easier profile without the cooldown and the combat lock.", PermissionDefault.OP));
        Map<String, Boolean> children = new LinkedHashMap<>();
        children.put(DifficultyPart.USE, true);
        children.put(DifficultyPart.KEEP, true);
        out.add(new Permission(DifficultyPart.ADMIN, "World base profiles, profile editor, other players' choices, cleanup and reload.", PermissionDefault.OP, children));
        return out;
    }

    /** Registers the nodes nobody registered yet; returns the ones this call added (removed again on stop). */
    static List<Permission> register(PluginManager pm) {
        List<Permission> added = new ArrayList<>();
        for (Permission p : all()) {
            if (pm.getPermission(p.getName()) != null) continue;
            pm.addPermission(p);
            added.add(p);
        }
        return added;
    }

    static void unregister(PluginManager pm, List<Permission> added) {
        for (Permission p : added) {
            try { pm.removePermission(p); } catch (RuntimeException ignored) { }
        }
    }
}
