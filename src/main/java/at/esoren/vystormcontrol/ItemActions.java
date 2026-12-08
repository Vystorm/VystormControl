package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.actions.ActionPreview;
import Vystorm.vystorm_core.actions.ActionResult;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.bukkit.Keyed;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.command.CommandSender;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/**
 * The 0.4.0 actions of the player page: give item, effects (add, remove one, clear all), enchant the held item (add
 * within the enchantment's own rules, remove), attribute base values and summon one entity. Same path as every other
 * Control action: an {@link ActionPreview} with the vanilla command of the running version, run by Core's action
 * runner (permission check again, confirm, log line with before and after, staff note).
 * <p>
 * Everything is reached through the Bukkit API; the registry objects (effect types, enchantments, attributes, entity
 * types) are looked up by id through the {@code org.bukkit.Registry} fields by name, because those fields and the
 * attribute type differ between Paper 1.20.6, Spigot 26.x and Paper/Purpur 26.x. No method is called on an
 * {@link Attribute} or an {@link EntityType} (enum on 1.20.6, interface later). Server thread.
 */
final class ItemActions {
    /** More than this many stacks ask once more (design 3.3). */
    static final int FREE_STACKS = 10;
    /** The item picker's amount limit: one full inventory of stacks of 64. */
    static final int MAX_GIVE = 36 * 64;
    static final int MAX_EFFECT_SECONDS = 1_000_000;

    /**
     * The attributes the form offers: short id, lowest and highest base value and the step of the number field. Ids
     * without {@code generic.}/{@code player.} (26.x); 1.20.6 ids are found with those prefixes.
     */
    record AttributeSpec(String id, double min, double max, double step) {}

    static final List<AttributeSpec> ATTRIBUTES = List.of(
            new AttributeSpec("max_health", 1, 1024, 1),
            new AttributeSpec("movement_speed", 0, 1, 0.01),
            new AttributeSpec("attack_damage", 0, 2048, 0.5),
            new AttributeSpec("attack_speed", 0, 1024, 0.5),
            new AttributeSpec("armor", 0, 30, 1),
            new AttributeSpec("knockback_resistance", 0, 1, 0.05),
            new AttributeSpec("scale", 0.0625, 16, 0.0625),
            new AttributeSpec("block_interaction_range", 0, 64, 0.5));

    private final FullMode plugin;

    ItemActions(FullMode plugin) { this.plugin = plugin; }

    private String t(CommandSender viewer, String key, Object... args) { return plugin.lang().plain(viewer, key, args); }

    private ActionPreview.Builder preview(PlayerAction a, String target) {
        ActionPreview.Builder b = ActionPreview.builder(a.id).target(target).confirm(a.danger);
        for (String n : a.nodes) b.permission(n);
        if (plugin.staffNote()) b.notify(Section.NOTIFY);
        return b;
    }

    private ActionResult run(CommandSender actor, ActionPreview p, boolean confirmed, UUID target, Supplier<ActionResult> action) {
        ActionResult r = plugin.core().admin().actions().run(plugin.owner(), actor, p, confirmed, action);
        if (r.isOk() && actor instanceof Player admin) plugin.used(admin, Catalog.ofAction(p.id()), target == null ? "" : target.toString(), p.target());
        return r;
    }

    private ActionResult offline(CommandSender actor, String name) { return ActionResult.failed(t(actor, "player.refused.offline", "player", name)); }

    // ---- registry lookups (by field name, see the class comment)

    /**
     * How registry objects are found (a seam: unit tests must not start Bukkit's registries, whose failed static init
     * breaks every later test in the same JVM).
     */
    static volatile java.util.function.BiFunction<String, String[], Object> registry = ItemActions::reflect;

    /** The registry object with this id from the first of the named {@code org.bukkit.Registry} fields that knows it. */
    static Object lookup(String id, String... fields) { return registry.apply(id, fields); }

