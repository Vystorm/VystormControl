package at.esoren.vystormcontrol.difficulty;

/**
 * What the plugin keeps about one player (stored in {@code data/players.json}); mutable, read and written on the
 * server thread. Plain fields so Gson stores them as they are.
 */
final class PlayerState {
    /** The chosen profile id, null = the world's base profile. */
    String choice;
    boolean keepInventory;
    boolean keepNotice;
    /** When the profile or keep inventory last changed (epoch millis), 0 = never. */
    long lastChange;
    /** The harder profile the death rules still use after an easier change, until {@link #deathRulesUntil}. */
    String previousChoice;
    long deathRulesUntil;
    /** Keep inventory counts for deaths only from this time on (0 = at once). */
    long keepFrom;
    /** Last damage dealt or taken (memory only). */
    transient long lastCombat;
    transient DifficultyPart.DeathReport lastDeath;
    transient DifficultyPart.KillReport lastKill;
    boolean muted;
    transient String lastRules;
    transient org.bukkit.Location lastArea;

    PlayerState copy() {
        PlayerState s = new PlayerState();
        s.muted = muted; s.keepNotice = keepNotice; s.choice = choice; s.keepInventory = keepInventory; s.lastChange = lastChange; s.previousChoice = previousChoice;
        s.deathRulesUntil = deathRulesUntil; s.keepFrom = keepFrom; s.lastCombat = lastCombat;
        return s;
    }

    boolean empty() { return !muted && choice == null && !keepInventory && lastChange == 0; }
}
