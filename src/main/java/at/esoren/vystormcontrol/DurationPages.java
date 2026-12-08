package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.actions.ActionResult;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.panel.PanelAction;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;

/**
 * The 0.5.0 duration parts of the World menu: the "Day length" card on the Time page and the "Remaining time" card on
 * the Weather page, as screen elements in the approved look and as chest rows ({@link ControlChest#time}). Every change
 * goes through {@link DurationActions}.
 */
final class DurationPages {
    private final FullMode plugin;

    DurationPages(FullMode plugin) { this.plugin = plugin; }

    private Result answer(PanelAction a, ActionResult r) {
        ControlState.View v = plugin.state().of(a.player().getUniqueId());
        v.notice = r.isOk() ? null : (r.message().isEmpty() ? plugin.lang().plain(a.player(), "result." + r.code()) : r.message());
        if (r.code().equals(ActionResult.NO_PERMISSION)) v.notice = plugin.lang().plain(a.player(), "result.no-permission-node", "node", r.message());
        a.refresh();
        return r.isOk() ? Result.ok(r.message()) : Result.error(v.notice == null ? r.code() : v.notice);
    }

    private boolean may(Player p, List<String> nodes) { return plugin.core().admin().actions().missing(p, nodes) == null; }

    // ---- day length (Time page)

    Ui.Section dayLength(PanelContext ctx, World w) {
        Lang lang = plugin.lang();
        Player p = ctx.player();
        DayLength dl = plugin.dayLength();
        Ui.Section s = Ui.section(lang.ref("durations.title")).list();
        if (dl == null) return s.child(Ui.text(ctx.text("durations.day-off")).style(Ui.TextStyle.MUTED));
        DayLength.Setting now = dl.setting(w);
        String owner = DayLength.hasDayCycle(w) && dl.enabled() ? dl.owner(w) : null;
        Ui.Box head = Ui.row().gap(6).child(Ui.text(ctx.text("durations.now", "day", now.day, "night", now.night,
                "total", DayClock.fullDayMinutes(now.day, now.night))).grow(3));
        if (owner != null) head.child(Look.tinted(Ui.badge(ctx.text("badge.claimed", "plugin", owner)).color(WorldMenu.BLUE)));
        else if (dl.custom(w)) head.child(Look.tinted(Ui.badge(ctx.text("durations.badge-custom")).color(WorldMenu.ORANGE)));
        s.child(head);
        String refusal = plugin.durations().dayLengthRefusal(p, w);
        if (refusal != null) {
            s.child(Ui.text(refusal).style(owner != null ? Ui.TextStyle.WARN : Ui.TextStyle.MUTED).maxLines(3));
            if (dl.custom(w) || now.custom()) s.child(vanillaButton(ctx, w, now));
            return s;
        }
        if (!may(p, DurationActions.DAY_LENGTH_NODES)) {
            return s.child(Ui.text(ctx.text("menu.denied", "node", plugin.core().admin().actions().missing(p, DurationActions.DAY_LENGTH_NODES))).style(Ui.TextStyle.MUTED));
        }
        s.child(part(ctx, w, true, now));
        s.child(part(ctx, w, false, now));
        s.child(vanillaButton(ctx, w, now));
        s.child(Look.small(Ui.text(ctx.text("durations.day-note")).style(Ui.TextStyle.MUTED)).maxLines(3));
        return s;
    }

    private Ui.Button vanillaButton(PanelContext ctx, World w, DayLength.Setting now) {
        return Ui.button("daylength-vanilla").label(plugin.lang().ref("durations.vanilla")).disabled(!now.custom())
                .onClick(a -> answer(a, plugin.durations().dayLength(a.player(), w, DayClock.VANILLA_MINUTES, DayClock.VANILLA_MINUTES)));
    }

    /** One line: "Day" (or "Night"), quick choices and a number field 1..120. */
    private Ui.Box part(PanelContext ctx, World w, boolean day, DayLength.Setting now) {
        Lang lang = plugin.lang();
        String key = day ? "day" : "night";
        int value = day ? now.day : now.night;
        Ui.Select quick = Ui.select("daylength-" + key, Look.on() ? "" : lang.ref("durations." + key));
        if (Look.on()) Look.chips(quick); else quick.segmented();
        for (int m : DayClock.QUICK) quick.option(Integer.toString(m), ctx.text("weather.minutes", "minutes", m));
        if (!DayClock.QUICK.contains(value)) quick.option(Integer.toString(value), ctx.text("weather.minutes", "minutes", value));
        quick.value(Integer.toString(value)).onChange((a, chosen) -> {
            int m;
            try { m = Integer.parseInt(chosen); } catch (NumberFormatException bad) { return Result.error("?"); }
            return change(a, w, day, m);
        });
        Ui.NumberField number = Look.compact(Ui.number("daylength-" + key + "-minutes", Look.on() ? "" : lang.ref("durations.minutes"))
                .range(DayClock.MIN_MINUTES, DayClock.MAX_MINUTES, 1).value(value)
                .onChange((a, typed) -> change(a, w, day, (int) Math.round(typed))));
        Ui.Box row = Ui.row().gap(6);
        if (Look.on()) row.child(Ui.text(ctx.text("durations." + key)).style(Ui.TextStyle.MUTED).nowrap().width(40));
        return row.child(quick.grow(3)).child(number.width(64));
    }

    private Result change(PanelAction a, World w, boolean day, int minutes) {
        DayLength.Setting now = plugin.dayLength().setting(w);
        return answer(a, plugin.durations().dayLength(a.player(), w, day ? minutes : now.day, day ? now.night : minutes));
    }

