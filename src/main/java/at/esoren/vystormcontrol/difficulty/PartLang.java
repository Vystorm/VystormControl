package at.esoren.vystormcontrol.difficulty;

import Vystorm.vystorm_core.lang.Lang;
import java.util.List;
import net.kyori.adventure.text.Component;
import org.bukkit.command.CommandSender;

/**
 * The difficulty part's view of Control's language bundle: Core keeps one bundle per plugin, so every text of the part
 * lives under {@code difficulty.} in Control's seven files and every key the part uses gets that prefix here.
 */
final class PartLang {
    static final String PREFIX = "difficulty.";

    private final Lang lang;

    PartLang(Lang lang) { this.lang = lang; }

    /** The full key in Control's bundle; for panel code that calls {@code ctx.text(..)} itself. */
    static String key(String key) { return PREFIX + key; }

    /** Control's bundle (the command registration and the config editor take it as it is). */
    Lang bundle() { return lang; }

    boolean has(String key) { return lang.has(key(key)); }

    String ref(String key) { return lang.ref(key(key)); }

    String plain(CommandSender viewer, String key, Object... args) { return lang.plain(viewer, key(key), args); }

    void send(CommandSender to, String key, Object... args) { lang.send(to, key(key), args); }

    Component component(CommandSender viewer, String key, Object... args) { return lang.component(viewer, key(key), args); }

    List<Component> lines(CommandSender viewer, String key, Object... args) { return lang.lines(viewer, key(key), args); }
}
