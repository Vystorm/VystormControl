package at.esoren.vystormcontrol.difficulty;

/**
 * The rules for changing one's own difficulty. Harder (or equal) applies at once; easier, and switching keep
 * inventory on, only after the cooldown since the last change and never right after combat. After an easier change
 * the death rules keep the harder profile for a while, so a player cannot switch down to keep the items of a death
 * that is about to happen.
 */
final class Switching {
    record Rules(long cooldownMillis, long combatMillis, long deathDelayMillis) {
        static final Rules DEFAULT = new Rules(30 * 60_000L, 15_000L, 30 * 60_000L);
    }

    enum Outcome { OK, SAME, COOLDOWN, COMBAT }

    record Decision(Outcome outcome, long waitMillis) {
        static final Decision OK = new Decision(Outcome.OK, 0), SAME = new Decision(Outcome.SAME, 0);
        boolean allowed() { return outcome == Outcome.OK; }
    }

    private Switching() {}

    /** Whether the player may go from {@code from} to {@code to} now. */
    static Decision profile(PlayerState s, Profile from, Profile to, long now, Rules rules, boolean bypass) {
        if (from != null && to.id.equals(from.id)) return Decision.SAME;
        if (bypass || from == null || !to.easierThan(from)) return Decision.OK;
        return easier(s, now, rules);
    }

    /** Whether keep inventory may be switched to {@code on} now (off is always allowed). */
    static Decision keepInventory(PlayerState s, boolean on, long now, Rules rules, boolean bypass) {
        if (s.keepInventory == on) return Decision.SAME;
        if (bypass || !on) return Decision.OK;
        return easier(s, now, rules);
    }

    private static Decision easier(PlayerState s, long now, Rules rules) {
        long combat = s.lastCombat == 0 ? 0 : s.lastCombat + rules.combatMillis() - now;
        if (combat > 0) return new Decision(Outcome.COMBAT, combat);
        long cooldown = s.lastChange == 0 ? 0 : s.lastChange + rules.cooldownMillis() - now;
        if (cooldown > 0) return new Decision(Outcome.COOLDOWN, cooldown);
        return Decision.OK;
    }

    /** Applies a change that {@link #profile} allowed; {@code to == null} means "back to the world's base profile". */
    static void applyProfile(PlayerState s, Profile from, Profile to, String toChoice, long now, Rules rules) {
        boolean first = s.lastChange == 0;
        if (from != null && to.easierThan(from) && !first) {
            // keep the hardest profile of a running delay
            if (s.previousChoice == null || now >= s.deathRulesUntil) s.previousChoice = from.id;
            s.deathRulesUntil = now + rules.deathDelayMillis();
        } else if (from == null || !to.easierThan(from)) {
            s.previousChoice = null;
            s.deathRulesUntil = 0;
        }
        s.choice = toChoice;
        s.lastChange = Math.max(1, now);   // 0 means "never changed"
    }

    static void applyKeepInventory(PlayerState s, boolean on, long now, Rules rules) {
        boolean first = s.lastChange == 0;
        s.keepInventory = on;
        s.keepFrom = on && !first ? now + rules.deathDelayMillis() : 0;
        s.lastChange = Math.max(1, now);   // 0 means "never changed"
    }

    /** The profile id the death rules use now: the harder previous one during the delay, else the choice. */
    static String deathChoice(PlayerState s, long now) {
        return s.previousChoice != null && now < s.deathRulesUntil ? s.previousChoice : s.choice;
    }

    /** True when the death rules are still on the harder profile. */
    static boolean deathDelayed(PlayerState s, long now) { return s.previousChoice != null && now < s.deathRulesUntil; }

    /** Whether keep inventory counts for a death now. */
    static boolean keepsOnDeath(PlayerState s, long now) { return s.keepInventory && now >= s.keepFrom; }
}
