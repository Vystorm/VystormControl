package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.actions.ActionLogEntry;
import Vystorm.vystorm_core.actions.ActionPreview;
import Vystorm.vystorm_core.compat.gamerule.GameRuleInfo;
import Vystorm.vystorm_core.compat.gamerule.GameRuleKind;
import Vystorm.vystorm_core.compat.gamerule.RuleClaim;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.panel.PanelAction;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;

/** The game-rule tab of {@link WorldMenu}: search, categories, rule rows with badges, the detail card, pending changes and the last log line. Server thread only. */
final class WorldRulesPage {
    private final WorldMenu wm;

    WorldRulesPage(WorldMenu wm) { this.wm = wm; }

    private List<RuleList.Row> rows(Player p, World w, List<GameRuleInfo> all) {
        var gr = wm.plugin.core().compat().gameRules();
        List<RuleList.Row> rows = new ArrayList<>();
        for (GameRuleInfo i : all) rows.add(new RuleList.Row(i.id(), gr.label(p, i.id()), wm.plugin.english(i.id()), i.vanillaId(), i.legacyName(), i.category().key(), i.changed()));
        return rows;
    }

    /** {shown, all} for the counter "8 of 59". */
    int[] ruleCounts(Player p, ControlState.View v, World w) {
        List<GameRuleInfo> all = wm.plugin.core().compat().gameRules().rules(w);
        return new int[]{RuleList.filter(rows(p, w, all), v.category, v.search, v.changedOnly, v.favourites, v.recent).size(), all.size()};
    }

    Ui.Input search(ControlState.View v) {
        Lang lang = wm.plugin.lang();
        return Ui.input("search", Look.on() ? "" : lang.ref("rules.search")).value(v.search).placeholder(lang.ref("rules.search-hint")).maxLength(32)
                .search((a, value) -> { wm.plugin.state().of(a.player().getUniqueId()).search = value == null ? "" : value; a.refresh(); return Result.ok(); });
    }

    Ui.Toggle changedOnly(ControlState.View v) {
        return Look.asSwitch(Ui.toggle("changed-only", wm.plugin.lang().ref("rules.changed-only")).value(v.changedOnly)
                .onChange((a, value) -> { wm.plugin.state().of(a.player().getUniqueId()).changedOnly = value; a.refresh(); return Result.ok(); }));
    }

