package at.esoren.vystormcontrol;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;

/**
 * Paper's datapack manager ({@code io.papermc.paper.datapack}, Paper 1.20.6 and newer): list, enable and disable.
 * Everything is looked up by name, so no other platform links against Paper's types; title and "required" exist only
 * from 1.21 on. Made only by {@link Datapacks#detect}.
 */
final class PaperPacks implements Datapacks {
    private final Method manager, packs, name, enabled, setEnabled;
    private final Method title, required;

    PaperPacks() throws ReflectiveOperationException {
        manager = Bukkit.class.getMethod("getDatapackManager");
        Class<?> m = Class.forName("io.papermc.paper.datapack.DatapackManager"), d = Class.forName("io.papermc.paper.datapack.Datapack");
        packs = m.getMethod("getPacks");
        name = d.getMethod("getName");
        enabled = d.getMethod("isEnabled");
        setEnabled = d.getMethod("setEnabled", boolean.class);
        title = optional(d, "getTitle");
        required = optional(d, "isRequired");
        refresh = optional(m, "refreshPacks");
    }

    private static Method optional(Class<?> type, String method) {
        try { return type.getMethod(method); } catch (NoSuchMethodException older) { return null; }
    }

    /** Paper 1.21+ keeps the pack list it found at start; packs added later (a plugin's own pack) show after a refresh. */
    private final Method refresh;
    private volatile long refreshed;

    private Collection<?> all() throws ReflectiveOperationException {
        Object m = manager.invoke(null);
        long now = System.currentTimeMillis();
        if (refresh != null && now - refreshed > 10_000) {
            refreshed = now;
            try { refresh.invoke(m); } catch (ReflectiveOperationException | RuntimeException unreadable) { /* the list as it is */ }
        }
        return (Collection<?>) packs.invoke(m);
    }

    @Override
    public List<Pack> list() {
        List<Pack> out = new ArrayList<>();
        try {
            for (Object d : all()) {
                String id = (String) name.invoke(d);
                out.add(new Pack(id, title(d, id), (Boolean) enabled.invoke(d), required(d, id)));
            }
        } catch (ReflectiveOperationException failed) { throw new IllegalStateException(failed); }
        out.sort(Comparator.comparing((Pack p) -> !p.enabled()).thenComparing(Pack::id));
        return out;
    }

    /** The pack's title (1.21 and newer), else its id. */
    private String title(Object d, String id) {
        if (title == null) return id;
        try {
            Object t = title.invoke(d);
            String s = t instanceof Component c ? PlainTextComponentSerializer.plainText().serialize(c) : t == null ? null : t.toString();
            return s == null || s.isBlank() ? id : s;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unreadable) { return id; }
    }

    /** Required packs (vanilla) cannot be disabled; 1.20.6 does not say, so the vanilla pack counts as required there. */
    private boolean required(Object d, String id) {
        if (required == null) return "vanilla".equals(id);
        try { return (Boolean) required.invoke(d); } catch (ReflectiveOperationException | RuntimeException unreadable) { return "vanilla".equals(id); }
    }

    @Override public boolean canToggle() { return true; }

    @Override
    public boolean set(String id, boolean on) {
        try {
            for (Object d : all()) {
                if (!id.equals(name.invoke(d))) continue;
                setEnabled.invoke(d, on);
                for (Object after : all()) if (id.equals(name.invoke(after))) return (Boolean) enabled.invoke(after) == on;
                return false;
            }
        } catch (ReflectiveOperationException failed) { throw new IllegalStateException(failed.getCause() != null ? failed.getCause() : failed); }
        return false;
    }

    @Override public String source() { return "paper"; }
}
