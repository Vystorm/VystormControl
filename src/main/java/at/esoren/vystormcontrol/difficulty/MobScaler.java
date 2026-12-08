package at.esoren.vystormcontrol.difficulty;

import Vystorm.vystorm_core.compat.GameplayCompatInterface;
import Vystorm.vystorm_core.compat.ServerCompatInterface;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Boss;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

/**
 * Mob attributes from the world's base profile: keyed modifiers on max health, speed, follow range and knockback
 * resistance (never base values; transient, so nothing stays on a mob once the plugin is gone), a PDC stamp {@code vystormdifficulty:profile = <id>@<hash>}, and a budgeted sweep
 * that brings loaded mobs up to date after a change. Server thread only.
 */
final class MobScaler {
    /** One attribute the plugin changes. */
    record Attr(String name, Attribute attribute, Setting setting, AttributeModifier.Operation operation) {
        /** The modifier amount for a factor (multiply total: f - 1) or a bonus (added as it is). */
        double amount(double value) { return operation == AttributeModifier.Operation.ADD_NUMBER ? value : value - 1; }
        boolean neutral(double value) { return value == setting.vanilla; }
    }

    static final NamespacedKey STAMP = new NamespacedKey(Modifiers.NAMESPACE, "profile");

    private final GameplayCompatInterface gameplay;
    private final Predicate<LivingEntity> skipped;
    private final List<Attr> attrs = new ArrayList<>();
    private final Attr health;
    private final ArrayDeque<LivingEntity> queue = new ArrayDeque<>();

    /** @param skipped other plugins' own mobs and the configured spawn reasons */
    MobScaler(ServerCompatInterface server, GameplayCompatInterface gameplay, Predicate<LivingEntity> skipped) {
        this.gameplay = gameplay;
        this.skipped = skipped;
        Attr h = add(server, "MAX_HEALTH", "GENERIC_MAX_HEALTH", "max_health", Setting.MOB_HEALTH, AttributeModifier.Operation.MULTIPLY_SCALAR_1);
        add(server, "MOVEMENT_SPEED", "GENERIC_MOVEMENT_SPEED", "movement_speed", Setting.MOB_SPEED, AttributeModifier.Operation.MULTIPLY_SCALAR_1);
        add(server, "FOLLOW_RANGE", "GENERIC_FOLLOW_RANGE", "follow_range", Setting.MOB_FOLLOW_RANGE, AttributeModifier.Operation.MULTIPLY_SCALAR_1);
        add(server, "KNOCKBACK_RESISTANCE", "GENERIC_KNOCKBACK_RESISTANCE", "knockback_resistance", Setting.MOB_KNOCKBACK_BONUS, AttributeModifier.Operation.ADD_NUMBER);
        health = h;
    }

    private Attr add(ServerCompatInterface server, String modern, String legacy, String name, Setting setting, AttributeModifier.Operation op) {
        Attribute attribute = server.attribute(modern, legacy);
        if (attribute == null) return null;
        Attr a = new Attr(name, attribute, setting, op);
        attrs.add(a);
        return a;
    }

    List<Attr> attributes() { return attrs; }

    /** Hostile, not a boss, not a player, not another plugin's own mob. */
    boolean eligible(LivingEntity entity) {
        return entity instanceof Enemy && !(entity instanceof Boss) && !(entity instanceof Player) && !skipped.test(entity);
    }

    /** The stamp on a mob, null when it carries none. */
    static String stamp(LivingEntity entity) {
        PersistentDataContainer pdc = entity.getPersistentDataContainer();
        return pdc.get(STAMP, PersistentDataType.STRING);
    }

