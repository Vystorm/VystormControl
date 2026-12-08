package at.esoren.vystormcontrol;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;

/**
 * Spigot's data pack manager ({@code org.bukkit.packs}): a list only, it has no enable or disable. Read by name,
 * because Paper 1.20.6 has no such accessor (Control compiles against it). Made only by {@link Datapacks#detect}.
 */
final class SpigotPacks implements Datapacks {
    private final Method manager, packs, enabled, required, title;

    SpigotPacks() throws ReflectiveOperationException {
        manager = Bukkit.class.getMethod("getDataPackManager");
        Class<?> m = Class.forName("org.bukkit.packs.DataPackManager"), p = Class.forName("org.bukkit.packs.DataPack");
        packs = m.getMethod("getDataPacks");
        enabled = p.getMethod("isEnabled");
        required = p.getMethod("isRequired");
        title = p.getMethod("getTitle");
    }

    @Override
    public List<Pack> list() {
        List<Pack> out = new ArrayList<>();
        try {
            for (Object d : (Collection<?>) packs.invoke(manager.invoke(null))) {
                NamespacedKey k = ((org.bukkit.Keyed) d).getKey();
                String id = k.getNamespace().equals(NamespacedKey.MINECRAFT) ? k.getKey() : k.toString();
                Object t = title.invoke(d);
                out.add(new Pack(id, t == null || t.toString().isBlank() ? id : t.toString(), (Boolean) enabled.invoke(d), (Boolean) required.invoke(d)));
            }
        } catch (ReflectiveOperationException failed) { throw new IllegalStateException(failed); }
        out.sort(Comparator.comparing((Pack x) -> !x.enabled()).thenComparing(Pack::id));
        return out;
    }

    @Override public boolean canToggle() { return false; }

    @Override public boolean set(String id, boolean on) { return false; }

    @Override public String source() { return "spigot"; }
}