    Ui.Element<?>[] rules(PanelContext ctx, ControlState.View v, World w) {
        Lang lang = wm.plugin.lang();
        Player p = ctx.player();
        boolean look = Look.on();
        var gr = wm.plugin.core().compat().gameRules();
        List<GameRuleInfo> all = gr.rules(w);
        Map<String, GameRuleInfo> byId = new LinkedHashMap<>();
        for (GameRuleInfo i : all) byId.put(i.id(), i);
        List<RuleList.Row> shown = RuleList.filter(rows(p, w, all), v.category, v.search, v.changedOnly, v.favourites, v.recent);
        Map<String, Object> pending = v.pending(w.getName());
        Map<WorldsLink.Aspect, String> managed = wm.plugin.worlds().managed(w.getName());

        Ui.Select cats = Ui.select("category", look ? "" : lang.ref("rules.category"));
        if (look) Look.chips(cats); else cats.segmented();
        for (String tab : RuleList.TABS)
            cats.option(tab, tab.equals("favourites") ? ctx.text("cat.favourites-n", "count", v.favourites.size()) : lang.ref("cat." + tab));
        cats.value(v.category).onChange((a, value) -> { wm.plugin.state().of(a.player().getUniqueId()).category = value; a.refresh(); return Result.ok(); });

        String sel = v.selected != null && byId.containsKey(v.selected) ? v.selected : shown.isEmpty() ? null : shown.getFirst().id();
        Ui.Box list = Ui.col().id("rules").gap(2).scrollY(look ? WorldMenu.LIST_PX : 300);
        if (shown.isEmpty()) list.child(Ui.text(ctx.text("rules.none")).style(Ui.TextStyle.MUTED));
        for (RuleList.Row r : shown)
            list.child(look ? listRow(ctx, v, w, byId.get(r.id()), pending, managed, r.id().equals(sel)) : row(ctx, v, w, byId.get(r.id()), pending, managed));
        Ui.Box detail = Ui.col().gap(Look.has(Look.FORM_ROWS) ? 1 : look ? 2 : 4);
        detail.grow(2);
        if (sel != null) detail(ctx, detail, v, w, byId.get(sel), pending);

        List<Ui.Element<?>> pendingLines = new ArrayList<>();
        if (!pending.isEmpty()) {
            List<String> parts = new ArrayList<>();
            for (Map.Entry<String, Object> e : pending.entrySet()) {
                GameRuleInfo i = byId.get(e.getKey());
                parts.add(e.getKey() + " " + wm.plugin.actions().show(p, i == null ? null : i.value()) + " -> " + wm.plugin.actions().show(p, e.getValue()));
            }
            pendingLines.add(Ui.text(ctx.text("rules.pending", "changes", String.join(", ", parts))).style(Ui.TextStyle.WARN)
                    .tooltip(ctx.text("rules.pending-hint")));
            if (!Look.on()) pendingLines.add(Ui.text(ctx.text("rules.pending-hint")).style(Ui.TextStyle.MUTED));
        }

        List<Ui.Element<?>> out = new ArrayList<>();
        if (look) {
            out.add(cats);
            Ui.Box left = Ui.col().gap(4).grow(3).child(Look.card(Ui.col()).child(list));
            pendingLines.forEach(left::child);
            left.child(Look.small(Ui.text(ctx.text("rules.vanilla-note")).style(Ui.TextStyle.MUTED).maxLines(2)));
            Ui.Box right = Ui.col().gap(4).grow(2).child(Look.card(detail));
            out.add(Ui.row().gap(8).children(left, right));
            return out.toArray(Ui.Element[]::new);
        }
        detail.child(Ui.text(ctx.text("rules.vanilla-note")).style(Ui.TextStyle.MUTED));
        list.grow(3);
        Ui.Box bar = Ui.row().gap(8).children(search(v), Ui.text(ctx.text("rules.count", "shown", shown.size(), "all", all.size())).style(Ui.TextStyle.MUTED), changedOnly(v));
        out.add(bar);
        out.add(cats);
        out.add(Ui.row().gap(8).children(list, detail));
        out.addAll(pendingLines);
        out.add(lastLine(ctx, w));
        return out.toArray(Ui.Element[]::new);
    }

    /** The badge of a rule row: set by Worlds / another plugin (blue), pending (gold), changed (orange), new in 26.x; null = none. */
    private Ui.Badge badge(PanelContext ctx, World w, GameRuleInfo i, Map<String, Object> pending, Map<WorldsLink.Aspect, String> managed) {
        var gr = wm.plugin.core().compat().gameRules();
        WorldsLink.Aspect lock = WorldActions.lockOf(i.id());
        List<RuleClaim> claims = gr.claims().claims(w.getName(), i.id());
        // on the screen layout every badge is a filled chip (a plain badge has the card's own colour there)
        // as in the mock-up: "pending" is a filled gold chip, the others are tinted chips (filled ones on a Core without them)
        if (lock != null && managed.containsKey(lock)) return Look.tinted(Ui.badge(ctx.text("badge.worlds")).color(WorldMenu.BLUE));
        if (!claims.isEmpty()) return Look.tinted(Ui.badge(ctx.text("badge.claimed", "plugin", claims.getFirst().plugin())).color(WorldMenu.BLUE));
        if (pending.containsKey(i.id())) return Look.solid(Ui.badge(ctx.text("badge.pending")).color(wm.GOLD));
        if (i.changed()) return Look.tinted(Ui.badge(ctx.text("badge.changed")).color(wm.ORANGE));
        if (i.legacyName() == null) return Look.on() ? Look.tinted(Ui.badge(ctx.text("badge.new")).color(wm.GREY)) : Ui.badge(ctx.text("badge.new"));
        return null;
    }

