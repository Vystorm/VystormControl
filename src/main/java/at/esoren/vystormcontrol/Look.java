package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.CoreApi;
import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.Ui;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;

/**
 * Core's look blocks for the menu pages. Control's floor stays Core 0.72.0, so every block is asked for by its own
 * capability name ({@code screen-layout}, and the 0.74.0 panel blocks {@code panel-head}, {@code panel-outlined},
 * {@code panel-frame}, {@code panel-group-heading}, {@code panel-back}, {@code panel-form-rows},
 * {@code screen-vanilla-text}) and the builder method is only called when the running Core has it; otherwise the plain
 * element is kept (the JVM links a missing method only when the call runs, and it never runs). The blocks only add
 * screen-only look fields, so chest, dialog, client mod and web page see the same elements either way.
 */
final class Look {
    static final String LAYOUT = "screen-layout", HEAD = "panel-head", OUTLINED = "panel-outlined", FRAME = "panel-frame",
            GROUP = "panel-group-heading", BACK = "panel-back", FORM_ROWS = "panel-form-rows", VANILLA_TEXT = "screen-vanilla-text";
    /** Core 0.74.0's pickers; Control names their types only in {@link CorePicks}. */
    static final String ITEM_PICKER = "item-picker", REGISTRY_PICKER = "registry-picker";

    /** Whether Core can pick this kind (items: item-picker; effects, enchantments, entities: registry-picker). */
    static boolean picker(CorePicks.Kind kind) { return has(kind == CorePicks.Kind.ITEM ? ITEM_PICKER : REGISTRY_PICKER); }

    /** Every look capability (tests switch them as one set). */
    static final Set<String> ALL = Set.of(LAYOUT, HEAD, OUTLINED, FRAME, GROUP, BACK, FORM_ROWS, VANILLA_TEXT);

    private static final Map<String, Boolean> ASKED = new ConcurrentHashMap<>();
    private static volatile Set<String> forced;

    private Look() { }

    /** Whether the running Core has this look capability (asked once per name). */
    static boolean has(String capability) {
        Set<String> f = forced;
        if (f != null) return f.contains(capability);
        return ASKED.computeIfAbsent(capability, c -> {
            try { return CoreApi.has(c); } catch (RuntimeException | LinkageError old) { return false; }
        });
    }

    /** True when the running Core lays out the screen-layout blocks (0.74.0). */
    static boolean on() { return has(LAYOUT); }

    /** Tests: every look capability on (true) or off (false); null = ask Core again. */
    static void force(Boolean value) {
        if (value == null) { forced = null; return; }
        java.util.Set<String> all = new java.util.HashSet<>(ALL);
        all.add(ITEM_PICKER);
        all.add(REGISTRY_PICKER);
        forced = value ? Set.copyOf(all) : Set.of();
    }

    /** Tests: exactly these look capabilities. */
    static void force(Set<String> capabilities) { forced = capabilities == null ? null : Set.copyOf(capabilities); }

    // ---- screen layout (0.74.0 screen-layout)

    static Ui.Box listRow(Ui.Box box, boolean selected) { return on() ? box.listRow(selected) : box; }
    static Ui.Box card(Ui.Box box) { return on() ? box.card() : box; }
    static Ui.Box bar(Ui.Box box) { return on() ? box.bar() : box; }
    static Ui.Text small(Ui.Text text) { return on() ? text.small() : text; }
    static Ui.Text code(Ui.Text text) { return on() ? text.code() : text; }
    static Ui.Badge solid(Ui.Badge badge) { return on() ? badge.solid() : badge; }
    static Ui.Toggle asSwitch(Ui.Toggle toggle) { return on() ? toggle.asSwitch() : toggle; }
    static Ui.NumberField compact(Ui.NumberField field) { return on() ? field.compact() : field; }
    static Ui.Select chips(Ui.Select select) { return on() ? select.chips() : select; }
    static Ui.Button rowTarget(Ui.Button button) { return on() ? button.rowTarget() : button; }
    static Panel footerNote(Panel panel, Object text) { return on() ? panel.footerNote(text) : panel; }

