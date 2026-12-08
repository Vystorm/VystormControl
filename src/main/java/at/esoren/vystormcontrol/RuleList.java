package at.esoren.vystormcontrol;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

/**
 * The filter of the game-rule list (pure): category tab ({@code all}, {@code favourites}, {@code recent} or a
 * category key), "changed only" and the search, which matches the label in the viewer's language, the English label,
 * the stable id, the server's id and the 1.20.6 name. Recent keeps the recent order; the rest keeps the given order.
 */
final class RuleList {
    record Row(String id, String label, String english, String vanillaId, String legacy, String category, boolean changed) {}

    static final List<String> TABS = List.of("all", "favourites", "recent", "mobs", "spawning", "player", "drops", "world", "chat", "other");

    private RuleList() {}

    static List<Row> filter(List<Row> rows, String tab, String search, boolean changedOnly, Collection<String> favourites, List<String> recent) {
        String t = tab == null ? "all" : tab;
        String s = search == null ? "" : search.trim().toLowerCase(Locale.ROOT);
        List<Row> out = new ArrayList<>();
        List<Row> source = rows;
        if (t.equals("recent")) {
            source = new ArrayList<>();
            for (String id : recent) for (Row r : rows) if (r.id().equals(id)) source.add(r);
        }
        for (Row r : source) {
            if (t.equals("favourites") && !favourites.contains(r.id())) continue;
            if (!t.equals("all") && !t.equals("favourites") && !t.equals("recent") && !r.category().equals(t)) continue;
            if (changedOnly && !r.changed()) continue;
            if (!s.isEmpty() && !matches(r, s)) continue;
            out.add(r);
        }
        return out;
    }

    static boolean matches(Row r, String s) {
        for (String f : new String[]{r.label(), r.english(), r.id(), r.vanillaId(), r.legacy(), r.id().replace('_', ' ')})
            if (f != null && f.toLowerCase(Locale.ROOT).contains(s)) return true;
        return false;
    }
}
