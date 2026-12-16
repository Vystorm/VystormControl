package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.actions.ActionPreview;
import Vystorm.vystorm_core.actions.ActionResult;
import Vystorm.vystorm_core.compat.gamerule.GameRuleInfo;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * The action layer of the World menu: every change the menu (screen, chest or a server check) makes goes through here,
 * as an {@link ActionPreview} run by Core's action runner, which checks the permissions again, asks for a confirm where
 * the preview needs one and writes the log line. Nothing here writes what Vystorm Worlds manages. Server thread.
 */
final class WorldActions {
    static final String RULE = "gamerule.set", TIME = "time.set", CLOCK = "time.clock", WEATHER = "weather.set", DIFFICULTY = "difficulty.set",
            BORDER_SIZE = "border.size", BORDER_CENTER = "border.center", BORDER_WARNING = "border.warning", BORDER_DAMAGE = "border.damage",
            SPAWN = "spawn.set", DEFAULT_GAME_MODE = "gamemode.default";
    static final List<String> WEATHERS = List.of("clear", "rain", "thunder");
    static final double MAX_BORDER = 59_999_968;

    private final FullMode plugin;

    WorldActions(FullMode plugin) { this.plugin = plugin; }

    private String world(World w) { return w.getName(); }

    private String dim(World w) {
        return plugin.core().compat().gameRules().command(w, "send_command_feedback", true)
                .map(c -> c.substring("/execute in ".length(), c.indexOf(" run "))).orElse("minecraft:" + w.getName());
    }

    String in(World w, String command) { return "/execute in " + dim(w) + " run " + command; }

    private ActionPreview.Builder preview(String id, World w, List<String> nodes) {
        ActionPreview.Builder b = ActionPreview.builder(id).world(w == null ? null : world(w));
        for (String n : nodes) b.permission(n);
        if (plugin.staffNote()) b.notify(Section.NOTIFY);
        return b;
    }

    private ActionResult run(CommandSender actor, ActionPreview p, boolean confirmed, java.util.function.Supplier<ActionResult> action) {
        return run(actor, p, confirmed, Catalog.ofAction(p.id()), action);
    }

    /** As above with the Recent entry given (a rule switched on the Time or Weather page lands there, not on Game rules). */
    private ActionResult run(CommandSender actor, ActionPreview p, boolean confirmed, Catalog.Entry recent, java.util.function.Supplier<ActionResult> action) {
        // world-wide state: on the global thread (Folia)
        ActionResult r = plugin.core().admin().actions().run(plugin.owner(), actor, p, confirmed, () -> FullMode.global(plugin, actor, action));
        if (r.isOk() && actor instanceof Player admin) plugin.used(admin, recent, p.world(), p.world());
        return r;
    }

    private ActionResult managed(CommandSender actor, World w, WorldsLink.Aspect aspect) {
        String v = plugin.worlds().managed(world(w)).get(aspect);
        return v == null ? null : ActionResult.failed(plugin.lang().plain(actor, "managed.refused", "world", world(w), "value", v));
    }

    String show(CommandSender viewer, Object value) {
        if (value instanceof Boolean b) return plugin.lang().plain(viewer, b ? "value.is-on" : "value.is-off");
        return value == null ? "-" : value.toString();
    }

    // ---- game rules

    /** The aspect of Vystorm Worlds that owns a rule (its time and weather locks set the two cycle rules), or null. */
    static WorldsLink.Aspect lockOf(String ruleId) {
        return switch (ruleId) {
            case "advance_time" -> WorldsLink.Aspect.TIME;
            case "advance_weather" -> WorldsLink.Aspect.WEATHER;
            default -> null;
        };
    }

    ActionPreview rulePreview(CommandSender viewer, World w, GameRuleInfo info, Object value, List<String> nodes) {
        Object raw = info.inverted() && value instanceof Boolean b ? !b : value;
        return preview(RULE, w, nodes)
                .text(plugin.lang().plain(viewer, "action.rule", "rule", plugin.core().compat().gameRules().label(viewer, info.id()),
                        "before", show(viewer, info.value()), "after", show(viewer, value), "world", world(w)))
                .apiCall("world.setGameRule(" + info.vanillaId() + ", " + raw + ")")
                .command(plugin.core().compat().gameRules().command(w, info.id(), value).orElse(null))
                .target(info.id()).change(info.value(), value).build();
    }

    ActionResult rule(CommandSender actor, World w, String id, Object value) { return rule(actor, w, id, value, Section.RULES.nodes()); }

    ActionResult rule(CommandSender actor, World w, String id, Object value, List<String> nodes) { return rule(actor, w, id, value, nodes, null); }