    // ---- panel blocks (0.74.0)

    /** A player's face: the real skin on screens (panel-head), else the plain head item at 32 px. */
    static Ui.ItemIcon face(UUID id, String name, int px) {
        if (id != null && has(HEAD)) return Ui.head(id, name).screenSize(px);
        return Ui.item(Material.PLAYER_HEAD).size(px >= 32 ? 32 : px >= 24 ? 24 : 16);
    }

    /** A player's head as a page or row icon. */
    static Ui.ItemIcon head(UUID id, String name) { return id != null && has(HEAD) ? Ui.head(id, name) : Ui.item(Material.PLAYER_HEAD); }

    /** A danger tile: red outline on screens (panel-outlined), the red button elsewhere. */
    static Ui.Button danger(Ui.Button b) { b.danger(); return has(OUTLINED) ? b.outlined() : b; }

    /** The chosen button of a group: gold chip on screens (panel-outlined), the primary button elsewhere. */
    static Ui.Button chosen(Ui.Button b) { return has(OUTLINED) ? b.selected(true) : b.primary(); }

    /** A card with a full coloured frame (panel-frame), the raised card of the screen layout otherwise. */
    static Ui.Box frame(Ui.Box box, String color) { return has(FRAME) ? box.frame(color) : card(box); }

    /** A section with a full frame in its variant's colour (panel-frame). */
    static Ui.Section framed(Ui.Section s) { return has(FRAME) ? s.framed() : s; }

    /**
     * A small gold heading over a group of tiles (panel-group-heading); on the plain screen layout a gold bold text (a
     * heading is taller), elsewhere a level 3 heading.
     */
    static Ui.Element<?> group(Object text, String plain) {
        if (has(GROUP)) return Ui.heading(text).group();
        if (!on()) return Ui.heading(text).level(3);
        return Ui.text(Component.text(plain).color(TextColor.fromHexString(WorldMenu.GOLD)).decorate(TextDecoration.BOLD)).nowrap();
    }

    /** Back to the parent page in the header (panel-back); Close stays on an older Core. */
    static Panel back(Panel panel, String parent) { return has(BACK) ? panel.back(parent, "") : panel; }

    static Ui.Kv valuesRight(Ui.Kv kv) { return has(FORM_ROWS) ? kv.valuesRight() : kv; }
    static Ui.Input inline(Ui.Input input) { return has(FORM_ROWS) ? input.inline() : input; }

    /** Option chips with the label beside them (panel-form-rows), else the chips of the screen layout, else segmented. */
    static Ui.Select inlineChips(Ui.Select select) {
        if (has(FORM_ROWS)) return select.inlineChips();
        return on() ? select.chips() : select.segmented();
    }

    /** A code box with a caption left of it ("Runs:"); without the block the caption goes in front of the text. */
    static Ui.Text captioned(String caption, String code) {
        if (has(FORM_ROWS)) return Ui.text(code).code().caption(caption).nowrap();
        return code(Ui.text(caption + " " + code)).nowrap();
    }

    /** A status chip in its colour: tinted (panel-form-rows), else solid on the screen layout, else plain. */
    static Ui.Badge tinted(Ui.Badge badge) {
        if (has(FORM_ROWS)) return badge.tinted();
        return solid(badge);
    }

    /** "Last: ..." in the bottom bar and its coloured result after it; one note line on a Core without the segment. */
    static Panel footer(Panel panel, String note, String status, String color) {
        if (!on()) return panel;
        if (status == null || status.isEmpty()) return panel.footerNote(note);
        if (has(FORM_ROWS)) return panel.footerNote(note).footerStatus(status, color);
        return panel.footerNote(note + "   " + status);
    }

    /** A vanilla name the client shows in the player's language (screen-vanilla-text); the English text elsewhere. */
    static Ui.Text vanilla(String english, String key) {
        Ui.Text t = Ui.text(english).nowrap();
        if (key != null && has(VANILLA_TEXT)) {
            try { return t.translate(key); } catch (IllegalArgumentException odd) { return t; }
        }
        return t;
    }
}
