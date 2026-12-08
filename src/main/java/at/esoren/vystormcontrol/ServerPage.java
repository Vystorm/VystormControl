package at.esoren.vystormcontrol;

import java.util.List;
import java.util.Locale;

/**
 * The pages of the Server menu, in tab order. A page is shown when the viewer may use at least one of its node lists
 * (own node AND vanilla node each); Tick only on servers whose API has the tick manager.
 */
enum ServerPage {
    WHITELIST(List.of(ServerAction.WHITELIST_SWITCH.nodes)),
    BANS(List.of(ServerAction.BANLIST, ServerAction.IP_LIST)),
    SAVES(List.of(ServerAction.SAVE_ALL.nodes, ServerAction.AUTOSAVE_ON.nodes, ServerAction.AUTOSAVE_OFF.nodes)),
    DATAPACKS(List.of(ServerAction.DATAPACK.nodes)),
    TICK(List.of(ServerAction.TICK_FREEZE.nodes)),
    FORCELOAD(List.of(ServerAction.FORCELOAD_ADD.nodes)),
    INFO(List.of(ServerAction.INFO, ServerAction.IDLE.nodes)),
    /** 0.5.0: only on servers whose datapacks have functions. */
    FUNCTIONS(List.of(ServerAction.FUNCTION_RUN.nodes, ServerAction.FUNCTION_SCHEDULE.nodes)),
    BROADCAST(List.of(ServerAction.BROADCAST.nodes));

    /** Any one of these lists opens the page. */
    final List<List<String>> anyOf;

    ServerPage(List<List<String>> anyOf) { this.anyOf = anyOf; }

    String key() { return name().toLowerCase(Locale.ROOT); }

    static ServerPage of(String key) {
        if (key == null) return null;
        for (ServerPage p : values()) if (p.key().equals(key)) return p;
        return null;
    }

    static final String GROUP = "vystormcontrol.server.*";
}
