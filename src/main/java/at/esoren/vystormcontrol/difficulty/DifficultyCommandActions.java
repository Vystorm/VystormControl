package at.esoren.vystormcontrol.difficulty;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** Command actions of {@link DifficultyPart}: choosing and keeping a profile, info and simulation, the world and profile admin commands. Server thread only. */
final class DifficultyCommandActions {
    private final DifficultyPart dp;

    DifficultyCommandActions(DifficultyPart dp) { this.dp = dp; }

    /** The ids a player may choose in their world. */
    List<String> choosable(Player p) {
        Set<String> allowed = dp.world(p.getWorld()).allowed();
        List<String> out = new ArrayList<>();
        for (Profile profile : dp.profiles.all()) if (Resolver.allowed(allowed, profile.id)) out.add(profile.id);
        return out;
    }

    void set(CommandSender sender, String id, String playerName) {
        if (dp.off(sender, Feature.DIFFICULTY)) return;
        Profile profile = dp.profiles.get(id);
        if (profile == null) { dp.lang.send(sender, "unknown-profile", "profile", id, "profiles", String.join(", ", dp.profiles.ids())); return; }
        if (playerName == null || playerName.isBlank()) {
            if (!(sender instanceof Player p)) { dp.lang.send(sender, "player-needed"); return; }
            dp.choose(p, p, p.getUniqueId(), profile, false);
            return;
        }
        if (!sender.hasPermission(dp.ADMIN)) { dp.lang.send(sender, "no-permission"); return; }
        OfflinePlayer target = dp.resolve(playerName);
        if (target == null) { dp.lang.send(sender, "unknown-player", "player", playerName); return; }
        PlayerState prior = dp.store.peek(target.getUniqueId());
        String before = prior == null || prior.choice == null ? "-" : prior.choice;
        auditChange(sender, target, "profile", before, profile.id, () -> dp.choose(sender, target.getPlayer(), target.getUniqueId(), profile, true));
    }

    void keep(CommandSender sender, Boolean state, String playerName) {
        if (dp.off(sender, Feature.DIFFICULTY)) return;
        boolean wanted = state != null && state;
        if (playerName == null || playerName.isBlank()) {
            if (!(sender instanceof Player p)) { dp.lang.send(sender, "player-needed"); return; }
            dp.keepInventory(p, p, p.getUniqueId(), wanted, false);
            return;
        }
        if (!sender.hasPermission(dp.ADMIN)) { dp.lang.send(sender, "no-permission"); return; }
        OfflinePlayer target = dp.resolve(playerName);
        if (target == null) { dp.lang.send(sender, "unknown-player", "player", playerName); return; }
        PlayerState prior = dp.store.peek(target.getUniqueId());
        String before = Boolean.toString(prior != null && prior.keepInventory);
        auditChange(sender, target, "keepinventory", before, Boolean.toString(wanted), () -> dp.keepInventory(sender, target.getPlayer(), target.getUniqueId(), wanted, true));
    }

    private void auditChange(CommandSender actor, OfflinePlayer target, String action, String before, String after,
                             java.util.function.BooleanSupplier change) {
        String name = target.getName() == null ? target.getUniqueId().toString() : target.getName() + " (" + target.getUniqueId() + ")";
        var preview = Vystorm.vystorm_core.actions.ActionPreview.builder("difficulty." + action).target(name)
                .text(action + " " + name).change(before, after).permission(dp.ADMIN).build();
        dp.core.admin().actions().run(dp.host, actor, preview, false, () -> change.getAsBoolean()
                ? Vystorm.vystorm_core.actions.ActionResult.ok("", before, after)
                : Vystorm.vystorm_core.actions.ActionResult.failed(dp.lang.plain(actor, "menu.refused")));
    }