    private static Object reflect(String id, String[] fields) {
        NamespacedKey key = id == null ? null : NamespacedKey.fromString(id.toLowerCase(Locale.ROOT));
        if (key == null) return null;
        for (String f : fields) {
            try {
                if (Registry.class.getField(f).get(null) instanceof Registry<?> r) {
                    Keyed v = r.get(key);
                    if (v != null) return v;
                }
            } catch (ReflectiveOperationException | RuntimeException | LinkageError missing) { /* next field */ }
        }
        return null;
    }

    static PotionEffectType effectType(String id) { return lookup(id, "EFFECT", "MOB_EFFECT") instanceof PotionEffectType t ? t : null; }

    static Enchantment enchantment(String id) { return lookup(id, "ENCHANTMENT") instanceof Enchantment e ? e : null; }

    static EntityType entityType(String id) { return lookup(id, "ENTITY_TYPE") instanceof EntityType e ? e : null; }

    /** The attribute of a short id with the full id this server uses ({@code minecraft:generic.max_health} on 1.20.6), or null. */
    static Map.Entry<String, Object> attribute(String shortId) {
        for (String id : List.of(shortId, "generic." + shortId, "player." + shortId)) {
            Object a = lookup("minecraft:" + id, "ATTRIBUTE");
            if (a != null) return Map.entry("minecraft:" + id, a);
        }
        return null;
    }

    /** A player's instance of an attribute found by {@link #attribute} (a seam for the same reason as {@link #registry}). */
    static volatile java.util.function.BiFunction<Player, Object, AttributeInstance> instances = (t, a) -> a instanceof Attribute at ? t.getAttribute(at) : null;

    static AttributeInstance instance(Player t, Object attribute) { return attribute == null ? null : instances.apply(t, attribute); }

    static AttributeSpec spec(String shortId) {
        for (AttributeSpec s : ATTRIBUTES) if (s.id().equals(shortId)) return s;
        return null;
    }

    static String id(Keyed k) { return k.getKey().toString(); }

    static String shortId(String id) { return id != null && id.startsWith("minecraft:") ? id.substring(10) : id; }

    /** "Speed" from {@code minecraft:speed} when no better name is known. */
    static String pretty(String id) {
        String s = shortId(id);
        if (s == null) return "-";
        int dot = s.lastIndexOf('.');
        if (dot >= 0) s = s.substring(dot + 1);
        StringBuilder n = new StringBuilder();
        for (String w : s.split("_")) if (!w.isEmpty()) n.append(n.isEmpty() ? "" : " ").append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        return n.toString();
    }

    static String roman(int level) { return level >= 1 && level <= PlayerMenu.ROMAN.length ? PlayerMenu.ROMAN[level - 1] : Integer.toString(level); }

    /** "3:00", "1:02:05" or "∞" for effect durations (seconds, -1 = infinite). */
    static String time(int seconds) {
        if (seconds < 0) return "∞";
        int h = seconds / 3600, m = seconds / 60 % 60, s = seconds % 60;
        return h > 0 ? h + ":" + String.format(Locale.ROOT, "%02d:%02d", m, s) : m + ":" + String.format(Locale.ROOT, "%02d", s);
    }

    static boolean empty(ItemStack i) { return i == null || i.getAmount() <= 0 || i.getType().name().endsWith("AIR"); }

    // ---- give

    /** Stacks of {@code item} that make {@code amount}. */
    static List<ItemStack> stacks(ItemStack item, int amount) {
        List<ItemStack> out = new ArrayList<>();
        int max = Math.max(1, item.getMaxStackSize());
        for (int left = amount; left > 0; left -= max) {
            ItemStack s = item.clone();
            s.setAmount(Math.min(max, left));
            out.add(s);
        }
        return out;
    }

    static int stackCount(ItemStack item, int amount) { return (amount + Math.max(1, item.getMaxStackSize()) - 1) / Math.max(1, item.getMaxStackSize()); }

