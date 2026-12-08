package at.esoren.vystormcontrol.difficulty;

import java.lang.reflect.Constructor;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.AttributeModifier;

/**
 * Builds the plugin's attribute modifiers on every supported server. Newer servers (1.21+) take a keyed modifier
 * {@code vystormdifficulty:<attribute>}; Paper 1.20.6 only has the UUID constructor, there the modifier is named
 * {@code vystormdifficulty:<attribute>} with a UUID derived from that name, which Core's
 * {@code compat().gameplay().getModifier/removeModifier(instance, key)} find by that name. Core 0.67.0 has no factory
 * for this (wish for Core: {@code compat().gameplay().modifier(key, amount, operation)}).
 */
final class Modifiers {
    static final String NAMESPACE = "vystormdifficulty";
    private static final Constructor<?> KEYED;
    private static final Object ANY_SLOT;

    static {
        Constructor<?> keyed = null;
        Object any = null;
        try {
            Class<?> group = Class.forName("org.bukkit.inventory.EquipmentSlotGroup");
            any = group.getField("ANY").get(null);
            keyed = AttributeModifier.class.getConstructor(NamespacedKey.class, double.class, AttributeModifier.Operation.class, group);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException oldServer) {
            keyed = null;
        }
        KEYED = keyed;
        ANY_SLOT = any;
    }

    private Modifiers() {}

    static NamespacedKey key(String attribute) { return new NamespacedKey(NAMESPACE, attribute); }

    /** True when the server takes keyed modifiers (1.21 and newer). */
    static boolean keyed() { return KEYED != null; }

    static AttributeModifier create(String attribute, double amount, AttributeModifier.Operation operation) {
        NamespacedKey key = key(attribute);
        if (KEYED != null) {
            try { return (AttributeModifier) KEYED.newInstance(key, amount, operation, ANY_SLOT); }
            catch (ReflectiveOperationException failure) { throw new IllegalStateException("Keyed attribute modifier unavailable", failure); }
        }
        return legacy(key, amount, operation);
    }

    @SuppressWarnings({"deprecation", "removal"})
    private static AttributeModifier legacy(NamespacedKey key, double amount, AttributeModifier.Operation operation) {
        try {
            return new AttributeModifier(UUID.nameUUIDFromBytes(key.toString().getBytes(StandardCharsets.UTF_8)), key.toString(), amount, operation);
        } catch (LinkageError noLegacyConstructor) {
            throw new IllegalStateException("No attribute modifier constructor on this server", noLegacyConstructor);
        }
    }
}
