package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.actions.ActionPreview;
import Vystorm.vystorm_core.actions.ActionResult;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.panel.PanelAction;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import java.util.List;
import java.util.function.BiFunction;
import org.bukkit.entity.Player;

/**
 * The Server pages Functions and Broadcast, 0.5.0, in the look of the other Server pages: a list or the form on the
 * left, what will run on the right, and the bottom bar with Copy as command, Cancel and Run. Runs go through
 * {@link ServerTools}; running a function and a broadcast to all players ask once more on the server.
 */
final class ServerToolsPage {
    static final int MAX_ROWS = 60;

    private final FullMode plugin;

    ServerToolsPage(FullMode plugin) { this.plugin = plugin; }

    private EntryState state(Player p) { return plugin.state().of(p.getUniqueId()).entries; }

    private static Ui.Box card(Ui.Box box) { return Look.on() ? Look.card(box) : box; }

    private Ui.Element<?> group(PanelContext ctx, String key, Object... args) { return Look.group(ctx.text(key, args), ctx.text(key, args)); }

    static boolean has(ServerPage page) { return page == ServerPage.FUNCTIONS || page == ServerPage.BROADCAST; }

    private Result answer(PanelAction a, ActionResult r) {
        ControlState.View v = plugin.state().of(a.player().getUniqueId());
        v.notice = r.isOk() ? (r.message().isEmpty() || r.message().equals(plugin.lang().plain(a.player(), "action.done")) ? null : r.message())
                : (r.message().isEmpty() ? plugin.lang().plain(a.player(), "result." + r.code()) : r.message());
        if (r.code().equals(ActionResult.NO_PERMISSION)) v.notice = plugin.lang().plain(a.player(), "result.no-permission-node", "node", r.message());
        a.refresh();
        return r.isOk() ? Result.ok(r.message()) : Result.error(v.notice == null ? r.code() : v.notice);
    }

    private Result confirmed(PanelAction a, ActionPreview preview, BiFunction<Player, Boolean, ActionResult> action) {
        ActionResult first = action.apply(a.player(), false);
        if (!first.code().equals(ActionResult.NEEDS_CONFIRM)) return answer(a, first);
        String text = preview == null ? plugin.lang().plain(a.player(), "player.confirm-text") : preview.text();
        a.closeAndThen(p -> plugin.serverMenu().askConfirm(p, text, action));
        return Result.ok();
    }

    /** The preview of the page's form (Copy and Run in the bottom bar), or null when nothing is chosen or typed. */
    ActionPreview preview(Player viewer, ServerPage page) {
        EntryState e = state(viewer);
        ServerTools tools = plugin.serverTools();
        if (page == ServerPage.FUNCTIONS) {
            if (e.function == null || !ServerTools.functions().contains(e.function)) return null;
            return tools.functionPreview(viewer, e.function, e.schedule && maySchedule(viewer), e.scheduleSeconds);
        }
        String text = LogLines.clean(e.broadcastText).trim();
        return text.isEmpty() ? null : tools.broadcastPreview(viewer, e.broadcastKind, e.broadcastTo, text);
    }

    private ActionResult run(Player p, ServerPage page, boolean ok) {
        EntryState e = state(p);
        if (page == ServerPage.FUNCTIONS) return plugin.serverTools().function(p, e.function, e.schedule && maySchedule(p), e.scheduleSeconds, ok);
        return plugin.serverTools().broadcast(p, e.broadcastKind, e.broadcastTo, e.broadcastText, ok);
    }

    private boolean mayRun(Player p) { return plugin.serverMenu().may(p, ServerAction.FUNCTION_RUN); }

    private boolean maySchedule(Player p) { return plugin.serverMenu().may(p, ServerAction.FUNCTION_SCHEDULE); }

    // ---- functions

    Ui.Element<?>[] functions(PanelContext ctx, ControlState.View v) {
        Lang lang = plugin.lang();
        Player viewer = ctx.player();
        EntryState e = v.entries;
        if (!mayRun(viewer)) e.schedule = true;
        if (!maySchedule(viewer)) e.schedule = false;
        List<String> all = ServerTools.functions(), shown = ServerTools.functions(v.serverSearch);
        if (e.function != null && !all.contains(e.function)) e.function = null;
        Ui.Box list = Ui.col().id("fn-list").gap(2).scrollY(Look.on() ? ServerMenu.LIST_PX : 300);
        if (shown.isEmpty()) list.child(Ui.text(ctx.text(all.isEmpty() ? "entries.functions.empty" : "home.none")).style(Ui.TextStyle.MUTED));
        for (String f : shown.subList(0, Math.min(MAX_ROWS, shown.size()))) {
            Ui.Box r = Look.listRow(Ui.row().gap(6), f.equals(e.function));
            r.child(Look.rowTarget(Ui.button(WorldToolsPage.key("fn-", f)).label(f).ghost().onClick(a -> {
                state(a.player()).function = f;
                plugin.state().of(a.player().getUniqueId()).notice = null;
                a.refresh();
                return Result.ok();
            })));
            r.child(Ui.text(f).nowrap().grow(5));
            list.child(r);
        }
        if (shown.size() > MAX_ROWS) list.child(Look.small(Ui.text(ctx.text("server.more", "count", shown.size() - MAX_ROWS)).style(Ui.TextStyle.MUTED)));
        Ui.Box left = card(Ui.col().gap(2).grow(3)).child(group(ctx, "entries.functions.title", "count", all.size())).child(list);

        Ui.Box right = card(Ui.col().gap(3).grow(2)).child(group(ctx, "entries.functions.chosen"));
        if (e.function == null) right.child(Ui.text(ctx.text("entries.functions.choose")).style(Ui.TextStyle.MUTED).maxLines(2));
        else {
            right.child(Ui.text(e.function).nowrap());
            if (mayRun(viewer) && maySchedule(viewer)) {
                Ui.Select mode = Look.inlineChips(Ui.select("fn-mode", lang.ref("entries.functions.when")));
                mode.option("now", lang.ref("entries.functions.now")).option("later", lang.ref("entries.functions.later"));
                right.child(mode.value(e.schedule ? "later" : "now").onChange((a, value) -> { state(a.player()).schedule = "later".equals(value); a.refresh(); return Result.ok(); }));
            }
            if (e.schedule) {
                e.scheduleSeconds = Math.clamp(e.scheduleSeconds, 1, ServerTools.MAX_DELAY);
                right.child(Look.compact(Ui.number("fn-delay", lang.ref("entries.functions.delay")).range(1, ServerTools.MAX_DELAY, 1).value(e.scheduleSeconds))
                        .onChange((a, value) -> { state(a.player()).scheduleSeconds = (int) Math.round(value); a.refresh(); return Result.ok(); }));
            }
            ActionPreview p = preview(viewer, ServerPage.FUNCTIONS);
            if (p != null) {
                right.child(Ui.text(p.text()).maxLines(2));
                right.child(Look.captioned(ctx.text("items.runs"), p.command()));
            }
        }
        right.child(Look.small(Ui.text(ctx.text("entries.functions.note")).style(Ui.TextStyle.MUTED).maxLines(3)));
        if (Look.on()) return new Ui.Element<?>[]{Ui.row().gap(8).children(left, right)};
        return new Ui.Element<?>[]{left, right};
    }

