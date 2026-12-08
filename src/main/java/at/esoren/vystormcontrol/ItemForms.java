package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.actions.ActionResult;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.panel.PanelAction;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import org.bukkit.Material;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;

/**
 * The small forms of the 0.4.0 tiles on the player page: give item, effects, enchant, attributes and summon. What a
 * picker chose is shown with its name in the admin's language (screens translate the vanilla key) and the id under it;
 * Run in the bottom bar runs it. Rows that act at once (remove one effect, clear all, remove one enchantment) go through
 * {@link ItemActions} like everything else.
 */
final class ItemForms {
    /** At most this many effect and enchantment rows (more are counted in one line). */
    static final int MAX_ROWS = 20;
    /** Height of the effect and enchantment lists (they scroll inside, so the page itself does not). */
    static final int LIST_PX = 52;

    private final FullMode plugin;

    ItemForms(FullMode plugin) { this.plugin = plugin; }

    private Result answer(PanelAction a, ActionResult r) {
        ControlState.View v = plugin.state().of(a.player().getUniqueId());
        v.notice = r.isOk() ? null : (r.message().isEmpty() ? plugin.lang().plain(a.player(), "result." + r.code()) : r.message());
        a.refresh();
        return r.isOk() ? Result.ok(r.message()) : Result.error(v.notice == null ? r.code() : v.notice);
    }

    private Result withTarget(PanelAction a, UUID id, Function<Player, ActionResult> then) {
        Player t = PlayerMenu.online(id);
        if (t == null || !t.isOnline()) return answer(a, ActionResult.failed(plugin.lang().plain(a.player(), "player.refused.offline", "player", plugin.state().of(a.player().getUniqueId()).targetName)));
        return answer(a, then.apply(t));
    }

    /** {English name, translation key or null}: Core's registry lists when the running Core has them, else from the id. */
    private String[] names(String kind, String id) {
        return Look.has(Look.REGISTRY_PICKER) ? CorePicks.name(plugin, kind, id) : new String[]{ItemActions.pretty(id), null};
    }

    /** A name the client shows in the admin's language with the id small beside it, on one line (forms must not scroll). */
    private Ui.Box named(String english, String key, String id, Material icon) {
        Ui.Box r = Ui.row().gap(6);
        if (icon != null) r.child(Ui.item(icon).size(16));
        r.child(Look.vanilla(english, key)).child(Look.small(Ui.text(id).style(Ui.TextStyle.MUTED).nowrap()).grow(1));
        return r;
    }

    private Ui.Button pickButton(String id, Object label, CorePicks.Kind kind, String target, ItemStack forItem) {
        return Ui.button(id).label(label).onClick(a -> CorePicks.open(plugin, a, kind, target, forItem));
    }

    void fill(PanelContext ctx, Ui.Section s, PlayerAction a, ControlState.View v, Player online, String name) {
        if (online == null) return;
        switch (a) {
            case GIVE -> give(ctx, s, v, online, name);
            case EFFECT -> effects(ctx, s, v, online, name);
            case ENCHANT -> enchant(ctx, s, v, online, name);
            case ATTRIBUTE -> attributes(ctx, s, v, online);
            case SUMMON -> summon(ctx, s, v, online, name);
            default -> { }
        }
    }

