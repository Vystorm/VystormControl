package at.esoren.vystormcontrol;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Menu state of the 0.5.0 entries per admin (pure; server thread), kept in {@link ControlState.View#entries}: the
 * player page forms (teleport to a spot, spread players, transfer), the World pages Locate (with Place) and Entities,
 * and the Server pages Functions and Broadcast. The player forms belong to one target and are reset when the page
 * shows another player.
 */
final class EntryState {
    /** The player the player forms were filled for. */
    UUID formTarget;

    // ---- teleport to a spot: world and the typed "x y z" (empty = not chosen yet, the admin's position is offered)
    String spotWorld, spotText = "";

    // ---- spread players: who (UUID -> name), the centre ("me" or a picked spot) and the two distances
    final Map<UUID, String> spread = new LinkedHashMap<>();
    String spreadWorld;
    boolean spreadPicked;
    double spreadX, spreadZ;
    int spreadDistance = 5, spreadRange = 50;

    // ---- transfer: the chosen target of the config list (its key)
    String transfer;

    // ---- Locate and Place (World menu)
    String locateKind = "structure", locateSearch = "", locateChoice, placeChoice;
    /** The last search: its text line and where it found something (world, x, y, z), or null. */
    String locateResult;
    String foundWorld;
    double foundX, foundY, foundZ;
    boolean found, searching;
    String lastSearch;
    long searchedAt;
    boolean expandBiome;
    final Map<UUID, org.bukkit.Location> retrySpots = new LinkedHashMap<>();
    final Map<UUID, String> retryNames = new LinkedHashMap<>();
    /** Place: at the admin's position ("me") or at a picked spot. */
    boolean placePicked;
    String placeWorld;
    int placeX, placeY, placeZ;

    // ---- Entities (World menu)
    final Set<String> entityTypes = new LinkedHashSet<>();
    String entitySearch = "";
    /** 0 = the whole world (loaded chunks), otherwise a radius around the admin. */
    int entityRadius = 64;
    boolean entityProtected;

    // ---- Functions and Broadcast (Server menu)
    String functionSearch = "", function;
    boolean schedule;
    int scheduleSeconds = 60;
    String broadcastText = "", broadcastKind = "title", broadcastTo = "all";

    /** Shows another player: the player forms belong to the old one and are dropped. */
    void target(UUID id) {
        if (id == null || id.equals(formTarget)) return;
        formTarget = id;
        spotWorld = null;
        spotText = "";
        spread.clear();
        retrySpots.clear();
        retryNames.clear();
        spreadPicked = false;
        spreadWorld = null;
        transfer = null;
    }
}