    /** The value control of a rule: a toggle or a number field, both staged as pending. */
    private Ui.Element<?> valueControl(World w, GameRuleInfo i, Map<String, Object> pending, boolean locked) {
        String id = i.id();
        Object shown = pending.getOrDefault(id, i.value());
        if (i.kind() == GameRuleKind.BOOLEAN)
            return Look.asSwitch(Ui.toggle("v-" + id, " ").value(Boolean.TRUE.equals(shown)).disabled(locked).onChange((a, value) -> stage(a, w, i, value)));
        int n = shown instanceof Number num ? num.intValue() : 0;
        double[] range = WorldMenu.numberRange(i.min(), i.max(), n);
        return Look.compact(Ui.number("v-" + id, "").range(range[0], range[1], range[2]).value(n).disabled(locked)
                .onChange((a, value) -> stage(a, w, i, (int) Math.round(value))));
    }

    /** One rule as a list row of the screen layout: star, name with the vanilla id under it, badge, switch or number. */
    private Ui.Element<?> listRow(PanelContext ctx, ControlState.View v, World w, GameRuleInfo i, Map<String, Object> pending,
                                  Map<WorldsLink.Aspect, String> managed, boolean selected) {
        Lang lang = wm.plugin.lang();
        Player p = ctx.player();
        var gr = wm.plugin.core().compat().gameRules();
        String id = i.id();
        boolean fav = v.favourites.contains(id);
        WorldsLink.Aspect lock = WorldActions.lockOf(id);
        boolean locked = lock != null && managed.containsKey(lock);
        Ui.Box r = Look.listRow(Ui.row().id("row-" + id).gap(6), selected);
        r.child(Look.rowTarget(Ui.button("sel-" + id).label(gr.label(p, id)).ghost().tooltip(gr.description(p, id))
                .onClick(a -> { wm.plugin.state().of(a.player().getUniqueId()).selected = id; a.refresh(); return Result.ok(); })));
        r.child(Ui.button("fav-" + id).label(Component.text(fav ? "★" : "☆").color(TextColor.fromHexString(fav ? wm.GOLD : "#6b7380"))).ghost().width(24)
                .tooltip(lang.ref(fav ? "rules.unfavourite" : "rules.favourite"))
                .onClick(a -> { wm.plugin.toggleFavourite(a.player(), id); a.refresh(); return Result.ok(); }));
        r.child(Ui.col().gap(1).grow(5).children(Ui.text(gr.label(p, id)).nowrap(), Look.small(Ui.text(i.vanillaId()).style(Ui.TextStyle.MUTED).nowrap())));
        Ui.Badge b = badge(ctx, w, i, pending, managed);
        Ui.Box chip = Ui.row().width(96);
        chip.child(b != null ? b : Ui.spacer(1));
        r.child(chip);
        r.child(Ui.row().width(64).justify(Ui.Justify.END).child(valueControl(w, i, pending, locked)));
        return r;
    }

    private Ui.Element<?> row(PanelContext ctx, ControlState.View v, World w, GameRuleInfo i, Map<String, Object> pending, Map<WorldsLink.Aspect, String> managed) {
        Lang lang = wm.plugin.lang();
        Player p = ctx.player();
        var gr = wm.plugin.core().compat().gameRules();
        String id = i.id();
        boolean fav = v.favourites.contains(id);
        Ui.Box r = Ui.row().gap(6);
        r.child(Ui.button("fav-" + id).label(fav ? "★" : "☆").ghost().tooltip(lang.ref(fav ? "rules.unfavourite" : "rules.favourite"))
                .onClick(a -> { wm.plugin.toggleFavourite(a.player(), id); a.refresh(); return Result.ok(); }));
        r.child(Ui.button("sel-" + id).label(gr.label(p, id)).ghost().tooltip(id + (i.legacyName() != null && !i.legacyName().equals(i.vanillaId()) ? " (1.20.6: " + i.legacyName() + ")" : ""), gr.description(p, id))
                .onClick(a -> { wm.plugin.state().of(a.player().getUniqueId()).selected = id; a.refresh(); return Result.ok(); }));
        r.child(Ui.text(i.vanillaId()).style(Ui.TextStyle.MUTED));
        WorldsLink.Aspect lock = WorldActions.lockOf(id);
        boolean locked = lock != null && managed.containsKey(lock);
        Ui.Badge b = badge(ctx, w, i, pending, managed);
        if (b != null) r.child(b);
        r.child(valueControl(w, i, pending, locked));
        return r;
    }