    /** How many items like this one the player carries. */
    static int carried(Player t, ItemStack like) {
        int n = 0;
        for (ItemStack i : t.getInventory().getContents()) if (!empty(i) && i.isSimilar(like)) n += i.getAmount();
        return n;
    }

    ActionPreview givePreview(CommandSender viewer, Player t, String id, String name, ItemStack item, int amount) {
        int stacks = stackCount(item, amount);
        boolean data = item.hasItemMeta() && !item.isSimilar(new ItemStack(item.getType()));
        return preview(PlayerAction.GIVE, t.getName())
                .text(t(viewer, "items.action.give", "player", t.getName(), "count", amount, "item", name, "stacks", stacks))
                .apiCall(t.getName() + ".getInventory().addItem(" + shortId(id) + " x" + amount + ")")
                .command("/give " + t.getName() + " " + id + " " + amount)
                .commandNote(data ? t(viewer, "items.cmd-note.give-data") : "")
                .confirm(stacks > FREE_STACKS)
                .change(carried(t, item), carried(t, item) + amount).build();
    }

    ActionResult give(CommandSender actor, Player t, String id, String name, ItemStack item, int amount, boolean confirmed) {
        if (!t.isOnline()) return offline(actor, t.getName());
        if (item == null || empty(item)) return ActionResult.failed(t(actor, "items.refused.no-item"));
        if (amount < 1 || amount > MAX_GIVE) return ActionResult.failed(t(actor, "items.refused.amount", "max", MAX_GIVE));
        ItemStack one = item.clone();
        one.setAmount(1);
        int before = carried(t, one);
        return run(actor, givePreview(actor, t, id, name, one, amount), confirmed, t.getUniqueId(), () -> {
            Map<Integer, ItemStack> left = t.getInventory().addItem(stacks(one, amount).toArray(ItemStack[]::new));
            int dropped = 0;
            Location at = t.getLocation();
            for (ItemStack rest : left.values()) {   // like vanilla /give: what does not fit lands at the player's feet
                dropped += rest.getAmount();
                if (at.getWorld() != null) at.getWorld().dropItemNaturally(at, rest);
            }
            int after = carried(t, one);
            String msg = dropped > 0 ? t(actor, "items.done.give-dropped", "count", amount - dropped, "dropped", dropped) : t(actor, "items.done.give", "count", amount);
            return ActionResult.ok(msg, before, after);
        });
    }

    // ---- effects

    ActionPreview effectPreview(CommandSender viewer, Player t, String id, String name, int level, int seconds) {
        String time = seconds < 0 ? "infinite" : Integer.toString(seconds);
        PotionEffectType type = effectType(id);
        PotionEffect now = type == null ? null : t.getPotionEffect(type);
        return preview(PlayerAction.EFFECT, t.getName())
                .text(t(viewer, "items.action.effect", "player", t.getName(), "effect", name, "level", roman(level), "time", time(seconds)))
                .apiCall(t.getName() + ".addPotionEffect(" + shortId(id) + ", " + (seconds < 0 ? "infinite" : seconds * 20 + " ticks") + ", amplifier " + (level - 1) + ")")
                .command("/effect give " + t.getName() + " " + id + " " + time + " " + (level - 1))
                .change(now == null ? "-" : roman(now.getAmplifier() + 1), roman(level)).build();
    }

