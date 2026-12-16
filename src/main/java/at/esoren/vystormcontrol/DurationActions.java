package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.actions.ActionPreview;
import Vystorm.vystorm_core.actions.ActionResult;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/**
 * The action layer of the 0.5.0 durations: day length per world ({@link DayLength}), the remaining time of the current
 * weather and the duration of a player's active effect. Same path as every other Control action: an
 * {@link ActionPreview} run by Core's action runner (permissions again, log line with before and after, staff note),
 * then Recent. Server thread.
 */
final class DurationActions {
    static final String DAY_LENGTH = "time.daylength", WEATHER_TIME = "weather.duration";
    /** Own node of the day length plus vanilla /time. */
    static final List<String> DAY_LENGTH_NODES = List.of("vystormcontrol.world.daylength", "minecraft.command.time");
    /** The quick steps of the weather page (seconds) and of the effects form (seconds). */
    static final List<Integer> WEATHER_STEPS = List.of(-1800, -300, 300, 1800), EFFECT_STEPS = List.of(60, 300, -60);

    private final FullMode plugin;

    DurationActions(FullMode plugin) { this.plugin = plugin; }

    private String t(CommandSender viewer, String key, Object... args) { return plugin.lang().plain(viewer, key, args); }

    private ActionPreview.Builder preview(String id, List<String> nodes) {
        return preview(id, nodes, true);
    }

    private ActionPreview.Builder preview(String id, List<String> nodes, boolean notify) {
        ActionPreview.Builder b = ActionPreview.builder(id);
        for (String n : nodes) b.permission(n);
        if (notify && plugin.staffNote()) b.notify(Section.NOTIFY);
        return b;
    }

    private ActionResult run(CommandSender actor, ActionPreview p, String target, String name, Supplier<ActionResult> action) {
        // day and weather lengths: on the global thread (Folia)
        ActionResult r = plugin.core().admin().actions().run(plugin.owner(), actor, p, false, () -> FullMode.global(plugin, actor, () -> {
            try { return action.get(); } catch (java.io.UncheckedIOException failure) { return ActionResult.failed(t(actor, "difficulty.save-failed")); }
        }));
        if (r.isOk() && actor instanceof Player admin) plugin.used(admin, Catalog.ofAction(p.id()), target, name);
        return r;
    }

    private ActionResult managed(CommandSender actor, World w, WorldsLink.Aspect aspect) {
        String v = plugin.worlds().managed(w.getName()).get(aspect);
        return v == null ? null : ActionResult.failed(t(actor, "managed.refused", "world", w.getName(), "value", v));
    }

    // ---- day length

    /** "20 + 5 min" */
    String lengths(CommandSender viewer, int day, int night) { return t(viewer, "durations.lengths", "day", day, "night", night); }

    /** Why the day length of this world cannot be changed now, or null. */
    String dayLengthRefusal(CommandSender viewer, World w) {
        DayLength dl = plugin.dayLength();
        if (dl == null || !dl.enabled()) return t(viewer, "durations.day-off");
        if (!DayLength.hasDayCycle(w)) return t(viewer, "durations.no-cycle", "world", w.getName());
        String owner = dl.owner(w);
        return owner == null ? null : t(viewer, "durations.owned", "plugin", owner, "world", w.getName());
    }

    ActionPreview dayLengthPreview(CommandSender viewer, World w, int day, int night) {
        return dayLengthPreview(viewer, w, day, night, true);
    }

    private ActionPreview dayLengthPreview(CommandSender viewer, World w, int day, int night, boolean notify) {
        DayLength.Setting before = plugin.dayLength().setting(w);
        boolean vanilla = !DayClock.custom(day, night);
        return preview(DAY_LENGTH, DAY_LENGTH_NODES, notify).world(w.getName())
                .text(t(viewer, vanilla ? "durations.action-vanilla" : "durations.action-day", "before", lengths(viewer, before.day, before.night),
                        "after", lengths(viewer, day, night), "world", w.getName()))
                .apiCall(vanilla ? "world.setGameRule(advance_time, " + !before.stopped + ")"
                        : "world.setGameRule(advance_time, false); world.setFullTime(+" + WorldActions.fmt(Math.round(DayClock.rate(day) * 100) / 100.0)
                        + " / " + WorldActions.fmt(Math.round(DayClock.rate(night) * 100) / 100.0) + " per tick)")
                .commandNote(t(viewer, "durations.no-command"))
                .target("day-length").change(before.day + "+" + before.night, day + "+" + night).build();
    }

    /** Sets day and night minutes; 10 + 10 is "vanilla speed" (allowed also while another plugin owns the clock). */
    ActionResult dayLength(CommandSender actor, World w, int day, int night) {
        return dayLength(actor, w, day, night, true);
    }