    void info(CommandSender sender, String playerName) {
        OfflinePlayer target;
        if (playerName == null || playerName.isBlank()) {
            if (!(sender instanceof Player p)) { dp.lang.send(sender, "player-needed"); return; }
            target = p;
        } else {
            if (!sender.hasPermission(dp.ADMIN)) { dp.lang.send(sender, "no-permission"); return; }
            target = dp.resolve(playerName);
            if (target == null) { dp.lang.send(sender, "unknown-player", "player", playerName); return; }
        }
        PlayerState s = dp.store.peek(target.getUniqueId());
        long now = System.currentTimeMillis();
        Player online = target.getPlayer();
        String name = target.getName() == null ? target.getUniqueId().toString() : target.getName();
        String choice = s == null || s.choice == null ? dp.lang.plain(sender, "none") : s.choice;
        String keep = dp.lang.plain(sender, (online != null ? dp.keepOn(online) : s != null && s.keepInventory) ? "yes" : "no");
        if (online != null) {
            Resolver.Effective e = dp.effective(online);
            dp.lang.send(sender, "info", "player", name, "profile", dp.name(sender, e.profile()), "id", e.profile().id,
                    "source", dp.lang.plain(sender, "source." + e.source().id()), "choice", choice, "keep", keep,
                    "world", online.getWorld().getName(), "base", dp.world(online.getWorld()).baseProfile());
            sender.sendMessage(dp.retentionText(sender, online));
        } else dp.lang.send(sender, "info-offline", "player", name, "choice", choice, "keep", keep);
        if (s != null) {
            if (s.lastKill != null) dp.lang.send(sender, "kill-report", "base", s.lastKill.base(), "xp", s.lastKill.paid(),
                    "factors", s.lastKill.factors(), "effective", DifficultyPart.fmt(s.lastKill.effective()));
            if (s.lastDeath != null) {
                DifficultyPart.DeathReport report = s.lastDeath;
                dp.lang.send(sender, "last-death", "kept", report.kept(), "lost", report.lost(), "xp", report.rules().xpPercent(),
                        "percent", report.rules().percent(), "hotbar", dp.lang.plain(sender, report.rules().hotbar() ? "yes" : "no"),
                        "armour", dp.lang.plain(sender, report.rules().armour() ? "yes" : "no"));
            }
            if (s.keepInventory && s.keepFrom > now) dp.lang.send(sender, "keep-delay", "time", Durations.format((s.keepFrom - now + 999) / 1000));
            Profile from = online != null ? dp.current(online) : dp.profiles.get(s.choice);
            Switching.Decision d = Switching.profile(s, from == null ? Profile.vanilla() : from, dp.lowest(), now, dp.rules, false);
            if (!d.allowed() && d.outcome() != Switching.Outcome.SAME) dp.lang.send(sender, "info-wait", "time", DifficultyPart.waitText(d));
            if (Switching.deathDelayed(s, now)) dp.lang.send(sender, "info-death-delay", "profile", s.previousChoice, "time", Durations.format((s.deathRulesUntil - now) / 1000));
        }
    }

    String retentionText(CommandSender sender, Player online) {
        boolean vanillaKeep = Boolean.TRUE.equals(dp.core.compat().gameRules().value(online.getWorld(), "keep_inventory").orElse(false));
        DeathLoss.Rules rule = vanillaKeep ? DeathLoss.Rules.ALL : dp.deathRules(online, System.currentTimeMillis());
        return dp.lang.plain(sender, "retention", "world", dp.lang.plain(sender, vanillaKeep ? "yes" : "no"),
                "hotbar", dp.lang.plain(sender, rule.hotbar() ? "yes" : "no"), "armour", dp.lang.plain(sender, rule.armour() ? "yes" : "no"),
                "percent", rule.percent(), "xp", rule.xpPercent());
    }

    /** The easiest profile (lowest level), for "when may I go easier". */
    Profile lowest() {
        Profile low = null;
        for (Profile p : dp.profiles.all()) if (low == null || p.level < low.level) low = p;
        return low == null ? Profile.vanilla() : low;
    }