    ActionResult addEffect(CommandSender actor, Player t, String id, String name, int level, int seconds) {
        if (!t.isOnline()) return offline(actor, t.getName());
        PotionEffectType type = effectType(id);
        if (type == null) return ActionResult.failed(t(actor, "items.refused.unknown", "id", id));
        if (level < 1 || level > 255) return ActionResult.failed(t(actor, "items.refused.level", "max", 255));
        if (seconds == 0 || seconds < -1 || seconds > MAX_EFFECT_SECONDS) return ActionResult.failed(t(actor, "items.refused.duration"));
        PotionEffect before = t.getPotionEffect(type);
        return run(actor, effectPreview(actor, t, id, name, level, seconds), false, t.getUniqueId(), () -> {
            t.addPotionEffect(new PotionEffect(type, seconds < 0 ? -1 : seconds * 20, level - 1));
            PotionEffect now = t.getPotionEffect(type);
            if (now == null || now.getAmplifier() != level - 1) return ActionResult.failed(t(actor, "items.refused.stronger"));
            return ActionResult.ok(t(actor, "action.done"), before == null ? "-" : roman(before.getAmplifier() + 1), roman(level));
        });
    }

    ActionPreview removeEffectPreview(CommandSender viewer, Player t, String id, String name) {
        return preview(PlayerAction.EFFECT, t.getName()).text(t(viewer, "items.action.effect-remove", "player", t.getName(), "effect", name))
                .apiCall(t.getName() + ".removePotionEffect(" + shortId(id) + ")").command("/effect clear " + t.getName() + " " + id)
                .change(name, "-").build();
    }

    ActionResult removeEffect(CommandSender actor, Player t, String id, String name) {
        if (!t.isOnline()) return offline(actor, t.getName());
        PotionEffectType type = effectType(id);
        if (type == null || t.getPotionEffect(type) == null) return ActionResult.failed(t(actor, "items.refused.no-effect", "effect", name));
        return run(actor, removeEffectPreview(actor, t, id, name), false, t.getUniqueId(), () -> {
            t.removePotionEffect(type);
            return t.getPotionEffect(type) == null ? ActionResult.ok(t(actor, "action.done"), name, "-") : ActionResult.failed(t(actor, "player.refused.server"));
        });
    }

    ActionPreview clearEffectsPreview(CommandSender viewer, Player t) {
        int n = t.getActivePotionEffects().size();
        return preview(PlayerAction.EFFECT, t.getName()).text(t(viewer, "items.action.effect-clear", "player", t.getName(), "count", n))
                .apiCall(t.getName() + ".removePotionEffect(each active)").command("/effect clear " + t.getName()).change(n, 0).build();
    }

    ActionResult clearEffects(CommandSender actor, Player t) {
        if (!t.isOnline()) return offline(actor, t.getName());
        int before = t.getActivePotionEffects().size();
        if (before == 0) return ActionResult.failed(t(actor, "items.refused.no-effects", "player", t.getName()));
        return run(actor, clearEffectsPreview(actor, t), false, t.getUniqueId(), () -> {
            for (PotionEffect e : List.copyOf(t.getActivePotionEffects())) t.removePotionEffect(e.getType());
            int after = t.getActivePotionEffects().size();
            return after == 0 ? ActionResult.ok(t(actor, "action.done"), before, 0) : ActionResult.failed(t(actor, "player.refused.server"));
        });
    }

    // ---- enchant the held item

    static ItemStack held(Player t) {
        ItemStack i = t.getInventory().getItemInMainHand();
        return empty(i) ? null : i;
    }

    /** Why this enchantment cannot go on the item at this level (vanilla /enchant's own rules), or null. */
    String enchantRefusal(CommandSender actor, ItemStack item, Enchantment e, int level) {
        if (item == null) return t(actor, "items.refused.no-held");
        if (!e.canEnchantItem(item)) return t(actor, "items.refused.not-applicable");
        if (level < 1 || level > e.getMaxLevel()) return t(actor, "items.refused.level", "max", e.getMaxLevel());
        for (Enchantment other : item.getEnchantments().keySet())
            if (!other.equals(e) && (e.conflictsWith(other) || other.conflictsWith(e))) return t(actor, "items.refused.conflict", "other", pretty(id(other)));
        return null;
    }