    private void give(PanelContext ctx, Ui.Section s, ControlState.View v, Player t, String name) {
        Lang lang = plugin.lang();
        Ui.Box row = Ui.row().gap(8);
        if (v.give != null && v.giveItem != null) {
            row.child(named(v.give.name(), v.give.key(), v.give.id(), Material.matchMaterial(v.give.id())).grow(3));
            row.child(Ui.number("give-amount", lang.ref("items.amount")).range(1, ItemActions.MAX_GIVE, 1).value(Math.clamp(v.giveAmount, 1, ItemActions.MAX_GIVE))
                    .onChange((x, value) -> { plugin.state().of(x.player().getUniqueId()).giveAmount = (int) Math.round(value); x.refresh(); return Result.ok(); }).grow(2));
        } else row.child(Ui.text(ctx.text("items.give-none")).style(Ui.TextStyle.MUTED).grow(3));
        if (Look.picker(CorePicks.Kind.ITEM)) row.child(pickButton("pick-item", lang.ref("items.choose-item"), CorePicks.Kind.ITEM, name, null).grow(2));
        s.child(row);
        if (v.give != null && v.giveItem != null) {
            int stacks = ItemActions.stackCount(v.giveItem, v.giveAmount);
            s.child(Look.small(Ui.text(ctx.text(stacks > ItemActions.FREE_STACKS ? "items.give-confirm" : "items.give-stacks", "stacks", stacks, "max", ItemActions.FREE_STACKS))
                    .style(Ui.TextStyle.MUTED).maxLines(2)));
        }
    }

    private void effects(PanelContext ctx, Ui.Section s, ControlState.View v, Player t, String name) {
        Lang lang = plugin.lang();
        UUID id = t.getUniqueId();
        List<PotionEffect> active = new ArrayList<>(t.getActivePotionEffects());
        Ui.Box list = Ui.col().id("effect-list").gap(1).scrollY(LIST_PX);
        if (active.isEmpty()) list.child(Look.small(Ui.text(ctx.text("items.no-effects", "player", name)).style(Ui.TextStyle.MUTED)));
        int i = 0;
        for (PotionEffect e : active) {
            if (i == MAX_ROWS) { list.child(Look.small(Ui.text(ctx.text("server.more", "count", active.size() - MAX_ROWS)).style(Ui.TextStyle.MUTED))); break; }
            String eid = ItemActions.id(e.getType());
            String[] n = names("EFFECT", eid);
            String english = n[0];
            Ui.Box r = Ui.row().gap(6);
            r.child(named(n[0], n[1], eid, null).grow(3));
            r.child(Ui.text(ItemActions.roman(e.getAmplifier() + 1) + "  " + ItemActions.time(e.getDuration() < 0 ? -1 : e.getDuration() / 20)).nowrap().width(70));
            // lengthen / shorten / infinite, keeping level, particles and icon (0.5.0)
            durationButtons(r, ctx, lang.ref("durations.fx-infinite-hint"), i, e.getDuration() < 0,
                    (d, infinite) -> a -> withTarget(a, id, tg -> plugin.durations().effectTime(a.player(), tg, eid, english, d, infinite)));
            r.child(Ui.button("fx-rm-" + i++).label(lang.ref("items.remove")).width(70)
                    .onClick(a -> withTarget(a, id, tg -> plugin.itemActions().removeEffect(a.player(), tg, eid, english))));
            list.child(r);
        }
        s.child(list);
        Ui.Box row = Ui.row().gap(6);
        if (v.effect != null)
            row.child(Ui.text(ctx.text("items.effect-pending", "effect", v.effect.name(), "level", ItemActions.roman(v.effectLevel), "time", ItemActions.time(v.effectSeconds))).nowrap().grow(2));
        if (Look.picker(CorePicks.Kind.EFFECT)) row.child(pickButton("pick-effect", lang.ref("items.add-effect"), CorePicks.Kind.EFFECT, name, null).grow(1));
        row.child(Look.danger(Ui.button("fx-clear").label(lang.ref("items.clear-effects"))).disabled(active.isEmpty()).grow(1)
                .onClick(a -> withTarget(a, id, tg -> plugin.itemActions().clearEffects(a.player(), tg))));
        s.child(row);
        if (!Look.picker(CorePicks.Kind.EFFECT)) s.child(Look.small(Ui.text(ctx.text("items.needs-core")).style(Ui.TextStyle.MUTED).maxLines(2)));
    }