    // ---- weather remaining time (Weather page)

    Ui.Section weatherTime(PanelContext ctx, World w) {
        Lang lang = plugin.lang();
        String kind = DurationActions.weather(w);
        int left = DurationActions.remaining(w);
        Ui.Section s = Ui.section(lang.ref("durations.weather-title")).list()
                .child(Ui.text(ctx.text("durations.weather-left", "weather", ctx.text("weather." + kind), "time", DayClock.clock(left))));
        Ui.Box steps = Ui.row().gap(4);
        for (int d : DurationActions.WEATHER_STEPS)
            steps.child(Ui.button("weather-time" + (d < 0 ? "-m" : "-p") + Math.abs(d)).label(ctx.text(d < 0 ? "durations.minus" : "durations.plus", "minutes", Math.abs(d) / 60))
                    .grow(1).onClick(a -> answer(a, plugin.durations().weatherBy(a.player(), w, d))));
        s.child(steps);
        s.child(Look.inline(Ui.input("weather-time-set", lang.ref("durations.set-to")).chars(Ui.Chars.INTEGER).maxLength(7).value(Integer.toString(left / 20))
                .onChange((a, value) -> {
                    long secs;
                    try { secs = Long.parseLong(value == null ? "" : value.trim()); } catch (NumberFormatException bad) { secs = -1; }
                    int ticks = DayClock.weatherSetTo(secs);
                    if (ticks < 0) return Result.error(lang.plain(a.player(), "durations.bad-seconds", "max", DayClock.MAX_SECONDS));
                    return answer(a, plugin.durations().weatherTo(a.player(), w, ticks));
                })));
        Object cycle = plugin.core().compat().gameRules().value(w, DayLength.WEATHER_CYCLE).orElse(Boolean.TRUE);
        s.child(Look.small(Ui.text(ctx.text(Boolean.TRUE.equals(cycle) ? "durations.weather-note" : "durations.weather-frozen")).style(Ui.TextStyle.MUTED)).maxLines(3));
        return s;
    }

    // ---- chest rows (ControlChest.time, five rows)

    /** Day length in slots 10..12 (left +1 min, right -1, shift +-10), remaining weather in slots 28..34. */
    static void chest(FullMode plugin, ControlChest c, Player p, World w, boolean time, boolean weather, Runnable reopen) {
        if (time && plugin.dayLength() != null && !plugin.worlds().managed(w.getName()).containsKey(WorldsLink.Aspect.TIME)
                && plugin.core().admin().actions().missing(p, DurationActions.DAY_LENGTH_NODES) == null) {
            DayLength.Setting now = plugin.dayLength().setting(w);
            String refusal = plugin.durations().dayLengthRefusal(p, w);
            if (refusal != null) c.put(10, Material.PAPER, c.t(p, "durations.title"), List.of(refusal), null);
            else {
                List<String> lore = List.of(c.t(p, "durations.chest-minutes"));
                c.put(10, Material.DAYLIGHT_DETECTOR, c.t(p, "durations.chest-day", "minutes", now.day), lore,
                        (v, click) -> c.after(v, plugin.durations().dayLength(v, w, step(now.day, click), now.night), reopen));
                c.put(11, Material.BLACK_BED, c.t(p, "durations.chest-night", "minutes", now.night), lore,
                        (v, click) -> c.after(v, plugin.durations().dayLength(v, w, now.day, step(now.night, click)), reopen));
            }
            if (now.custom())
                c.put(12, Material.BARRIER, c.t(p, "durations.vanilla"), List.of(plugin.durations().lengths(p, now.day, now.night)),
                        (v, click) -> c.after(v, plugin.durations().dayLength(v, w, DayClock.VANILLA_MINUTES, DayClock.VANILLA_MINUTES), reopen));
        }
        if (weather && !plugin.worlds().managed(w.getName()).containsKey(WorldsLink.Aspect.WEATHER)) {
            String kind = DurationActions.weather(w);
            c.put(31, Material.CLOCK, c.t(p, "durations.weather-left", "weather", c.t(p, "weather." + kind), "time", DayClock.clock(DurationActions.remaining(w))),
                    List.of(c.t(p, "durations.chest-end")), (v, click) -> c.after(v, plugin.durations().weatherTo(v, w, 0), reopen));
            int[] slots = {28, 29, 33, 34};
            for (int i = 0; i < slots.length; i++) {
                int d = DurationActions.WEATHER_STEPS.get(i);
                c.put(slots[i], d < 0 ? Material.RED_DYE : Material.LIME_DYE, c.t(p, d < 0 ? "durations.minus" : "durations.plus", "minutes", Math.abs(d) / 60), List.of(),
                        (v, click) -> c.after(v, plugin.durations().weatherBy(v, w, d), reopen));
            }
        }
    }

    /** Chest click on a minutes tile: left +1, right -1, shift +-10, kept within 1..120. */
    static int step(int minutes, ClickType click) {
        int by = click != null && click.isShiftClick() ? 10 : 1;
        return DayClock.clampMinutes(minutes + (click != null && click.isRightClick() ? -by : by));
    }

    /** Chest click on an effect: left removes (as before), right +1 min, shift-right +5 min, shift-left -1 min, Q infinite. */
    static int[] effectClick(ClickType click) {
        if (click == null) return null;
        return switch (click) {
            case RIGHT -> new int[]{60, 0};
            case SHIFT_RIGHT -> new int[]{300, 0};
            case SHIFT_LEFT -> new int[]{-60, 0};
            case DROP, CONTROL_DROP -> new int[]{0, 1};
            default -> null;
        };
    }
}