    /** What a profile does to a zombie and a player, with the numbers the events use. */
    void simulate(CommandSender sender, String id) {
        Profile p = dp.profiles.get(id);
        if (p == null) { dp.lang.send(sender, "unknown-profile", "profile", id, "profiles", String.join(", ", dp.profiles.ids())); return; }
        World w = sender instanceof Player pl ? pl.getWorld() : Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().get(0);
        Profile base = dp.profiles.orVanilla(dp.world(w).baseProfile());
        double worldHealth = Caps.within(base.get(Setting.MOB_HEALTH), dp.caps.mobHealth());
        double real = 20 * worldHealth;
        dp.lang.send(sender, "simulate-head", "profile", dp.name(sender, p), "world", w == null ? "-" : w.getName(), "base", base.id);
        dp.lang.send(sender, "simulate-mob", "real", DifficultyPart.fmt(real), "health", DifficultyPart.fmt(DamageMath.effectiveHealth(real, worldHealth, p, dp.caps)),
                "hit", DifficultyPart.fmt(DamageMath.mobHitsPlayer(3, p, dp.caps)), "sword", DifficultyPart.fmt(DamageMath.playerHitsMob(6, worldHealth, p, dp.caps)));
        dp.lang.send(sender, "simulate-player", "fall", DifficultyPart.fmt(DamageMath.environment(10, p, Setting.FALL, dp.caps)),
                "fire", DifficultyPart.fmt(DamageMath.environment(1, p, Setting.FIRE, dp.caps)), "hunger", DifficultyPart.fmt(DamageMath.exhaustion(1f, p)),
                "regen", DifficultyPart.fmt(DamageMath.regen(1, p)), "floor", DifficultyPart.fmt(p.get(Setting.STARVATION_FLOOR)));
        DeathLoss.Rules r = DeathLoss.Rules.of(p);
        dp.lang.send(sender, "simulate-death", "hotbar", dp.lang.plain(sender, r.hotbar() ? "yes" : "no"), "armour", dp.lang.plain(sender, r.armour() ? "yes" : "no"),
                "percent", r.percent(), "xp", r.xpPercent(), "reward", DifficultyPart.fmt(10 * Caps.upTo(p.get(Setting.XP), dp.caps.xp())), "keepcap", DifficultyPart.fmt(10 * Caps.upTo(Math.min(p.get(Setting.XP), dp.keepXpCap), dp.caps.xp())));
    }

    void worldCommand(CommandSender sender, String worldName, String action, String value) {
        String key = worldName.equalsIgnoreCase(WorldSettings.DEFAULT) ? WorldSettings.DEFAULT : worldName;
        if (!key.equals(WorldSettings.DEFAULT) && Bukkit.getWorld(worldName) == null && !dp.worlds.explicit().containsKey(worldName.toLowerCase(Locale.ROOT))) {
            dp.lang.send(sender, "unknown-world", "world", worldName); return;
        }
        WorldSettings.World w = key.equals(WorldSettings.DEFAULT) ? dp.worlds.fallback() : dp.worlds.of(worldName);
        String a = action == null ? "info" : action.toLowerCase(Locale.ROOT);
        String v = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        WorldSettings.World next;
        switch (a) {
            case "info" -> { worldInfo(sender, key, w); return; }
            case "base" -> {
                if (dp.profiles.get(v) == null) { dp.lang.send(sender, "unknown-profile", "profile", v, "profiles", String.join(", ", dp.profiles.ids())); return; }
                next = w.withBase(v);
            }
            case "allow", "deny" -> {
                if (v.equals("all")) next = w.withAllowed(a.equals("allow") ? WorldSettings.ALL : Set.of());
                else if (dp.profiles.get(v) == null) { dp.lang.send(sender, "unknown-profile", "profile", v, "profiles", String.join(", ", dp.profiles.ids())); return; }
                else next = dp.allowedProfile(w, v, a.equals("allow"));
            }
            case "keepinventory" -> {
                String[] parts = v.isEmpty() ? new String[0] : v.split("\\s+");
                if (parts.length == 0 || !Set.of("on", "off", "true", "false").contains(parts[0])) { dp.lang.send(sender, "world-keep-usage", "label", dp.commandLabel); return; }
                boolean choice = parts[0].equals("on") || parts[0].equals("true");
                DeathLoss.KeepMode mode = parts.length > 1 ? DeathLoss.KeepMode.parse(parts[1]) : w.keepMode();
                int percent = w.keepPercent();
                if (parts.length > 2) try { percent = Integer.parseInt(parts[2]); } catch (NumberFormatException bad) { dp.lang.send(sender, "world-keep-usage", "label", dp.commandLabel); return; }
                if (parts.length > 3 || (parts.length > 1 && mode == DeathLoss.KeepMode.FULL && !"full".equals(parts[1])) || percent < 0 || percent > 100) {
                    dp.lang.send(sender, "world-keep-usage", "label", dp.commandLabel); return;
                }
                next = w.withKeep(choice, mode, percent);
            }
            default -> { dp.lang.send(sender, "world-usage", "label", dp.commandLabel); return; }
        }
        if (a.equals("allow") || a.equals("deny")) {
            if (sender instanceof Player p) {
                dp.confirmAllowed(p, key, w, next, () -> {});
                return;
            }
            worldInfo(sender, key, next);
            dp.saveWorld(sender, key, next);
        } else if (dp.saveWorld(sender, key, next)) worldInfo(sender, key, next);
    }