    private Result stage(PanelAction a, World w, GameRuleInfo i, Object value) {
        ControlState.View v = wm.plugin.state().of(a.player().getUniqueId());
        GameRuleInfo now = wm.plugin.core().compat().gameRules().rule(w, i.id()).orElse(i);
        v.stage(w.getName(), i.id(), now.value(), value);
        v.notice = null;
        a.refresh();
        return Result.ok();
    }

    private void detail(PanelContext ctx, Ui.Box box, ControlState.View v, World w, GameRuleInfo i, Map<String, Object> pending) {
        Lang lang = wm.plugin.lang();
        Player p = ctx.player();
        var gr = wm.plugin.core().compat().gameRules();
        Object after = pending.getOrDefault(i.id(), i.value());
        box.child(Ui.heading(gr.label(p, i.id())).level(2));
        box.child(Look.small(Ui.text(i.vanillaId() + (i.legacyName() != null && !i.legacyName().equals(i.vanillaId()) ? "  (1.20.6: " + i.legacyName() + ")" : "")
                + (i.inverted() ? "  " + ctx.text("rules.inverted") : "")).style(Ui.TextStyle.MUTED)));
        box.child(Ui.text(gr.description(p, i.id())).maxLines(Look.on() ? 2 : 0));
        StringBuilder others = new StringBuilder();
        for (World o : Bukkit.getWorlds()) {
            if (o.equals(w)) continue;
            if (!others.isEmpty()) others.append(" | ");
            others.append(o.getName()).append(' ').append(gr.value(o, i.id()).map(x -> wm.plugin.actions().show(p, x)).orElse("-"));
        }
        Ui.Kv kv = Look.valuesRight(Ui.kv()).row(lang.ref("detail.now"), wm.plugin.actions().show(p, i.value())).row(lang.ref("detail.after"), wm.plugin.actions().show(p, after))
                .row(lang.ref("detail.default"), i.defaultValue() == null ? "-" : wm.plugin.actions().show(p, i.defaultValue()))
                .row(lang.ref("detail.category"), gr.categoryLabel(p, i.category()))
                .row(lang.ref("detail.others"), others.isEmpty() ? "-" : others.toString());
        if (i.kind() == GameRuleKind.INTEGER) kv.row(lang.ref("detail.range"), i.min() + " .. " + (i.max() == Integer.MAX_VALUE ? "∞" : i.max()));
        for (RuleClaim c : gr.claims().claims(w.getName(), i.id())) kv.row(lang.ref("detail.claimed"), c.plugin() + (c.reason().isEmpty() ? "" : ": " + c.reason()));
        box.child(kv);
        String id = i.id();
        box.child(Ui.row().gap(4).children(
                Ui.button("all-worlds").label(lang.ref("detail.all-worlds")).confirm(lang.ref("detail.all-worlds"), ctx.text("detail.all-worlds-confirm", "rule", id, "value", wm.plugin.actions().show(p, after)))
                        .onClick(a -> allWorlds(a, w, id, after)).grow(1),
                Ui.button("reset").label(lang.ref("detail.reset")).disabled(i.defaultValue() == null)
                        .onClick(a -> i.defaultValue() == null ? Result.error("-") : stage(a, w, i, i.defaultValue())).grow(1)));
        ActionPreview preview = wm.plugin.actions().rulePreview(p, w, i, after, Section.RULES.nodes());
        String command = preview.command() == null ? "-" : preview.command();
        if (Look.has(Look.FORM_ROWS)) {   // the API call with its caption beside it, the long command with its caption above (as in the mock-up)
            box.child(Look.captioned(ctx.text("detail.api"), preview.apiCall()));
            box.child(Look.small(Ui.text(ctx.text("detail.command")).style(Ui.TextStyle.MUTED)));
            box.child(Look.code(Ui.text(command)).nowrap());
            return;
        }
        if (Look.on()) {   // one inset box with both lines (the page has no room for two captions and two boxes)
            box.child(Look.code(Ui.lines(ctx.text("detail.api") + " " + preview.apiCall(), ctx.text("detail.command") + " " + command).nowrap()));
            return;
        }
        box.child(Ui.text(ctx.text("detail.api")).style(Ui.TextStyle.MUTED));
        box.child(Ui.text(preview.apiCall()));
        box.child(Ui.text(ctx.text("detail.command")).style(Ui.TextStyle.MUTED));
        box.child(Ui.text(command));
    }