    ActionPreview enchantPreview(CommandSender viewer, Player t, String id, String name, int level) {
        ItemStack item = held(t);
        Enchantment e = enchantment(id);
        int now = item == null || e == null ? 0 : item.getEnchantmentLevel(e);
        return preview(PlayerAction.ENCHANT, t.getName())
                .text(t(viewer, "items.action.enchant", "player", t.getName(), "enchant", name, "level", roman(level), "item", item == null ? "-" : pretty(item.getType().getKey().toString())))
                .apiCall(t.getName() + ".getItemInMainHand().addEnchantment(" + shortId(id) + ", " + level + ")")
                .command("/enchant " + t.getName() + " " + id + " " + level)
                .commandNote(now > 0 ? t(viewer, "items.cmd-note.enchant-replace") : "")
                .change(now == 0 ? "-" : roman(now), roman(level)).build();
    }

    ActionResult enchant(CommandSender actor, Player t, String id, String name, int level) {
        if (!t.isOnline()) return offline(actor, t.getName());
        Enchantment e = enchantment(id);
        if (e == null) return ActionResult.failed(t(actor, "items.refused.unknown", "id", id));
        ItemStack item = held(t);
        String why = enchantRefusal(actor, item, e, level);
        if (why != null) return ActionResult.failed(why);
        int before = item.getEnchantmentLevel(e);
        return run(actor, enchantPreview(actor, t, id, name, level), false, t.getUniqueId(), () -> {
            ItemStack now = held(t);
            String again = enchantRefusal(actor, now, e, level);
            if (again != null) return ActionResult.failed(again);
            ItemStack copy = now.clone();
            copy.addEnchantment(e, level);
            t.getInventory().setItemInMainHand(copy);
            int after = held(t) == null ? 0 : held(t).getEnchantmentLevel(e);
            return after == level ? ActionResult.ok(t(actor, "action.done"), before == 0 ? "-" : roman(before), roman(after)) : ActionResult.failed(t(actor, "player.refused.server"));
        });
    }

    ActionPreview unenchantPreview(CommandSender viewer, Player t, String id, String name) {
        ItemStack item = held(t);
        Enchantment e = enchantment(id);
        int now = item == null || e == null ? 0 : item.getEnchantmentLevel(e);
        return preview(PlayerAction.ENCHANT, t.getName()).text(t(viewer, "items.action.unenchant", "player", t.getName(), "enchant", name))
                .apiCall(t.getName() + ".getItemInMainHand().removeEnchantment(" + shortId(id) + ")").command(null)
                .commandNote(t(viewer, "items.cmd-note.unenchant")).change(now == 0 ? "-" : roman(now), "-").build();
    }

    ActionResult unenchant(CommandSender actor, Player t, String id, String name) {
        if (!t.isOnline()) return offline(actor, t.getName());
        Enchantment e = enchantment(id);
        ItemStack item = held(t);
        if (e == null || item == null || item.getEnchantmentLevel(e) == 0) return ActionResult.failed(t(actor, "items.refused.not-enchanted", "enchant", name));
        int before = item.getEnchantmentLevel(e);
        return run(actor, unenchantPreview(actor, t, id, name), false, t.getUniqueId(), () -> {
            ItemStack copy = held(t);
            if (copy == null) return ActionResult.failed(t(actor, "items.refused.no-held"));
            copy = copy.clone();
            copy.removeEnchantment(e);
            t.getInventory().setItemInMainHand(copy);
            return held(t) != null && held(t).getEnchantmentLevel(e) == 0 ? ActionResult.ok(t(actor, "action.done"), roman(before), "-") : ActionResult.failed(t(actor, "player.refused.server"));
        });
    }

    // ---- attributes