    /** A rule change from another page: {@code recentId} is the catalog entry Recent shows (null = Game rules). */
    ActionResult rule(CommandSender actor, World w, String id, Object value, List<String> nodes, String recentId) {
        Optional<GameRuleInfo> info = plugin.core().compat().gameRules().rule(w, id);
        if (info.isEmpty()) return ActionResult.failed(plugin.lang().plain(actor, "rules.unknown", "rule", id));
        WorldsLink.Aspect lock = lockOf(info.get().id());
        if (lock != null) { ActionResult m = managed(actor, w, lock); if (m != null) return m; }
        // a world with its own day length: the rule stays off, the clock stop is the driver's (0.5.0)
        if (info.get().id().equals(DayLength.ADVANCE) && value instanceof Boolean runs && plugin.dayLength() != null && plugin.dayLength().custom(w))
            return plugin.durations().drivenClock(actor, w, runs);
        ActionPreview p = rulePreview(actor, w, info.get(), value, nodes);
        Catalog.Entry recent = recentId == null ? Catalog.ofAction(p.id()) : Catalog.byId(recentId);
        ActionResult r = run(actor, p, false, recent, () -> {
            var change = plugin.core().compat().gameRules().set(w, id, value);
            if (!change.ok()) return ActionResult.failed(plugin.lang().plain(actor, "rules.refused." + change.reason(), "rule", id));
            return ActionResult.ok(plugin.lang().plain(actor, "action.done"), change.before(), change.after());
        });
        if (r.isOk()) plugin.watchRevert(actor, w, info.get().id(), value);
        return r;
    }

    // ---- time and weather

    ActionResult time(CommandSender actor, World requested, long ticks) {
        TimeSync sync = plugin.timeSync();
        World w = sync == null ? requested : sync.clockWorld(requested);
        ActionResult m = managed(actor, w, WorldsLink.Aspect.TIME);
        if (m != null) return m;
        long t = Math.floorMod(ticks, 24000L);
        long before = w.getTime();
        ActionPreview p = preview(TIME, w, Section.TIME.nodes())
                .text(plugin.lang().plain(actor, "action.time", "before", before, "after", t, "world", world(w)))
                .apiCall("world.setTime(" + t + ")").command(in(w, "time set " + t)).change(before, t).build();
        return run(actor, p, false, () -> { w.setTime(t); return ActionResult.ok(plugin.lang().plain(actor, "action.done"), before, w.getTime()); });
    }

    ActionResult clock(CommandSender actor, World w, boolean runs) { return rule(actor, w, "advance_time", runs, Section.CLOCK); }

    ActionResult weather(CommandSender actor, World w, String type, int seconds) {
        ActionResult m = managed(actor, w, WorldsLink.Aspect.WEATHER);
        if (m != null) return m;
        String kind = type == null ? "" : type.toLowerCase(Locale.ROOT);
        if (!WEATHERS.contains(kind)) return ActionResult.failed(plugin.lang().plain(actor, "weather.unknown", "weather", type));
        int secs = Math.clamp(seconds, 1, 1_000_000);
        int ticks = secs * 20;
        String before = DurationActions.weather(w);
        ActionPreview p = preview(WEATHER, w, Section.WEATHER.nodes())
                .text(plugin.lang().plain(actor, "action.weather", "before", before, "after", kind, "seconds", secs, "world", world(w)))
                .apiCall(switch (kind) {
                    case "clear" -> "world.setStorm(false); setThundering(false); setClearWeatherDuration(" + ticks + ")";
                    case "rain" -> "world.setStorm(true); setThundering(false); setWeatherDuration(" + ticks + ")";
                    default -> "world.setStorm(true); setThundering(true); setThunderDuration(" + ticks + ")";
                })
                .command(in(w, "weather " + kind + " " + secs + "s")).change(before, kind).build();
        return run(actor, p, false, () -> {
            switch (kind) {
                case "clear" -> { w.setStorm(false); w.setThundering(false); w.setClearWeatherDuration(ticks); }
                case "rain" -> { w.setClearWeatherDuration(0); w.setStorm(true); w.setThundering(false); w.setWeatherDuration(ticks); }
                default -> { w.setClearWeatherDuration(0); w.setStorm(true); w.setThundering(true); w.setWeatherDuration(ticks); w.setThunderDuration(ticks); }
            }
            String after = DurationActions.weather(w);
            return after.equals(kind) ? ActionResult.ok(plugin.lang().plain(actor, "action.done"), before, after)
                    : ActionResult.failed(plugin.lang().plain(actor, "weather.refused"));
        });
    }

    // ---- difficulty

