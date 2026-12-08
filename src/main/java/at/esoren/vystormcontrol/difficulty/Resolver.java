package at.esoren.vystormcontrol.difficulty;

import java.util.Locale;
import java.util.Set;
import java.util.function.Function;

/** Which profile applies to a player at one place: region override, own choice or the world's base profile. */
final class Resolver {
    /** The region attribute value that makes a peaceful zone. */
    static final String PEACEFUL = "peaceful";
    /** The Core region attribute other plugins set (Vystorm Protect convention). */
    static final String ATTRIBUTE = "difficulty";

    enum Source { PEACEFUL, REGION, PLAYER, WORLD;
        String id() { return name().toLowerCase(Locale.ROOT); }
    }

    record Effective(Profile profile, Source source) {
        boolean peaceful() { return source == Source.PEACEFUL; }
    }

    private Resolver() {}

    /**
     * @param worldBase   the world's base profile (never null)
     * @param allowed     profiles players may choose in that world; WorldSettings.ALL = every profile
     * @param regionValue the {@code difficulty} attribute of the highest region that sets it, null when none
     * @param choice      the player's own choice, null when none
     * @param lookup      profile by id, null for an unknown id
     * @param choiceOn    player choice switched on
     * @param regionsOn   region overrides switched on
     */
    static Effective effective(Profile worldBase, Set<String> allowed, String regionValue, Profile choice,
                               Function<String, Profile> lookup, boolean choiceOn, boolean regionsOn) {
        if (regionsOn && regionValue != null && !regionValue.isBlank()) {
            String value = regionValue.trim().toLowerCase(Locale.ROOT);
            if (value.equals(PEACEFUL)) return new Effective(Profile.vanilla(), Source.PEACEFUL);
            Profile forced = lookup.apply(value);
            if (forced != null) return new Effective(forced, Source.REGION);
        }
        if (choiceOn && choice != null && allowed(allowed, choice.id)) return new Effective(choice, Source.PLAYER);
        return new Effective(worldBase, Source.WORLD);
    }

    static boolean allowed(Set<String> allowed, String id) { return allowed == null || allowed.equals(WorldSettings.ALL) || allowed.contains(id); }
}