    ActionResult dayLength(CommandSender actor, World w, int day, int night, boolean notify) {
        ActionResult m = managed(actor, w, WorldsLink.Aspect.TIME);
        if (m != null) return m;
        boolean vanilla = !DayClock.custom(day, night);
        String refusal = dayLengthRefusal(actor, w);
        if (refusal != null && !(vanilla && plugin.dayLength() != null)) return ActionResult.failed(refusal);
        if (!DayClock.valid(day) || !DayClock.valid(night))
            return ActionResult.failed(t(actor, "durations.bad-minutes", "min", DayClock.MIN_MINUTES, "max", DayClock.MAX_MINUTES));
        DayLength.Setting before = plugin.dayLength().setting(w);
        if (before.day == day && before.night == night && (vanilla || plugin.dayLength().custom(w))) return ActionResult.ok(t(actor, "action.done"));
        return run(actor, dayLengthPreview(actor, w, day, night, notify), w.getName(), w.getName(), () -> {
            plugin.dayLength().set(w, day, night);
            DayLength.Setting after = plugin.dayLength().setting(w);
            return ActionResult.ok(t(actor, "action.done"), before.day + "+" + before.night, after.day + "+" + after.night);
        });
    }

    /** The clock stop of a world whose clock the driver runs: the rule stays off, the driver stops or runs on. */
    ActionResult drivenClock(CommandSender actor, World w, boolean runs) {
        boolean before = plugin.dayLength().clockRuns(w);
        ActionPreview p = preview(WorldActions.CLOCK, Section.CLOCK).world(w.getName())
                .text(t(actor, runs ? "durations.clock-run" : "durations.clock-stop", "world", w.getName()))
                .apiCall("Control clock " + (runs ? "runs" : "stopped") + " (advance_time stays false)")
                .commandNote(t(actor, "durations.no-command")).target("advance_time")
                .change(plugin.actions().show(actor, before), plugin.actions().show(actor, runs)).build();
        return run(actor, p, w.getName(), w.getName(), () -> {
            plugin.dayLength().clock(w, runs);
            return ActionResult.ok(t(actor, "action.done"), before, runs);
        });
    }

    // ---- weather remaining time

    /** "clear", "rain" or "thunder". */
    static String weather(World w) { return w.isThundering() && w.hasStorm() ? "thunder" : w.hasStorm() ? "rain" : "clear"; }

    /**
     * Ticks until the current weather changes: clear counts down the /weather clear time when one is set, else the time
     * until rain; thunder ends with the earlier of rain and thunder.
     */
    static int remaining(World w) {
        return switch (weather(w)) {
            case "clear" -> w.getClearWeatherDuration() > 0 ? w.getClearWeatherDuration() : w.getWeatherDuration();
            case "rain" -> w.getWeatherDuration();
            default -> Math.min(w.getWeatherDuration(), w.getThunderDuration());
        };
    }

    ActionPreview weatherTimePreview(CommandSender viewer, World w, int ticks) {
        String kind = weather(w);
        int before = remaining(w);
        String after = ticks == 0 ? t(viewer, "durations.ends") : DayClock.clock(ticks);
        String api = ticks == 0 ? switch (kind) {
            case "clear" -> "world.setStorm(true)";
            case "rain" -> "world.setStorm(false); setThundering(false)";
            default -> "world.setThundering(false)";
        } : switch (kind) {
            case "clear" -> "world.setClearWeatherDuration(" + ticks + ")";
            case "rain" -> "world.setWeatherDuration(" + ticks + ")";
            default -> "world.setWeatherDuration(" + ticks + "); setThunderDuration(" + ticks + ")";
        };
        String command = ticks == 0 ? plugin.actions().in(w, "weather " + (kind.equals("clear") ? "rain" : kind.equals("rain") ? "clear" : "rain"))
                : plugin.actions().in(w, "weather " + kind + " " + plugin.actions().seconds(ticks / 20));
        return preview(WEATHER_TIME, Section.WEATHER.nodes()).world(w.getName())
                .text(t(viewer, "durations.action-weather", "weather", t(viewer, "weather." + kind), "before", DayClock.clock(before), "after", after, "world", w.getName()))
                .apiCall(api).command(command).commandNote(t(viewer, "durations.weather-cmd-note"))
                .target(kind).change(DayClock.clock(before), after).build();
    }

    /** Lengthens or shortens the current weather by {@code deltaSeconds}; at or below 0 it ends. */
    ActionResult weatherBy(CommandSender actor, World w, int deltaSeconds) {
        return weatherTo(actor, w, DayClock.weatherAfter(remaining(w), deltaSeconds));
    }