    ActionResult difficulty(CommandSender actor, World w, Difficulty d) {
        ActionResult m = managed(actor, w, WorldsLink.Aspect.DIFFICULTY);
        if (m != null) return m;
        Difficulty before = w.getDifficulty();
        String name = d.name().toLowerCase(Locale.ROOT);
        ActionPreview p = preview(DIFFICULTY, w, Section.DIFFICULTY.nodes())
                .text(plugin.lang().plain(actor, "action.difficulty", "before", before.name().toLowerCase(Locale.ROOT), "after", name, "world", world(w)))
                .apiCall("world.setDifficulty(" + d.name() + ")").command("/difficulty " + name)
                .commandNote(plugin.lang().plain(actor, "vanilla-difficulty.command-note")).change(before.name().toLowerCase(Locale.ROOT), name).build();
        return run(actor, p, false, () -> {
            w.setDifficulty(d);
            return w.getDifficulty() == d ? ActionResult.ok(plugin.lang().plain(actor, "action.done"), before, d) : ActionResult.failed(plugin.lang().plain(actor, "vanilla-difficulty.refused"));
        });
    }

    // ---- border

    /** Players of the world who would stand outside a border of this size around the current centre. */
    static int outside(World w, double size) {
        WorldBorder b = w.getWorldBorder();
        return outside(w, size, b.getCenter().getX(), b.getCenter().getZ());
    }

    /** Players of the world who would stand outside a border of this size around this centre. */
    static int outside(World w, double size, double cx, double cz) {
        double half = size / 2;
        int n = 0;
        for (Player p : w.getPlayers()) {
            Location l = p.getLocation();
            if (Math.abs(l.getX() - cx) > half || Math.abs(l.getZ() - cz) > half) n++;
        }
        return n;
    }

    ActionPreview borderSizePreview(CommandSender viewer, World w, double size, long seconds) {
        double before = w.getWorldBorder().getSize();
        long secs = Math.max(0, seconds);
        int out = size < before ? outside(w, size) : 0;
        return preview(BORDER_SIZE, w, Section.BORDER.nodes())
                .text(plugin.lang().plain(viewer, secs > 0 ? "action.border-over" : "action.border", "before", Math.round(before), "after", Math.round(size),
                        "seconds", secs, "world", world(w), "outside", out))
                .apiCall("world.getWorldBorder().setSize(" + size + (secs > 0 ? ", " + secs : "") + ")")
                .command(in(w, "worldborder set " + fmt(size) + (secs > 0 ? " " + seconds(secs) : "")))
                .change(Math.round(before), Math.round(size)).confirm(out > 0).build();
    }

    ActionResult borderSize(CommandSender actor, World w, double size, long seconds, boolean confirmed) {
        ActionResult m = managed(actor, w, WorldsLink.Aspect.BORDER);
        if (m != null) return m;
        if (!(size >= 1 && size <= MAX_BORDER)) return ActionResult.failed(plugin.lang().plain(actor, "border.bad-size"));
        ActionPreview p = borderSizePreview(actor, w, size, seconds);
        return run(actor, p, confirmed, () -> {
            WorldBorder b = w.getWorldBorder();
            double before = b.getSize();
            if (seconds > 0) b.setSize(size, seconds); else b.setSize(size);
            return ActionResult.ok(plugin.lang().plain(actor, "action.done"), Math.round(before), Math.round(size));
        });
    }

    ActionResult borderCenter(CommandSender actor, World w, double x, double z) { return borderCenter(actor, w, x, z, false); }

    ActionResult borderCenter(CommandSender actor, World w, double x, double z, boolean confirmed) {
        ActionResult m = managed(actor, w, WorldsLink.Aspect.BORDER);
        if (m != null) return m;
        Location c = w.getWorldBorder().getCenter();
        String before = fmt(c.getX()) + " " + fmt(c.getZ()), after = fmt(x) + " " + fmt(z);
        int out = outside(w, w.getWorldBorder().getSize(), x, z) - outside(w, w.getWorldBorder().getSize());
        ActionPreview p = preview(BORDER_CENTER, w, Section.BORDER.nodes())
                .text(plugin.lang().plain(actor, "action.border-center", "before", before, "after", after, "world", world(w)))
                .confirm(out > 0)
                .apiCall("world.getWorldBorder().setCenter(" + after.replace(' ', ',') + ")").command(in(w, "worldborder center " + after)).change(before, after).build();
        return run(actor, p, confirmed, () -> { w.getWorldBorder().setCenter(x, z); return ActionResult.ok(plugin.lang().plain(actor, "action.done"), before, after); });
    }

    ActionResult borderWarning(CommandSender actor, World w, int distance, int seconds) {
        ActionResult m = managed(actor, w, WorldsLink.Aspect.BORDER);
        if (m != null) return m;
        WorldBorder b = w.getWorldBorder();
        int d = Math.max(0, distance), t = Math.max(0, seconds);
        String before = b.getWarningDistance() + " / " + b.getWarningTime() + " s", after = d + " / " + t + " s";
        ActionPreview p = preview(BORDER_WARNING, w, Section.BORDER.nodes())
                .text(plugin.lang().plain(actor, "action.border-warning", "before", before, "after", after, "world", world(w)))
                .apiCall("border.setWarningDistance(" + d + "); setWarningTime(" + t + ")")
                .command(in(w, "worldborder warning distance " + d)).commandNote(plugin.lang().plain(actor, "border.warning-note", "seconds", seconds(t)))
                .change(before, after).build();
        return run(actor, p, false, () -> { b.setWarningDistance(d); b.setWarningTime(t); return ActionResult.ok(plugin.lang().plain(actor, "action.done"), before, after); });
    }