    ActionPreview attributePreview(CommandSender viewer, Player t, String shortId, String name, double value) {
        Map.Entry<String, Object> a = attribute(shortId);
        String full = a == null ? "minecraft:" + shortId : a.getKey();
        AttributeInstance inst = a == null ? null : ItemActions.instance(t, a.getValue());
        return preview(PlayerAction.ATTRIBUTE, t.getName())
                .text(t(viewer, "items.action.attribute", "player", t.getName(), "attribute", name, "before", inst == null ? "-" : WorldActions.fmt(inst.getBaseValue()), "after", WorldActions.fmt(value)))
                .apiCall(t.getName() + ".getAttribute(" + shortId(full).toUpperCase(Locale.ROOT).replace('.', '_') + ").setBaseValue(" + WorldActions.fmt(value) + ")")
                .command("/attribute " + t.getName() + " " + full + " base set " + WorldActions.fmt(value))
                .change(inst == null ? "-" : WorldActions.fmt(inst.getBaseValue()), WorldActions.fmt(value)).build();
    }

    ActionResult attribute(CommandSender actor, Player t, String shortId, String name, double value) {
        if (!t.isOnline()) return offline(actor, t.getName());
        AttributeSpec spec = spec(shortId);
        Map.Entry<String, Object> a = attribute(shortId);
        AttributeInstance inst = a == null ? null : ItemActions.instance(t, a.getValue());
        if (spec == null || inst == null) return ActionResult.failed(t(actor, "items.refused.unknown", "id", shortId));
        if (Double.isNaN(value) || value < spec.min() || value > spec.max())
            return ActionResult.failed(t(actor, "items.refused.range", "min", WorldActions.fmt(spec.min()), "max", WorldActions.fmt(spec.max())));
        double before = inst.getBaseValue();
        return run(actor, attributePreview(actor, t, shortId, name, value), false, t.getUniqueId(), () -> {
            inst.setBaseValue(value);
            double now = inst.getBaseValue();
            return Math.abs(now - value) < 1e-9 ? ActionResult.ok(t(actor, "action.done"), WorldActions.fmt(before), WorldActions.fmt(now)) : ActionResult.failed(t(actor, "player.refused.server"));
        });
    }

    // ---- summon

    /** Where the entity appears: at the admin ("me") or at the target player ("target"). */
    static Location spot(Player admin, Player target, String at) {
        return ("target".equals(at) && target != null ? target.getLocation() : admin.getLocation()).clone();
    }

    ActionPreview summonPreview(Player viewer, Player t, String id, String name, String at) {
        Location l = spot(viewer, t, at);
        String world = l.getWorld() == null ? "-" : l.getWorld().getName();
        String pos = PlayerActions.at(l);
        String command = l.getWorld() == null ? "/summon " + id + " " + pos : plugin.actions().in(l.getWorld(), "summon " + id + " " + pos);
        return preview(PlayerAction.SUMMON, t.getName())
                .text(t(viewer, "items.action.summon", "entity", name, "position", pos, "world", world))
                .apiCall(world + ".spawnEntity(" + pos.replace(' ', ',') + ", " + shortId(id).toUpperCase(Locale.ROOT) + ")")
                .command(command).world(world).change("", name).build();
    }

    ActionResult summon(Player actor, Player t, String id, String name, String at) {
        if (t != null && "target".equals(at) && !t.isOnline()) return offline(actor, t.getName());
        EntityType type = entityType(id);
        if (type == null) return ActionResult.failed(t(actor, "items.refused.unknown", "id", id));
        Location l = spot(actor, t, at);
        if (l.getWorld() == null) return ActionResult.failed(t(actor, "player.refused.server"));
        Player shown = t == null ? actor : t;
        return run(actor, summonPreview(actor, shown, id, name, at), false, shown.getUniqueId(), () -> {
            Entity e = l.getWorld().spawnEntity(l, type);
            return e != null && e.isValid() ? ActionResult.ok(t(actor, "items.done.summon", "entity", name), "", PlayerActions.at(e.getLocation()))
                    : ActionResult.failed(t(actor, "items.refused.summon"));
        });
    }
}
