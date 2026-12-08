package at.esoren.vystormcontrol;

import java.util.List;

/**
 * The server's datapacks, as far as the platform API shows them: Paper (1.20.6 and newer) lists them and can enable or
 * disable one ({@link PaperPacks}); Spigot lists them only ({@link SpigotPacks}); elsewhere the list is empty and the
 * page shows {@code /datapack list}. Each implementation lives in its own class, made by name only on the platform
 * that has its types, so no other class links against them.
 */
interface Datapacks {
    /** One pack: the id vanilla's /datapack command takes ({@code vanilla}, {@code file/my_pack}), its state and whether the server needs it. */
    record Pack(String id, String title, boolean enabled, boolean required) {
        /**
         * May not be disabled: packs the server marks as required, and always the vanilla pack (Purpur 26.3 does not
         * mark it, and disabling it removes every vanilla recipe, loot table and tag) and Paper's own pack (Paper 1.20.6 does not mark it).
         */
        boolean locked() { return required || "vanilla".equals(id) || "paper".equals(id); }
    }

    /** Every pack the server knows, enabled first. */
    List<Pack> list();

    /** Whether {@link #set} works on this platform. */
    boolean canToggle();

    /** Enables or disables a pack (Paper: this reloads every datapack, as /datapack does). Returns whether it is in that state afterwards. */
    boolean set(String id, boolean enabled);

    /** Which API this is ("paper", "spigot", "none"). */
    String source();

    Datapacks NONE = new Datapacks() {
        @Override public List<Pack> list() { return List.of(); }
        @Override public boolean canToggle() { return false; }
        @Override public boolean set(String id, boolean enabled) { return false; }
        @Override public String source() { return "none"; }
    };

    /** The best implementation for this server. */
    static Datapacks detect() {
        for (String[] c : new String[][]{{"io.papermc.paper.datapack.DatapackManager", "at.esoren.vystormcontrol.PaperPacks"},
                {"org.bukkit.packs.DataPackManager", "at.esoren.vystormcontrol.SpigotPacks"}}) {
            try {
                Class.forName(c[0], false, Datapacks.class.getClassLoader());
                Datapacks d = (Datapacks) Class.forName(c[1]).getDeclaredConstructor().newInstance();
                d.list();   // the accessor exists and answers on this server
                return d;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError missing) { /* next */ }
        }
        return NONE;
    }

    /** The pack id as vanilla's command takes it, quoted when it has more than letters, digits and _ . - (file/x.zip). */
    static String quoted(String id) { return id.matches("[A-Za-z0-9_.+-]+") ? id : "\"" + id.replace("\\", "\\\\").replace("\"", "\\\"") + "\""; }
}