    ActionResult borderDamage(CommandSender actor, World w, double amount, double buffer) {
        ActionResult m = managed(actor, w, WorldsLink.Aspect.BORDER);
        if (m != null) return m;
        WorldBorder b = w.getWorldBorder();
        double a = Math.max(0, amount), buf = Math.max(0, buffer);
        String before = fmt(b.getDamageAmount()) + " / " + fmt(b.getDamageBuffer()), after = fmt(a) + " / " + fmt(buf);
        ActionPreview p = preview(BORDER_DAMAGE, w, Section.BORDER.nodes())
                .text(plugin.lang().plain(actor, "action.border-damage", "before", before, "after", after, "world", world(w)))
                .apiCall("border.setDamageAmount(" + fmt(a) + "); setDamageBuffer(" + fmt(buf) + ")")
                .command(in(w, "worldborder damage amount " + fmt(a))).commandNote(plugin.lang().plain(actor, "border.damage-note", "buffer", fmt(buf)))
                .change(before, after).build();
        return run(actor, p, false, () -> { b.setDamageAmount(a); b.setDamageBuffer(buf); return ActionResult.ok(plugin.lang().plain(actor, "action.done"), before, after); });
    }

    // ---- spawn

    ActionResult spawn(CommandSender actor, World w, Location at) {
        ActionResult m = managed(actor, w, WorldsLink.Aspect.SPAWN);
        if (m != null) return m;
        if (at == null || at.getWorld() == null || !at.getWorld().equals(w)) return ActionResult.failed(plugin.lang().plain(actor, "spawn.other-world"));
        Location s = w.getSpawnLocation();
        String before = s.getBlockX() + " " + s.getBlockY() + " " + s.getBlockZ();
        String after = at.getBlockX() + " " + at.getBlockY() + " " + at.getBlockZ();
        ActionPreview p = preview(SPAWN, w, Section.SPAWN.nodes())
                .text(plugin.lang().plain(actor, "action.spawn", "before", before, "after", after, "world", world(w)))
                .apiCall("world.setSpawnLocation(" + after.replace(' ', ',') + ")").command(in(w, "setworldspawn " + after)).change(before, after).build();
        return run(actor, p, false, () -> {
            boolean ok = w.setSpawnLocation(at);
            return ok ? ActionResult.ok(plugin.lang().plain(actor, "action.done"), before, after) : ActionResult.failed(plugin.lang().plain(actor, "spawn.refused"));
        });
    }

    ActionResult defaultGameMode(CommandSender actor, GameMode mode) {
        GameMode before = Bukkit.getDefaultGameMode();
        String name = mode.name().toLowerCase(Locale.ROOT);
        ActionPreview p = preview(DEFAULT_GAME_MODE, null, Section.DEFAULT_GAME_MODE)
                .text(plugin.lang().plain(actor, "action.default-mode", "before", before.name().toLowerCase(Locale.ROOT), "after", name))
                .apiCall("server.setDefaultGameMode(" + mode.name() + ")").command("/defaultgamemode " + name).change(before.name().toLowerCase(Locale.ROOT), name).build();
        return run(actor, p, false, () -> { Bukkit.setDefaultGameMode(mode); return ActionResult.ok(plugin.lang().plain(actor, "action.done"), before, mode); });
    }

    /** Several rule changes after one confirm in the menu; each is its own action and log line. Returns how many worked. */
    int apply(CommandSender actor, World w, Map<String, Object> changes, List<String> messages) {
        int ok = 0;
        for (Map.Entry<String, Object> e : changes.entrySet()) {
            ActionResult r = rule(actor, w, e.getKey(), e.getValue());
            if (r.isOk()) ok++;
            else messages.add(e.getKey() + ": " + (r.message().isEmpty() ? r.code() : r.message()));
        }
        return ok;
    }

    /** A time argument: whole seconds on 1.20.6 (integer), with the unit on 26.x (time argument, a bare number is ticks). */
    String seconds(long s) { return "final-class".equals(plugin.core().compat().gameRules().shape()) ? Long.toString(s) : s + "s"; }

    static String fmt(double v) {
        if (v == Math.rint(v) && Math.abs(v) < 1e15) return Long.toString((long) v);
        return String.format(Locale.ROOT, "%.2f", v);
    }
}