    /**
     * +1 min, +5 min, -1 min and infinite for effect row {@code i} (0.5.0); all off for an infinite effect. {@code click}
     * gets the seconds and "make infinite".
     */
    static void durationButtons(Ui.Box r, PanelContext ctx, Object infiniteHint, int i, boolean infinite,
                                java.util.function.BiFunction<Integer, Boolean, Ui.Click> click) {
        for (int d : DurationActions.EFFECT_STEPS)
            r.child(Ui.button("fx-" + (d < 0 ? "m" : "p") + Math.abs(d) + "-" + i).label(ctx.text(d < 0 ? "durations.fx-minus" : "durations.fx-plus", "minutes", Math.abs(d) / 60))
                    .tooltip(ctx.text(infinite && d > 0 ? "durations.fx-set-hint" : d < 0 ? "durations.fx-minus-hint" : "durations.fx-plus-hint", "minutes", Math.abs(d) / 60)).width(34).disabled(infinite && d < 0)
                    .onClick(click.apply(d, false)));
        r.child(Ui.button("fx-inf-" + i).label("∞").tooltip(infiniteHint).width(28).disabled(infinite).onClick(click.apply(0, true)));
    }

    private void enchant(PanelContext ctx, Ui.Section s, ControlState.View v, Player t, String name) {
        Lang lang = plugin.lang();
        UUID id = t.getUniqueId();
        ItemStack held = ItemActions.held(t);
        if (held == null) {
            s.child(Ui.text(ctx.text("items.no-held", "player", name)).style(Ui.TextStyle.MUTED));
            return;
        }
        String itemId = held.getType().getKey().toString();
        String[] itemName = names("ITEM", itemId);
        Ui.Box head = Ui.row().gap(8).child(named(itemName[0], itemName[1], itemId, held.getType()).grow(3));
        if (v.enchant != null) head.child(Ui.text(ctx.text("items.enchant-pending", "enchant", v.enchant.name(), "level", ItemActions.roman(v.enchantLevel))).nowrap().grow(2));
        if (Look.picker(CorePicks.Kind.ENCHANTMENT)) head.child(pickButton("pick-enchant", lang.ref("items.add-enchant"), CorePicks.Kind.ENCHANTMENT, name, held).grow(2));
        s.child(head);
        Ui.Box list = Ui.col().id("enchant-list").gap(1).scrollY(LIST_PX);
        Map<Enchantment, Integer> on = held.getEnchantments();
        if (on.isEmpty()) list.child(Look.small(Ui.text(ctx.text("items.no-enchantments")).style(Ui.TextStyle.MUTED)));
        int i = 0;
        for (Map.Entry<Enchantment, Integer> e : on.entrySet()) {
            if (i == MAX_ROWS) { list.child(Look.small(Ui.text(ctx.text("server.more", "count", on.size() - MAX_ROWS)).style(Ui.TextStyle.MUTED))); break; }
            String eid = ItemActions.id(e.getKey());
            String[] n = names("ENCHANTMENT", eid);
            String english = n[0];
            Ui.Box r = Ui.row().gap(6);
            r.child(named(n[0], n[1], eid, null).grow(3));
            r.child(Ui.text(ItemActions.roman(e.getValue())).nowrap().width(40));
            r.child(Ui.button("ench-rm-" + i++).label(lang.ref("items.remove")).width(70)
                    .onClick(a -> withTarget(a, id, tg -> plugin.itemActions().unenchant(a.player(), tg, eid, english))));
            list.child(r);
        }
        s.child(list);
        if (!Look.picker(CorePicks.Kind.ENCHANTMENT)) s.child(Look.small(Ui.text(ctx.text("items.needs-core")).style(Ui.TextStyle.MUTED).maxLines(2)));
    }