    private Result allWorlds(PanelAction a, World from, String id, Object value) {
        Player p = a.player();
        int ok = 0, failed = 0;
        for (World o : Bukkit.getWorlds()) {
            Object now = wm.plugin.core().compat().gameRules().value(o, id).orElse(null);
            if (now == null || now.equals(value)) continue;
            if (wm.plugin.actions().rule(p, o, id, value).isOk()) ok++; else failed++;
        }
        ControlState.View v = wm.plugin.state().of(p.getUniqueId());
        v.pending(from.getName()).remove(id);
        v.used(id);
        v.notice = wm.plugin.lang().plain(p, "detail.all-worlds-done", "ok", ok, "failed", failed);
        a.refresh();
        return failed == 0 ? Result.ok(v.notice) : Result.error(v.notice);
    }

    Ui.Button[] footer(PanelContext ctx, ControlState.View v, World w) {
        Lang lang = wm.plugin.lang();
        Map<String, Object> pending = v.pending(w.getName());
        int n = pending.size();
        List<String> lines = new ArrayList<>();
        for (Map.Entry<String, Object> e : pending.entrySet()) lines.add(e.getKey() + " = " + e.getValue());
        Ui.Button copy = Ui.button("copy").label(lang.ref("footer.copy")).onClick(a -> copy(a, w));
        Ui.Button discard = Ui.button("discard").label(lang.ref("footer.discard")).disabled(n == 0).onClick(a -> {
            wm.plugin.state().of(a.player().getUniqueId()).pending(w.getName()).clear();
            a.refresh();
            return Result.ok();
        });
        Ui.Button apply = Ui.button("apply").label(ctx.text(n == 1 ? "footer.apply-one" : "footer.apply", "count", n)).primary().disabled(n == 0)
                .confirm(lang.ref("footer.confirm-title"), ctx.text("footer.confirm-text", "world", w.getName(), "changes", String.join(", ", lines)))
                .onClick(a -> applyPending(a, w));
        return new Ui.Button[]{copy, discard, apply};
    }

    private Result copy(PanelAction a, World w) {
        Player p = a.player();
        ControlState.View v = wm.plugin.state().of(p.getUniqueId());
        Map<String, Object> pending = v.pending(w.getName());
        var gr = wm.plugin.core().compat().gameRules();
        if (pending.isEmpty() && v.selected != null) {
            gr.rule(w, v.selected).ifPresent(i -> wm.plugin.core().admin().actions().copyAsCommand(p, wm.plugin.actions().rulePreview(p, w, i, i.value(), Section.RULES.nodes())));
            return Result.ok();
        }
        for (Map.Entry<String, Object> e : pending.entrySet())
            gr.rule(w, e.getKey()).ifPresent(i -> wm.plugin.core().admin().actions().copyAsCommand(p, wm.plugin.actions().rulePreview(p, w, i, e.getValue(), Section.RULES.nodes())));
        return Result.ok(wm.plugin.lang().plain(p, "footer.copied"));
    }

