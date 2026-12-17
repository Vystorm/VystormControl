package at.esoren.vystormcontrol.difficulty;

import Vystorm.vystorm_core.threat.ThreatTarget;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** Profile choices of {@link DifficultyPart}: choosing a profile, keep-inventory, following the world's profile, the texts that describe a choice and the rule checks that push threat to Core. Server thread only. */
final class DifficultyChoices {
    private final DifficultyPart dp;

    DifficultyChoices(DifficultyPart dp) { this.dp = dp; }

    void mute(Player player) {
        if (dp.store.readOnly()) { dp.lang.send(player, "storage-unavailable"); return; }
        PlayerState state = dp.store.get(player.getUniqueId());
        state.muted = !state.muted;
        dp.store.changed();
        dp.lang.send(player, "notices", "value", dp.lang.plain(player, state.muted ? "no" : "yes"));
    }

    void observeRules(Player player) {
        if (!dp.on(Feature.DIFFICULTY)) return;
        PlayerState state = dp.store.get(player.getUniqueId());
        Location here = player.getLocation();
        Location last = state.lastArea;
        if (last != null && last.getWorld() == here.getWorld() && last.getBlockX() == here.getBlockX()
                && last.getBlockY() == here.getBlockY() && last.getBlockZ() == here.getBlockZ()) return;
        state.lastArea = here;
        var effective = dp.effective(player);
        var death = dp.deathRules(player, System.currentTimeMillis());
        String rules = effective.profile().changed() + "/" + effective.peaceful() + "/" + death + "/"
                + dp.core.compat().gameRules().value(here.getWorld(), "keep_inventory").orElse(false);
        if (state.lastRules != null && !rules.equals(state.lastRules) && !state.muted) {
            dp.lang.send(player, "menu.now", "profile", dp.name(player, effective.profile()), "source", dp.lang.plain(player, "source." + effective.source().id()));
            if (effective.peaceful()) dp.lang.send(player, "peaceful-attacks");
        }
        state.lastRules = rules;
    }

    void pushThreat(Player p) {
        if (dp.core == null || dp.threatKey == null) return;
        try {
            var threat = dp.core.runtime().threat().get();
            ThreatTarget target = ThreatTarget.player(p.getUniqueId());
            double m = dp.on(Feature.THREAT) && dp.on(Feature.DIFFICULTY) ? dp.effective(p).profile().get(Setting.THREAT) : 1;
            if (m == 1) threat.removeModifier(dp.host, target, dp.threatKey);
            else threat.setMultiplier(dp.host, target, dp.threatKey, m, null);
        } catch (RuntimeException | LinkageError failure) { dp.getLogger().fine("Threat not passed on: " + failure); }
    }

    /**
     * A player's own choice (or an admin's for them with {@code force}). True when it was applied (or already set);
     * every outcome is told to {@code by}.
     */
    boolean followWorld(Player player) {
        if (!dp.on(Feature.DIFFICULTY)) { dp.off(player, Feature.DIFFICULTY); return false; }
        if (!player.hasPermission(DifficultyPart.USE)) { dp.lang.send(player, "no-permission"); return false; }
        return choose(player, player, player.getUniqueId(), dp.profiles.orVanilla(dp.world(player.getWorld()).baseProfile()), false, true);
    }

    boolean choose(CommandSender by, Player target, UUID id, Profile to, boolean force) {
        return choose(by, target, id, to, force, false);
    }

    boolean choose(CommandSender by, Player target, UUID id, Profile to, boolean force, boolean follow) {
        if (!dp.on(Feature.PLAYER_CHOICE) && !force) { dp.off(by, Feature.PLAYER_CHOICE); return false; }
        if (dp.store.readOnly()) { dp.lang.send(by, "storage-unavailable"); return false; }
        World w = target == null ? null : target.getWorld();
        if (!force && !follow && !Resolver.allowed(dp.world(w).allowed(), to.id)) { dp.lang.send(by, "not-allowed-here", "profile", dp.name(by, to)); return false; }
        PlayerState s = dp.store.get(id);
        Profile from = target != null ? dp.current(target) : dp.profiles.get(s.choice);
        long now = System.currentTimeMillis();
        boolean bypass = force || target != null && target.hasPermission(dp.BYPASS);
        Switching.Decision d = Switching.profile(s, from, to, now, dp.rules, bypass);
        if (d.outcome() == Switching.Outcome.SAME && follow) {
            s.choice = null;
            dp.store.changed();
            dp.lang.send(by, "follow", "profile", dp.name(by, to));
            return true;
        }
        if (d.outcome() == Switching.Outcome.SAME) { dp.lang.send(by, "already", "profile", dp.name(by, to)); return true; }
        if (!d.allowed()) { dp.refuse(by, d); return false; }
        Switching.applyProfile(s, from, to, follow ? null : to.id, now, dp.rules);
        if (force) { s.previousChoice = null; s.deathRulesUntil = 0; } // an admin's change applies to deaths at once
        dp.store.changed();
        if (target != null) dp.pushThreat(target);
        dp.lang.send(by, follow ? "follow" : "chosen", "profile", dp.name(by, to));
        if (Switching.deathDelayed(s, now)) dp.lang.send(by, "death-delay", "time", Durations.format(dp.rules.deathDelayMillis() / 1000));
        if (target != null && by != target) dp.lang.send(target, "chosen-by-admin", "profile", dp.name(target, to));
        if (dp.panels != null && target != null) dp.panels.refresh(target);
        return true;
    }