    WorldSettings.World allowedProfile(WorldSettings.World now, String id, boolean allow) {
        Set<String> ids = new LinkedHashSet<>(now.allowed().equals(WorldSettings.ALL) ? dp.profiles.ids() : now.allowed());
        if (allow) ids.add(id); else ids.remove(id);
        return now.withAllowed(ids.containsAll(dp.profiles.ids()) ? WorldSettings.ALL : ids);
    }

    boolean saveWorld(CommandSender sender, String key, WorldSettings.World next) {
        if (!sender.hasPermission(dp.ADMIN)) { dp.lang.send(sender, "no-permission"); return false; }
        WorldSettings previous = dp.worlds;
        dp.worlds = dp.worlds.copy();
        dp.worlds.put(key, next);
        if (!dp.saveWorlds()) {
            dp.worlds = previous;
            dp.lang.send(sender, "save-failed");
            return false;
        }
        dp.profilesChanged();
        return true;
    }

    private void worldInfo(CommandSender sender, String key, WorldSettings.World w) {
        dp.lang.send(sender, "world-info", "world", key, "base", w.baseProfile(),
                "allowed", dp.allowedText(sender, w),
                "keep", dp.lang.plain(sender, w.keepChoice() ? "yes" : "no"), "mode", w.keepMode().id(), "percent", w.keepPercent());
    }

    String allowedText(CommandSender sender, WorldSettings.World w) {
        if (w.allowed().equals(WorldSettings.ALL)) return dp.lang.plain(sender, "all");
        return w.allowed().isEmpty() ? dp.lang.plain(sender, "none") : String.join(", ", new java.util.TreeSet<>(w.allowed()));
    }

    void profileList(CommandSender sender) {
        for (Profile p : dp.profiles.all()) dp.lang.send(sender, "profile-line", "id", p.id, "name", dp.name(sender, p), "level", p.level, "changes", p.changed().size());
        for (String b : dp.profiles.broken()) dp.lang.send(sender, "profile-broken", "id", b);
    }

    void profileShow(CommandSender sender, String id) {
        Profile p = dp.profiles.get(id);
        if (p == null) { dp.lang.send(sender, "unknown-profile", "profile", id, "profiles", String.join(", ", dp.profiles.ids())); return; }
        dp.lang.send(sender, "profile-head", "id", p.id, "name", dp.name(sender, p), "level", p.level);
        for (String line : dp.summary(sender, p)) dp.lang.send(sender, "plain-line", "text", line);
    }

    void confirmAllowed(Player p, String key, WorldSettings.World before, WorldSettings.World after, Runnable back) {
        dp.core.dialogs().confirm(dp.host, p, dp.lang.ref("admin.title"), dp.lang.plain(p, "allowed-review", "world", key, "choices", dp.allowedText(p, after)), () -> {
            if (dp.settings(key).equals(before)) {
                if (dp.saveWorld(p, key, after)) worldInfo(p, key, after);
            }
            else dp.lang.send(p, "changed-review");
            back.run();
        }, back, Player::isOnline);
    }

    void newProfile(Player p, String from, Runnable back) {
        dp.core.dialogs().prompt(dp.host, p, dp.lang.ref(from == null ? "create" : "copy"), dp.lang.ref("profile-id"), "", value -> {
            if (value != null) dp.profileCreate(p, value.trim(), from);
            back.run();
        }, back, Player::isOnline);
    }

    void requestDelete(CommandSender sender, String id, String confirmation, Runnable back) {
        if (!sender.hasPermission(dp.ADMIN)) { dp.lang.send(sender, "no-permission"); return; }
        Profile profile = dp.profiles.get(id);
        if (profile == null) { dp.lang.send(sender, "unknown-profile", "profile", id, "profiles", String.join(", ", dp.profiles.ids())); return; }
        if (Profile.VANILLA.equals(profile.id)) { dp.lang.send(sender, "profile-vanilla"); return; }
        if (sender instanceof Player p) {
            dp.core().dialogs().confirm(dp.host, p, dp.lang.ref("delete"), dp.lang.plain(p, "delete-review", "id", profile.id), () -> {
                if (dp.profiles.get(profile.id) == profile) profileDelete(sender, profile.id); else dp.lang.send(sender, "changed-review");
                back.run();
            }, back, Player::isOnline);
        } else if (profile.id.equals(confirmation)) profileDelete(sender, profile.id);
        else dp.lang.send(sender, "delete-command", "id", profile.id);
    }