    Result applyPending(PanelAction a, World w) {
        String message = applyPending(a.player(), w);
        a.refresh();
        return wm.plugin.state().of(a.player().getUniqueId()).notice == null ? Result.ok(message) : Result.error(message);
    }

    String applyPending(Player p, World w) {
        ControlState.View v = wm.plugin.state().of(p.getUniqueId());
        Map<String, Object> pending = new LinkedHashMap<>(v.pending(w.getName()));
        List<String> problems = new ArrayList<>();
        int ok = wm.plugin.actions().apply(p, w, pending, problems);
        v.pending(w.getName()).clear();
        for (String id : pending.keySet()) v.used(id);
        v.notice = problems.isEmpty() ? null : wm.plugin.lang().plain(p, "footer.applied-partly", "ok", ok, "problems", String.join("; ", problems));
        return problems.isEmpty() ? wm.plugin.lang().plain(p, "footer.applied", "count", ok) : v.notice;
    }

    /** The last change made through this menu in this world (or "nothing yet"), as one line. */
    private String lastText(PanelContext ctx, World w) {
        List<ActionLogEntry> recent = wm.plugin.core().admin().actions().log(wm.plugin.owner()).recent(50);
        for (ActionLogEntry e : recent) {
            if (!e.world().isEmpty() && !e.world().equals(w.getName())) continue;
            Catalog.Entry what = Catalog.ofAction(e.action());
            if (what != null && what.area() == Catalog.Area.PLAYER) continue;   // the player page shows its own last line
            String when = java.time.format.DateTimeFormatter.ofPattern("HH:mm").withZone(java.time.ZoneId.systemDefault()).format(e.time());
            return ctx.text("last.line", "action", e.target().isEmpty() ? e.action() : e.target(), "before", e.before(), "after", e.after(),
                    "world", e.world(), "actor", e.actorName(), "time", when, "result", e.result());
        }
        return ctx.text("last.none");
    }

    /** The same as {note, status, colour} for the bottom bar: "Last: spawn_patrols true -> false (world)" and "by Admin1, 17:40". */
    String[] lastParts(PanelContext ctx, World w) {
        List<ActionLogEntry> recent = wm.plugin.core().admin().actions().log(wm.plugin.owner()).recent(50);
        for (ActionLogEntry e : recent) {
            if (!e.world().isEmpty() && !e.world().equals(w.getName())) continue;
            Catalog.Entry what = Catalog.ofAction(e.action());
            if (what != null && what.area() == Catalog.Area.PLAYER) continue;
            String when = java.time.format.DateTimeFormatter.ofPattern("HH:mm").withZone(java.time.ZoneId.systemDefault()).format(e.time());
            String note = ctx.text("items.last-rule-note", "action", e.target().isEmpty() ? e.action() : e.target(), "before", e.before(), "after", e.after(), "world", e.world());
            String status = ctx.text("items.last-rule-status", "actor", e.actorName(), "time", when, "result", e.result());
            return new String[]{note, status, e.result().toLowerCase(java.util.Locale.ROOT).startsWith("ok") ? "ok" : "danger"};
        }
        return new String[]{ctx.text("last.none"), "", "muted"};
    }

    private Ui.Element<?> lastLine(PanelContext ctx, World w) {
        return Ui.text(lastText(ctx, w)).style(Ui.TextStyle.MUTED).id("last");
    }

    /** The page's own elements plus, on an older Core, the last-change line (the screen layout shows it in the bottom bar). */
    Ui.Element<?>[] withLast(PanelContext ctx, World w, List<Ui.Element<?>> out) {
        if (!Look.on()) out.add(lastLine(ctx, w));
        return out.toArray(Ui.Element[]::new);
    }
}
