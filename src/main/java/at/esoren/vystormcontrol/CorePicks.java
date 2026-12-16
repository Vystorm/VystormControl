package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.compat.registry.RegistryEntry;
import Vystorm.vystorm_core.compat.registry.RegistryKind;
import Vystorm.vystorm_core.panel.PanelAction;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.picker.EntryPick;
import Vystorm.vystorm_core.picker.PickReturn;
import Vystorm.vystorm_core.picker.PickedEntry;
import java.util.function.Consumer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/**
 * Everything that names Core 0.74.0's registry lists and pickers ({@code item-picker}, {@code registry-picker}). The
 * JVM loads this class only when one of its methods runs, and the player page and its chest call them only after
 * {@link Look#picker} said yes, so Control still loads and runs on an older Core. Nothing of
 * Core's new types leaves this class: a choice goes into the admin's {@link ControlState.View} as plain values.
 */
final class CorePicks {
    /** The four kinds the player page picks from. */
    enum Kind { ITEM, EFFECT, ENCHANTMENT, ENTITY }

    private CorePicks() {}

    private static RegistryKind kind(Kind k) {
        return switch (k) {
            case ITEM -> RegistryKind.ITEM;
            case EFFECT -> RegistryKind.EFFECT;
            case ENCHANTMENT -> RegistryKind.ENCHANTMENT;
            case ENTITY -> RegistryKind.ENTITY_TYPE;
        };
    }

    /**
     * {English name, translation key or null} of a registry entry as Core lists it; without Core's lists a name made
     * from the id. Attribute ids may carry {@code generic.} (1.20.6).
     */
    static String[] name(FullMode plugin, String kind, String id) {
        if (Look.has(Look.REGISTRY_PICKER)) {
            try {
                RegistryKind k = RegistryKind.valueOf(kind);
                var e = plugin.core().compat().registries().get(k, id);
                if (e.isPresent()) return new String[]{e.get().name(), e.get().translationKey()};
            } catch (RuntimeException | LinkageError none) { /* below */ }
        }
        return new String[]{ItemActions.pretty(id), null};
    }

    private static ControlState.View.Pick pick(RegistryEntry e) { return new ControlState.View.Pick(e.id(), e.name(), e.translationKey()); }

    /** Stores a choice in the admin's view (the page or the chest then shows and runs it). */
    private static void store(FullMode plugin, Player viewer, Kind kind, PickedEntry x) {
        ControlState.View v = plugin.state().of(viewer.getUniqueId());
        switch (kind) {
            case ITEM -> { v.give = pick(x.entry()); v.giveItem = x.item() == null ? null : x.item().clone(); v.giveAmount = Math.max(1, x.amount()); }
            case EFFECT -> { v.effect = pick(x.entry()); v.effectLevel = Math.max(1, x.level()); v.effectSeconds = x.seconds() == 0 ? 30 : x.seconds(); }
            case ENCHANTMENT -> { v.enchant = pick(x.entry()); v.enchantLevel = Math.max(1, x.level()); }
            case ENTITY -> v.summon = pick(x.entry());
        }
        v.notice = null;
    }

    private static EntryPick build(FullMode plugin, Player viewer, Kind kind, String target, ItemStack forItem) {
        Object title = plugin.lang().plain(viewer, "items.pick-title." + kind.name().toLowerCase(java.util.Locale.ROOT), "player", target);
        EntryPick.Builder b = kind == Kind.ITEM ? EntryPick.items(title).maxAmount(ItemActions.MAX_GIVE) : EntryPick.of(kind(kind), title);
        if (kind == Kind.ENCHANTMENT && forItem != null) b.forItem(forItem);
        return b.onPick((p, x) -> { store(plugin, p, kind, x); return Result.ok(); }).build();
    }

    /** From a panel button: Core's picker; a choice or Back returns to the player page with the choice in the view. */
    static Result open(FullMode plugin, PanelAction from, Kind kind, String target, ItemStack forItem) {
        EntryPick pick = build(plugin, from.player(), kind, target, forItem);
        return kind == Kind.ITEM ? plugin.core().gui().pickers().items(from, pick) : plugin.core().gui().pickers().registry(from, pick);
    }

    /** From a chest: Core's picker (its own chest without screens); afterwards {@code then} runs with the admin. */
    static void open(FullMode plugin, Player viewer, Kind kind, String target, ItemStack forItem, Consumer<Player> then) {
        EntryPick pick = build(plugin, viewer, kind, target, forItem);
        PickReturn back = FullMode.back(plugin, then);
        if (kind == Kind.ITEM) plugin.core().gui().pickers().items(plugin.owner(), viewer, pick, back);
        else plugin.core().gui().pickers().registry(plugin.owner(), viewer, pick, back);
    }
}