    // ---- broadcast

    Ui.Element<?>[] broadcast(PanelContext ctx, ControlState.View v) {
        Lang lang = plugin.lang();
        Player viewer = ctx.player();
        EntryState e = v.entries;
        Ui.Select kind = Look.inlineChips(Ui.select("bc-kind", lang.ref("entries.broadcast.kind")));
        for (String k : ServerTools.KINDS) kind.option(k, lang.ref(ServerTools.kindKey(k)));
        kind.value(ServerTools.KINDS.contains(e.broadcastKind) ? e.broadcastKind : "title").onChange((a, value) -> {
            if (!ServerTools.KINDS.contains(value)) return Result.error("?");
            state(a.player()).broadcastKind = value;
            a.refresh();
            return Result.ok();
        });
        Ui.Select to = Look.inlineChips(Ui.select("bc-to", lang.ref("entries.broadcast.to")));
        to.option("all", lang.ref("entries.broadcast.to-all")).option("world", lang.ref("entries.broadcast.to-world"));
        to.value("world".equals(e.broadcastTo) ? "world" : "all").onChange((a, value) -> {
            state(a.player()).broadcastTo = "world".equals(value) ? "world" : "all";
            a.refresh();
            return Result.ok();
        });
        Ui.Input text = Look.inline(Ui.input("bc-text", lang.ref("entries.broadcast.text")).value(e.broadcastText).maxLength(ServerTools.MAX_TEXT)
                .placeholder(lang.ref("entries.broadcast.hint"))
                .onChange((a, typed) -> { state(a.player()).broadcastText = typed == null ? "" : LogLines.clean(typed).trim(); a.refresh(); return Result.ok(); }));
        Ui.Box form = card(Ui.col().gap(3).grow(3)).child(group(ctx, "entries.broadcast.title")).child(kind).child(to).child(text);
        Ui.Box right = card(Ui.col().gap(3).grow(2)).child(group(ctx, "entries.broadcast.preview"));
        ActionPreview p = preview(viewer, ServerPage.BROADCAST);
        if (p == null) right.child(Ui.text(ctx.text("entries.broadcast.empty")).style(Ui.TextStyle.MUTED).maxLines(2));
        else {
            right.child(Ui.text(p.text()).maxLines(3));
            right.child(Look.small(Ui.text(ctx.text("player.copy-line", "command", p.command(), "note", p.commandNote().isEmpty() ? "" : "(" + p.commandNote() + ")"))
                    .style(Ui.TextStyle.MUTED).maxLines(2)));
        }
        right.child(Look.small(Ui.text(ctx.text("entries.broadcast.note")).style(Ui.TextStyle.MUTED).maxLines(3)));
        if (Look.on()) return new Ui.Element<?>[]{Ui.row().gap(8).children(form, right)};
        return new Ui.Element<?>[]{form, right};
    }

    // ---- bottom bar

    Ui.Button[] footer(PanelContext ctx, ServerPage page) {
        Lang lang = plugin.lang();
        ActionPreview preview = preview(ctx.player(), page);
        boolean open = preview != null;
        Ui.Button copy = Ui.button("copy").label(lang.ref("player.copy")).disabled(!open).onClick(a -> {
            ActionPreview p = preview(a.player(), page);
            if (p == null) return Result.error(lang.plain(a.player(), "player.refused.no-form"));
            plugin.core().admin().actions().copyAsCommand(a.player(), p);
            return Result.ok(lang.plain(a.player(), "footer.copied"));
        });
        Ui.Button cancel = Ui.button("cancel").label(lang.ref("player.cancel")).disabled(!open).onClick(a -> {
            EntryState e = state(a.player());
            if (page == ServerPage.FUNCTIONS) e.function = null; else e.broadcastText = "";
            a.refresh();
            return Result.ok();
        });
        Ui.Button run = Ui.button("run").label(open ? ctx.text("entries.run." + page.key()) : lang.ref("player.run-none")).primary().disabled(!open)
                .onClick(a -> confirmed(a, preview(a.player(), page), (pl, ok) -> run(pl, page, ok)));
        return new Ui.Button[]{copy, cancel, run};
    }
}