    /** Sets the remaining time of the current weather in ticks; 0 ends it as vanilla's own change would. */
    ActionResult weatherTo(CommandSender actor, World w, int ticks) {
        ActionResult m = managed(actor, w, WorldsLink.Aspect.WEATHER);
        if (m != null) return m;
        if (ticks < 0) return ActionResult.failed(t(actor, "durations.bad-seconds", "max", DayClock.MAX_SECONDS));
        String kind = weather(w);
        String before = DayClock.clock(remaining(w));
        return run(actor, weatherTimePreview(actor, w, ticks), w.getName(), w.getName(), () -> {
            if (ticks == 0) {
                switch (kind) {
                    case "clear" -> w.setStorm(true);   // like vanilla when the clear time runs out: rain, its length drawn next tick
                    case "rain" -> { w.setStorm(false); w.setThundering(false); }
                    default -> w.setThundering(false);   // thunder ends, the rain goes on as in vanilla
                }
                return weather(w).equals(kind) ? ActionResult.failed(t(actor, "weather.refused"))
                        : ActionResult.ok(t(actor, "action.done"), before, t(actor, "weather." + weather(w)));
            }
            switch (kind) {
                case "clear" -> w.setClearWeatherDuration(ticks);
                case "rain" -> w.setWeatherDuration(ticks);
                default -> { w.setWeatherDuration(ticks); w.setThunderDuration(ticks); }
            }
            return ActionResult.ok(t(actor, "action.done"), before, DayClock.clock(remaining(w)));
        });
    }

    // ---- effect duration

    ActionPreview effectTimePreview(CommandSender viewer, Player t, String id, String name, PotionEffect now, int after) {
        String afterText = after == 0 ? t(viewer, "durations.removed") : ItemActions.time(after < 0 ? -1 : after / 20);
        String beforeText = ItemActions.time(now.getDuration() < 0 ? -1 : now.getDuration() / 20);
        int amp = now.getAmplifier();
        ActionPreview.Builder b = preview(PlayerAction.EFFECT.id, PlayerAction.EFFECT.nodes).target(t.getName())
                .text(t(viewer, "durations.action-effect", "player", t.getName(), "effect", name, "level", ItemActions.roman(amp + 1), "before", beforeText, "after", afterText));
        if (after == 0) b.apiCall(t.getName() + ".removePotionEffect(" + ItemActions.shortId(id) + ")").command("/effect clear " + t.getName() + " " + id);
        else b.apiCall(t.getName() + ".addPotionEffect(" + ItemActions.shortId(id) + ", " + (after < 0 ? "infinite" : after + " ticks") + ", amplifier " + amp
                        + ", ambient " + now.isAmbient() + ", particles " + now.hasParticles() + ", icon " + now.hasIcon() + ")")
                .command("/effect give " + t.getName() + " " + id + " " + (after < 0 ? "infinite" : Integer.toString(after / 20)) + " " + amp + " " + !now.hasParticles())
                .commandNote(t(viewer, "durations.effect-cmd-note"));
        return b.change(beforeText, afterText).build();
    }

    /**
     * Lengthens or shortens one active effect by {@code deltaSeconds} or makes it infinite, keeping level, ambient,
     * particles and icon; at or below 0 it is removed.
     */
    ActionResult effectTime(CommandSender actor, Player t, String id, String name, int deltaSeconds, boolean infinite) {
        if (!t.isOnline()) return ActionResult.failed(t(actor, "player.refused.offline", "player", t.getName()));
        PotionEffectType type = ItemActions.effectType(id);
        PotionEffect now = type == null ? null : t.getPotionEffect(type);
        if (now == null) return ActionResult.failed(t(actor, "items.refused.no-effect", "effect", name));
        Integer after = DayClock.effectAfter(now.getDuration(), deltaSeconds, infinite);
        if (after == null) return ActionResult.failed(t(actor, "durations.effect-infinite", "effect", name));
        ActionPreview p = effectTimePreview(actor, t, id, name, now, after);
        UUID target = t.getUniqueId();
        return run(actor, p, target.toString(), t.getName(), () -> {
            t.removePotionEffect(type);   // a shorter duration is not taken over an active one, so it is replaced
            if (after == 0) return t.getPotionEffect(type) == null ? ActionResult.ok(t(actor, "action.done"), p.before(), p.after())
                    : ActionResult.failed(t(actor, "player.refused.server"));
            t.addPotionEffect(new PotionEffect(type, after, now.getAmplifier(), now.isAmbient(), now.hasParticles(), now.hasIcon()));
            PotionEffect done = t.getPotionEffect(type);
            return done != null && done.getAmplifier() == now.getAmplifier() ? ActionResult.ok(t(actor, "action.done"), p.before(), p.after())
                    : ActionResult.failed(t(actor, "player.refused.server"));
        });
    }
}