    private void attributes(PanelContext ctx, Ui.Section s, ControlState.View v, Player t) {
        Lang lang = plugin.lang();
        Ui.Select which = Look.inlineChips(Ui.select("attribute", lang.ref("items.attribute")));
        List<String> offered = new ArrayList<>();
        for (ItemActions.AttributeSpec spec : ItemActions.ATTRIBUTES) {
            var a = ItemActions.attribute(spec.id());
            if (a == null || ItemActions.instance(t, a.getValue()) == null) continue;
            offered.add(spec.id());
            which.option(spec.id(), names("ATTRIBUTE", a.getKey())[0]);
        }
        if (offered.isEmpty()) { s.child(Ui.text(ctx.text("items.no-attributes")).style(Ui.TextStyle.MUTED)); return; }
        if (!offered.contains(v.attribute)) { v.attribute = offered.getFirst(); v.attributeValue = Double.NaN; }
        which.value(v.attribute).onChange((x, value) -> {
            if (ItemActions.spec(value) == null) return Result.error("?");
            ControlState.View view = plugin.state().of(x.player().getUniqueId());
            view.attribute = value;
            view.attributeValue = Double.NaN;
            x.refresh();
            return Result.ok();
        });
        s.child(which);
        var a = ItemActions.attribute(v.attribute);
        AttributeInstance inst = ItemActions.instance(t, a.getValue());
        ItemActions.AttributeSpec spec = ItemActions.spec(v.attribute);
        String[] n = names("ATTRIBUTE", a.getKey());
        double base = inst.getBaseValue();
        double value = Double.isNaN(v.attributeValue) ? base : v.attributeValue;
        double shown = Math.clamp(spec.min() + Math.round((value - spec.min()) / spec.step()) * spec.step(), spec.min(), spec.max());
        Ui.Kv kv = Look.valuesRight(Ui.kv()).row(lang.ref("items.base"), WorldActions.fmt(base)).row(lang.ref("detail.default"), WorldActions.fmt(inst.getDefaultValue()))
                .row(lang.ref("items.with-items"), WorldActions.fmt(inst.getValue()));
        s.child(Ui.row().gap(8).children(named(n[0], n[1], a.getKey(), null).grow(2), kv.grow(2),
                Ui.number("attribute-value", lang.ref("items.new-base")).range(spec.min(), spec.max(), spec.step()).value(shown)
                        .onChange((x, typed) -> { plugin.state().of(x.player().getUniqueId()).attributeValue = typed; x.refresh(); return Result.ok(); }).grow(2)));
    }

    private void summon(PanelContext ctx, Ui.Section s, ControlState.View v, Player t, String name) {
        Lang lang = plugin.lang();
        Ui.Box row = Ui.row().gap(8);
        if (v.summon != null) row.child(named(v.summon.name(), v.summon.key(), v.summon.id(), null).grow(3));
        else row.child(Ui.text(ctx.text("items.summon-none")).style(Ui.TextStyle.MUTED).grow(3));
        if (Look.picker(CorePicks.Kind.ENTITY)) row.child(pickButton("pick-entity", lang.ref("items.choose-entity"), CorePicks.Kind.ENTITY, name, null).grow(2));
        s.child(row);
        Ui.Select at = Look.inlineChips(Ui.select("summon-at", lang.ref("items.summon-at")));
        at.option("me", lang.ref("items.at-me"));
        if (!t.getUniqueId().equals(ctx.player().getUniqueId())) at.option("target", ctx.text("items.at-player", "player", name));
        at.value("target".equals(v.summonAt) && !t.getUniqueId().equals(ctx.player().getUniqueId()) ? "target" : "me").onChange((x, value) -> {
            plugin.state().of(x.player().getUniqueId()).summonAt = "target".equals(value) ? "target" : "me";
            x.refresh();
            return Result.ok();
        });
        s.child(Ui.row().gap(8).children(at.grow(2), Look.small(Ui.text(ctx.text("items.summon-note")).style(Ui.TextStyle.MUTED).maxLines(2)).grow(3)));
    }
}
