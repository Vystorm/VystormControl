package at.esoren.vystormcontrol;

import java.util.List;

/**
 * The actions of the Server menu with their own node and the vanilla node of the matching command (the family rule of
 * {@code missing}: a node that is set decides, also for an op; one that is not set counts for ops only). Op, deop,
 * stop and reload are never actions. {@code danger} actions always ask once more, and Core's runner refuses them on
 * the server without the confirmed call.
 */
enum ServerAction {
    WHITELIST_SWITCH("whitelist.switch", false, ServerAction.WHITELIST, ServerAction.WHITELIST_CMD),
    WHITELIST_ENFORCE("whitelist.enforce", false, ServerAction.WHITELIST, ServerAction.WHITELIST_CMD),
    WHITELIST_ADD("whitelist.add", false, ServerAction.WHITELIST, ServerAction.WHITELIST_CMD),
    WHITELIST_REMOVE("whitelist.remove", false, ServerAction.WHITELIST, ServerAction.WHITELIST_CMD),
    BAN_PARDON("ban.pardon", false, "vystormcontrol.moderation.pardon", "minecraft.command.pardon"),
    BAN_EXPIRY("ban.expiry", false, "vystormcontrol.moderation.ban", "minecraft.command.ban"),
    /** IP bans: their own node, always confirmed, the address is never shown in full. */
    IP_PARDON("ban.pardon-ip", true, ServerAction.IP, "minecraft.command.pardon-ip"),
    IP_EXPIRY("ban.expiry-ip", true, ServerAction.IP, "minecraft.command.ban-ip"),
    SAVE_ALL("save.all", false, ServerAction.SAVE, "minecraft.command.save-all"),
    AUTOSAVE_ON("save.auto-on", false, ServerAction.SAVE, "minecraft.command.save-on"),
    AUTOSAVE_OFF("save.auto-off", false, ServerAction.SAVE, "minecraft.command.save-off"),
    /** Enabling or disabling a datapack reloads every datapack of the server. */
    DATAPACK("datapack.toggle", true, "vystormcontrol.server.datapack", "minecraft.command.datapack"),
    TICK_FREEZE("tick.freeze", false, ServerAction.TICK, ServerAction.TICK_CMD),
    TICK_STEP("tick.step", false, ServerAction.TICK, ServerAction.TICK_CMD),
    TICK_RATE("tick.rate", false, ServerAction.TICK, ServerAction.TICK_CMD),
    /** Runs the game as fast as the machine can for a while: heavy, so it asks. */
    TICK_SPRINT("tick.sprint", true, ServerAction.TICK, ServerAction.TICK_CMD),
    FORCELOAD_ADD("forceload.add", false, ServerAction.FORCELOAD, ServerAction.FORCELOAD_CMD),
    FORCELOAD_AREA("forceload.area", true, ServerAction.FORCELOAD, ServerAction.FORCELOAD_CMD),
    FORCELOAD_REMOVE("forceload.remove", false, ServerAction.FORCELOAD, ServerAction.FORCELOAD_CMD),
    FORCELOAD_CLEAR("forceload.clear", true, ServerAction.FORCELOAD, ServerAction.FORCELOAD_CMD),
    IDLE("idle.set", false, "vystormcontrol.server.idle", "minecraft.command.setidletimeout"),
    /** 0.5.0: a datapack function now or later (vanilla /function and /schedule); always asks. */
    FUNCTION_RUN("function.run", true, ServerAction.FUNCTION, "minecraft.command.function"),
    FUNCTION_SCHEDULE("function.schedule", true, ServerAction.FUNCTION, "minecraft.command.schedule"),
    /** 0.5.0: a title, subtitle or action bar line; asks when it goes to all players (the preview decides). */
    BROADCAST("broadcast.send", false, "vystormcontrol.server.broadcast", "minecraft.command.title");

    static final String WHITELIST = "vystormcontrol.moderation.whitelist", WHITELIST_CMD = "minecraft.command.whitelist",
            IP = "vystormcontrol.moderation.ip", SAVE = "vystormcontrol.server.save", TICK = "vystormcontrol.server.tick",
            TICK_CMD = "minecraft.command.tick", FORCELOAD = "vystormcontrol.server.forceload", FORCELOAD_CMD = "minecraft.command.forceload",
            FUNCTION = "vystormcontrol.server.function";

    /** Seeing the ban list (players). */
    static final List<String> BANLIST = List.of("vystormcontrol.moderation.banlist", "minecraft.command.banlist");
    /** Seeing the IP bans (masked) on the ban list page. */
    static final List<String> IP_LIST = List.of(IP, "minecraft.command.banlist");
    static final List<String> INFO = List.of("vystormcontrol.server.info");
    static final List<String> SEED = List.of("vystormcontrol.server.seed", "minecraft.command.seed");

    final String id;
    final boolean danger;
    final List<String> nodes;

    ServerAction(String id, boolean danger, String... nodes) {
        this.id = id;
        this.danger = danger;
        this.nodes = List.of(nodes);
    }

    static ServerAction byId(String id) {
        for (ServerAction a : values()) if (a.id.equals(id)) return a;
        return null;
    }
}