    void profileCreate(CommandSender sender, String id, String fromId) {
        if (!sender.hasPermission(dp.ADMIN)) { dp.lang.send(sender, "no-permission"); return; }
        String newId = id.toLowerCase(Locale.ROOT);
        if (!Profile.validId(newId)) { dp.lang.send(sender, "bad-id", "id", id); return; }
        if (dp.profiles.get(newId) != null) { dp.lang.send(sender, "profile-exists", "id", newId); return; }
        Profile from = fromId == null ? Profile.vanilla() : dp.profiles.get(fromId);
        if (from == null) { dp.lang.send(sender, "unknown-profile", "profile", fromId, "profiles", String.join(", ", dp.profiles.ids())); return; }
        try {
            dp.profiles.save(from.withId(newId, null).withMeta(null, from.order + 1, from.level, from.icon));
            dp.lang.send(sender, "profile-created", "id", newId, "from", from.id);
            dp.profilesChanged();
        } catch (IOException failure) { dp.lang.send(sender, "save-failed"); dp.getLogger().warning("Cannot save profile " + newId + ": " + failure.getMessage()); }
    }

    private void profileDelete(CommandSender sender, String id) {
        if (!sender.hasPermission(dp.ADMIN)) { dp.lang.send(sender, "no-permission"); return; }
        if (Profile.VANILLA.equals(id)) { dp.lang.send(sender, "profile-vanilla"); return; }
        try {
            if (!dp.profiles.delete(id)) { dp.lang.send(sender, "unknown-profile", "profile", id, "profiles", String.join(", ", dp.profiles.ids())); return; }
            dp.lang.send(sender, "profile-deleted", "id", id);
            dp.profilesChanged();
        } catch (IOException failure) { dp.lang.send(sender, "save-failed"); dp.getLogger().warning("Cannot delete profile " + id + ": " + failure.getMessage()); }
    }

    void profileSet(CommandSender sender, String id, String key, String value) {
        Profile p = dp.profiles.get(id);
        if (p == null) { dp.lang.send(sender, "unknown-profile", "profile", id, "profiles", String.join(", ", dp.profiles.ids())); return; }
        Setting s = Setting.byKey(key);
        String meta = key.toLowerCase(Locale.ROOT);
        try {
            if (s == null && Set.of("name", "order", "level", "icon").contains(meta)) {
                Profile next = switch (meta) {
                    case "name" -> p.withMeta(value.equals("-") ? null : value.replace('_', ' '), p.order, p.level, p.icon);
                    case "order" -> p.withMeta(p.name, Integer.parseInt(value), p.level, p.icon);
                    case "level" -> p.withMeta(p.name, p.order, Integer.parseInt(value), p.icon);
                    default -> p.withMeta(p.name, p.order, p.level, value);
                };
                dp.profiles.save(next);
                dp.lang.send(sender, "profile-set", "id", id, "key", meta, "value", value);
                dp.profilesChanged();
                return;
            }
            if (s == null) { dp.lang.send(sender, "unknown-setting", "key", key); return; }
            double v = s.flag ? ProfileFiles.flag(value) : Double.parseDouble(value);
            Profile next = p.with(s, v);
            dp.profiles.save(next);
            dp.lang.send(sender, "profile-set", "id", id, "key", s.key, "value", ProfileFiles.format(s, next.get(s)));
            dp.profilesChanged();
        } catch (NumberFormatException bad) { dp.lang.send(sender, "bad-number", "value", value); }
        catch (IOException failure) { dp.lang.send(sender, "save-failed"); dp.getLogger().warning("Cannot save profile " + id + ": " + failure.getMessage()); }
    }

    /** Sets one value of a profile from a menu; null on success, else the error text. */
    String setValue(Player by, Profile p, Setting s, double v) {
        try { dp.profiles.save(p.with(s, v)); dp.profilesChanged(); return null; }
        catch (IOException failure) { dp.getLogger().warning("Cannot save profile " + p.id + ": " + failure.getMessage()); return dp.lang.plain(by, "save-failed"); }
    }
}
