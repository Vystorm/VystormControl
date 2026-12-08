package at.esoren.vystormcontrol.difficulty;

import Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderInterface;
import Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderNamespace;
import java.util.List;
import org.bukkit.entity.Player;

/**
 * The values of Vystorm Difficulty in Core's placeholder registry, namespace {@code difficulty}; all answered on the
 * server thread. While {@code difficulty.enabled} is off every value is empty.
 *
 * <pre>
 * %vystorm_difficulty_profile%         {difficulty:profile}         id of the profile that applies to the player here
 * %vystorm_difficulty_profile_name%    {difficulty:profile_name}    its shown name
 * %vystorm_difficulty_source%          {difficulty:source}          player, world, region or peaceful
 * %vystorm_difficulty_choice%          {difficulty:choice}          the player's own choice (empty: none)
 * %vystorm_difficulty_keep_inventory%  {difficulty:keep_inventory}  true or false
 * %vystorm_difficulty_cooldown%        {difficulty:cooldown}        seconds until an easier profile may be chosen
 * %vystorm_difficulty_world_base%      {difficulty:world_base}      base profile of the player's world
 * %vystorm_difficulty_mob_health%      {difficulty:mob_health}      mob health factor the player sees
 * %vystorm_difficulty_mob_damage%      {difficulty:mob_damage}      factor of mob damage to the player
 * %vystorm_difficulty_xp%              {difficulty:xp}              XP reward factor of the player's kills
 * </pre>
 */
final class DifficultyPlaceholders {
    static final String NAMESPACE = "difficulty";
    static final List<String> KEYS = List.of("profile", "profile_name", "source", "choice", "keep_inventory", "cooldown", "world_base", "mob_health", "mob_damage", "xp");

    private DifficultyPlaceholders() {}

    static PlaceholderNamespace register(PlaceholderInterface registry, DifficultyPart p) {
        PlaceholderNamespace ns = registry.register(p.host(), NAMESPACE);
        ns.player("profile", d(p, "profile"), pl -> on(p) ? p.effective(pl).profile().id : "");
        ns.player("profile_name", d(p, "profile_name"), pl -> on(p) ? p.name(pl, p.effective(pl).profile()) : "");
        ns.player("source", d(p, "source"), pl -> on(p) ? p.effective(pl).source().id() : "");
        ns.value("choice", d(p, "choice"), viewer -> {
            PlayerState s = on(p) ? p.store.peek(viewer.getUniqueId()) : null;
            return s == null || s.choice == null ? "" : s.choice;
        });
        ns.player("keep_inventory", d(p, "keep_inventory"), pl -> on(p) ? String.valueOf(p.keepOn(pl)) : "");
        ns.player("cooldown", d(p, "cooldown"), pl -> {
            if (!on(p)) return "";
            PlayerState s = p.store.peek(pl.getUniqueId());
            if (s == null) return 0;
            Switching.Decision d = Switching.profile(s, p.current(pl), p.lowest(), System.currentTimeMillis(), p.rules, pl.hasPermission(DifficultyPart.BYPASS));
            return d.allowed() || d.outcome() == Switching.Outcome.SAME ? 0 : (d.waitMillis() + 999) / 1000;
        });
        ns.player("world_base", d(p, "world_base"), pl -> on(p) ? p.world(pl.getWorld()).baseProfile() : "");
        ns.player("mob_health", d(p, "mob_health"), pl -> on(p) ? DifficultyPart.fmt(DamageMath.playerHealthFactor(p.effective(pl).profile(), p.caps)) : "");
        ns.player("mob_damage", d(p, "mob_damage"), pl -> on(p) ? DifficultyPart.fmt(DamageMath.mobHitsPlayer(1, p.effective(pl).profile(), p.caps)) : "");
        ns.player("xp", d(p, "xp"), (Player pl) -> on(p) ? DifficultyPart.fmt(Caps.upTo(p.xpFactor(pl), p.caps.xp())) : "");
        return ns;
    }

    private static boolean on(DifficultyPart p) { return p.on(Feature.DIFFICULTY) && p.store != null; }

    private static String d(DifficultyPart p, String key) { return p.lang() == null ? key : p.lang().ref("placeholder." + key); }
}
