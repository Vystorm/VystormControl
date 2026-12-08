package at.esoren.vystormcontrol;

import java.util.List;
import java.util.Locale;

/**
 * The pages of the World menu with their own node and the vanilla node of the matching command. A page is usable only
 * with both (the family rule: a node that is set decides, also for an op; one that is not set counts for ops only).
 * Later menus (players, server) add their own sections here.
 */
enum Section {
    RULES("vystormcontrol.world.rules", "minecraft.command.gamerule"),
    TIME("vystormcontrol.world.time", "minecraft.command.time"),
    WEATHER("vystormcontrol.world.weather", "minecraft.command.weather"),
    DIFFICULTY("vystormcontrol.world.difficulty", "minecraft.command.difficulty"),
    BORDER("vystormcontrol.world.border", "minecraft.command.worldborder"),
    SPAWN("vystormcontrol.world.spawn", "minecraft.command.setworldspawn"),
    /** 0.5.0: locate structures and biomes (Place sits on this page with its own nodes, {@link WorldTools#PLACE_NODES}). */
    LOCATE("vystormcontrol.world.locate", "minecraft.command.locate"),
    /** 0.5.0: count and remove entities by type (vanilla /kill with a type selector). */
    ENTITIES("vystormcontrol.world.entities", "minecraft.command.kill"),
    LOG("vystormcontrol.log", null);

    static final String NOTIFY = "vystormcontrol.notify";
    /** Clock stop is the game rule advance_time: the time page's node plus the vanilla gamerule node. */
    static final List<String> CLOCK = List.of(TIME.node, "minecraft.command.gamerule");
    /** The default game mode sits on the spawn page. */
    static final List<String> DEFAULT_GAME_MODE = List.of(SPAWN.node, "minecraft.command.defaultgamemode");

    final String node, vanilla;

    Section(String node, String vanilla) {
        this.node = node;
        this.vanilla = vanilla;
    }

    String key() { return name().toLowerCase(Locale.ROOT); }

    /** Both nodes (or the own node only for pages without a vanilla command). */
    List<String> nodes() { return vanilla == null ? List.of(node) : List.of(node, vanilla); }

    /** The World menu pages, in tab order. */
    static final List<Section> WORLD = List.of(RULES, TIME, WEATHER, DIFFICULTY, BORDER, SPAWN, LOCATE, ENTITIES, LOG);
}