    /**
     * Brings one mob to the profile ({@code null} or a neutral profile removes everything). Returns true when it
     * changed something.
     */
    boolean apply(LivingEntity entity, Profile profile) {
        if (!entity.isValid()) return false;
        String current = stamp(entity);
        boolean neutral = profile == null || profile.neutral() || noMobValues(profile) || !eligible(entity);
        if (neutral) {
            if (current == null && !hasAny(entity)) return false;
            remove(entity);
            return true;
        }
        // transient modifiers are not saved with the mob: after a restart the stamp is there but the modifiers are not
        if (profile.stamp().equals(current) && hasAny(entity)) return false;
        double ratio = healthRatio(entity);
        removeModifiers(entity);
        for (Attr a : attrs) {
            double v = profile.get(a.setting());
            if (a.neutral(v)) continue;
            AttributeInstance instance = entity.getAttribute(a.attribute());
            if (instance == null) continue;
            gameplay.addTransientModifier(instance, Modifiers.create(a.name(), a.amount(v), a.operation()));
        }
        restoreHealth(entity, ratio);
        entity.getPersistentDataContainer().set(STAMP, PersistentDataType.STRING, profile.stamp());
        return true;
    }

    private static boolean noMobValues(Profile p) {
        return p.get(Setting.MOB_HEALTH) == 1 && p.get(Setting.MOB_SPEED) == 1 && p.get(Setting.MOB_FOLLOW_RANGE) == 1 && p.get(Setting.MOB_KNOCKBACK_BONUS) == 0;
    }

    /** Removes every modifier and the stamp, keeping the health ratio. */
    void remove(LivingEntity entity) {
        double ratio = healthRatio(entity);
        removeModifiers(entity);
        restoreHealth(entity, ratio);
        entity.getPersistentDataContainer().remove(STAMP);
    }

    private void removeModifiers(LivingEntity entity) {
        for (Attr a : attrs) {
            AttributeInstance instance = entity.getAttribute(a.attribute());
            if (instance != null) gameplay.removeModifier(instance, Modifiers.key(a.name()));
        }
    }

    boolean hasAny(LivingEntity entity) {
        for (Attr a : attrs) {
            AttributeInstance instance = entity.getAttribute(a.attribute());
            if (instance != null && gameplay.getModifier(instance, Modifiers.key(a.name())) != null) return true;
        }
        return false;
    }

    /** The world health factor the entity really carries (1 = none). */
    double healthFactor(LivingEntity entity) {
        if (health == null) return 1;
        AttributeInstance instance = entity.getAttribute(health.attribute());
        if (instance == null) return 1;
        AttributeModifier m = gameplay.getModifier(instance, Modifiers.key(health.name()));
        return m == null ? 1 : 1 + m.getAmount();
    }

    double maxHealth(LivingEntity entity) {
        if (health == null) return entity.getHealth();
        AttributeInstance instance = entity.getAttribute(health.attribute());
        return instance == null ? entity.getHealth() : instance.getValue();
    }

    private double healthRatio(LivingEntity entity) {
        double max = maxHealth(entity);
        return max <= 0 ? 1 : Math.min(1, entity.getHealth() / max);
    }

    private void restoreHealth(LivingEntity entity, double ratio) {
        double max = maxHealth(entity);
        if (max <= 0 || entity.isDead()) return;
        entity.setHealth(Math.max(0.5, Math.min(max, ratio * max)));
    }

    // ---- sweep

    void enqueue(Collection<? extends LivingEntity> entities) { queue.addAll(entities); }

    void enqueue(World world) { queue.addAll(world.getLivingEntities()); }

    int queued() { return queue.size(); }

    /** Works through at most {@code budget} queued mobs; returns how many changed. */
    int sweep(int budget, Function<World, Profile> profileOf) {
        int changed = 0;
        for (int i = 0; i < budget && !queue.isEmpty(); i++) {
            LivingEntity e = queue.poll();
            if (e == null || !e.isValid() || e instanceof Player) continue;
            if (apply(e, profileOf.apply(e.getWorld()))) changed++;
        }
        return changed;
    }

    /** Removes every modifier and stamp from the loaded mobs of the worlds; returns how many mobs had any. */
    int cleanup(Collection<World> worlds) {
        queue.clear();
        int cleaned = 0;
        for (World w : worlds) for (LivingEntity e : w.getLivingEntities()) {
            if (e instanceof Player) continue;
            if (stamp(e) != null || hasAny(e)) { remove(e); cleaned++; }
        }
        return cleaned;
    }
}
