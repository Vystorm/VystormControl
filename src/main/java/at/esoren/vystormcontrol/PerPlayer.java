package at.esoren.vystormcontrol;

import at.esoren.vystormcontrol.difficulty.DifficultyPart;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

/**
 * The online players with their difficulty choice for the World menu's "Difficulty per player" (read only). This is
 * the seam for the later player menu: a row will open that player's page there.
 */
final class PerPlayer {
    /** At most this many rows; the rest is one "+N" row. */
    static final int MAX = 20;

    private PerPlayer() {}

    /** The family rule through Bukkit: a set node decides, also for an op; unset counts for ops (default op). */
    static boolean admin(Player viewer) { return viewer != null && viewer.hasPermission(DifficultyPart.ADMIN_NODE); }

    /** Name and "choice (applies here)" per online player, sorted by name; empty when the part does not run. */
    static List<String[]> rows(FullMode plugin, Player viewer) {
        DifficultyPart part = plugin.difficulty();
        List<String[]> out = new ArrayList<>();
        if (part == null || !admin(viewer)) return out;
        List<Player> online = new ArrayList<>(Bukkit.getOnlinePlayers());
        online.sort(Comparator.comparing(Player::getName, String.CASE_INSENSITIVE_ORDER));
        for (Player p : online) {
            if (out.size() == MAX) { out.add(new String[]{"+" + (online.size() - MAX), ""}); break; }
            String choice = part.choiceName(viewer, p);
            String now = part.effectiveName(viewer, p);
            String shown = choice == null ? plugin.lang().plain(viewer, "vanilla-difficulty.no-choice") : choice;
            out.add(new String[]{p.getName(), choice != null && choice.equals(now) ? shown : shown + " -> " + now});
        }
        return out;
    }
}