    boolean keepInventory(CommandSender by, Player target, UUID id, boolean wanted, boolean force) {
        if (!dp.on(Feature.KEEP_INVENTORY)) { dp.off(by, Feature.KEEP_INVENTORY); return false; }
        if (dp.store.readOnly()) { dp.lang.send(by, "storage-unavailable"); return false; }
        if (!force && target != null && !dp.keepAllowed(target)) { dp.lang.send(by, "keep-not-allowed"); return false; }
        PlayerState s = dp.store.get(id);
        long now = System.currentTimeMillis();
        Switching.Decision d = Switching.keepInventory(s, wanted, now, dp.rules, force || target != null && target.hasPermission(dp.BYPASS));
        if (d.outcome() == Switching.Outcome.SAME) { dp.lang.send(by, wanted ? "keep-already-on" : "keep-already-off"); return true; }
        if (!d.allowed()) { dp.refuse(by, d); return false; }
        Switching.applyKeepInventory(s, wanted, now, dp.rules);
        s.keepNotice = force && target == null;
        if (force && target != null && target != by) {
            dp.lang.send(target, wanted ? "keep-on" : "keep-off", "cap", DifficultyPart.fmt(dp.keepXpCap));
            target.sendMessage(dp.retentionText(target, target));
            if (wanted && s.keepFrom > now) dp.lang.send(target, "keep-delay", "time", Durations.format((s.keepFrom - now + 999) / 1000));
        }
        dp.store.changed();
        dp.lang.send(by, wanted ? "keep-on" : "keep-off", "cap", ProfileFiles.format(Setting.XP, dp.keepXpCap));
        if (wanted && s.keepFrom > now) dp.lang.send(by, "keep-delay", "time", Durations.format((s.keepFrom - now) / 1000));
        if (dp.panels != null && target != null) dp.panels.refresh(target);
        return true;
    }

    /** The name of a profile in the viewer's language. */
    String name(CommandSender viewer, Profile p) {
        if (p.name != null) return p.name;
        String key = "profiles." + p.id + ".name";
        return dp.lang != null && dp.lang.has(key) ? dp.lang.plain(viewer, key) : p.id;
    }

    /** One line per value the profile changes, in the viewer's language; one line "changes nothing" for none. */
    List<String> summary(CommandSender viewer, Profile p) {
        List<String> out = new ArrayList<>();
        Profile base = viewer instanceof Player player ? dp.mobProfile(player.getWorld()) : null;
        for (Setting s : Setting.values()) {
            if (DifficultyPart.worldAttribute(s) && viewer instanceof Player) {
                out.add(dp.lang.plain(viewer, "world-attribute", "setting", dp.lang.plain(viewer, s.label()), "value", dp.value(viewer, s, base == null ? s.vanilla : base.get(s))));
                continue;
            }
            double v = p.get(s);
            if (v == s.vanilla) continue;
            out.add(dp.lang.plain(viewer, "summary-line", "setting", dp.lang.plain(viewer, s.label()), "value", dp.value(viewer, s, v)));
        }
        if (p.get(Setting.XP) != 1) out.add(dp.lang.plain(viewer, Setting.XP.description()));
        if (out.isEmpty()) out.add(dp.lang.plain(viewer, "summary-vanilla"));
        return out;
    }

    /** The same as one line per group (at most four lines; screens show at most eight tooltip lines). */
    List<String> tooltip(CommandSender viewer, Profile p) {
        if (viewer instanceof Player player) {
            Profile base = dp.mobProfile(player.getWorld());
            for (Setting setting : Setting.values()) if (DifficultyPart.worldAttribute(setting)) p = p.with(setting, base == null ? setting.vanilla : base.get(setting));
        }
        List<String> lines = DifficultyPart.grouped(p, g -> dp.lang.plain(viewer, "groups." + g.id()), s -> DifficultyPart.worldAttribute(s) ? dp.lang.plain(viewer, "world-attribute", "setting", dp.lang.plain(viewer, s.label()), "value", "") : dp.lang.plain(viewer, s.label()), (s, v) -> dp.value(viewer, s, v), dp.lang.plain(viewer, "summary-vanilla"));
        if (p.get(Setting.XP) != 1) lines.add(dp.lang.plain(viewer, Setting.XP.description()));
        return lines;
    }
}
