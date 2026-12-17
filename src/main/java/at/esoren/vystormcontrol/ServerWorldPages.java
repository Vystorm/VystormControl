package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.actions.ActionPreview;
import Vystorm.vystorm_core.actions.ActionResult;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import Vystorm.vystorm_core.picker.AreaHeight;
import Vystorm.vystorm_core.picker.AreaRules;
import Vystorm.vystorm_core.picker.PickKind;
import Vystorm.vystorm_core.picker.Picked;
import Vystorm.vystorm_core.picker.WorldPick;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.bukkit.Bukkit;
import org.bukkit.ServerTickManager;
import org.bukkit.World;
import org.bukkit.entity.Player;

/** Save, datapack, tick, forceload and info pages of {@link ServerMenu}. Server thread only. */
final class ServerWorldPages {
    private final ServerMenu sm;

    ServerWorldPages(ServerMenu sm) { this.sm = sm; }

    /** The small form card of a page: its fields, what will run, the vanilla command (or why there is none). */
    Ui.Element<?> formCard(PanelContext ctx, String title, boolean danger, ActionPreview preview, Ui.Element<?>... fields) {
        Ui.Section s = Look.framed(Ui.section(title).variant(danger ? Ui.Variant.ERROR : Ui.Variant.CARD));
        s.id("form");
        for (Ui.Element<?> f : fields) s.child(f);
        s.child(Ui.text(preview.text()).maxLines(2));
        s.child(Look.captioned(ctx.text("items.runs"), preview.apiCall()));
        String command = preview.command() == null ? "-" : preview.command();
        s.child(Look.small(Ui.text(ctx.text("player.copy-line", "command", command, "note", preview.commandNote().isEmpty() ? "" : "(" + preview.commandNote() + ")"))
                .style(Ui.TextStyle.MUTED).maxLines(2)));
        return s;
    }

    Ui.Element<?>[] saves(PanelContext ctx) {
        Lang lang = sm.plugin.lang();
        Player viewer = ctx.player();
        ServerActions actions = sm.plugin.serverActions();
        Ui.Box now = ServerMenu.card(Ui.col().gap(3)).child(sm.group(ctx, "server.saves.now-title"))
                .child(Ui.text(ctx.text("server.saves.now-text")).style(Ui.TextStyle.MUTED).maxLines(2));
        if (!sm.plugin.hideDenied() || sm.may(viewer, ServerAction.SAVE_ALL))
            now.child(Ui.button("save-all").label(lang.ref("server.saves.save")).primary().disabled(!sm.may(viewer, ServerAction.SAVE_ALL)).tooltip("/save-all")
                    .onClick(a -> sm.answer(a, actions.save(a.player()))));
        Ui.Box worlds = ServerMenu.card(Ui.col().gap(2).grow(2)).child(sm.group(ctx, "server.saves.auto-title"));
        for (World w : Bukkit.getWorlds()) {
            boolean auto = w.isAutoSave();
            ServerAction next = auto ? ServerAction.AUTOSAVE_OFF : ServerAction.AUTOSAVE_ON;
            Ui.Toggle t = Look.asSwitch(Ui.toggle("auto-" + ServerMenu.id(w.getName()), w.getName()).value(auto)).disabled(!sm.may(viewer, next)).tooltip(auto ? "/save-off" : "/save-on")
                    .onChange((a, value) -> {
                        World world = Bukkit.getWorld(w.getName());
                        return world == null ? Result.error(lang.plain(a.player(), "menu.no-world", "world", w.getName())) : sm.answer(a, actions.autosave(a.player(), world, value));
                    });
            worlds.child(t);
            if (auto && sm.may(viewer, ServerAction.AUTOSAVE_OFF))
                worlds.child(Ui.button("pause-" + ServerMenu.id(w.getName())).label(ctx.text("server.saves.pause", "world", w.getName())).onClick(a ->
                        sm.confirmed(a, actions.pausePreview(a.player(), w), (pl, ok) -> actions.pause(pl, w, ok))));
        }
        worlds.child(Look.small(Ui.text(ctx.text("server.saves.auto-note")).style(Ui.TextStyle.MUTED).maxLines(2)));
        if (Look.on()) return new Ui.Element<?>[]{Ui.row().gap(8).children(now.grow(1), worlds)};
        return new Ui.Element<?>[]{now, worlds};
    }

    Ui.Element<?>[] datapacks(PanelContext ctx, ControlState.View v) {
        Lang lang = sm.plugin.lang();
        ServerActions actions = sm.plugin.serverActions();
        Datapacks packs = actions.packs();
        List<Datapacks.Pack> all = packs.list();
        String q = v.serverSearch.toLowerCase(Locale.ROOT);
        List<Datapacks.Pack> shown = new ArrayList<>();
        for (Datapacks.Pack p : all) if (q.isEmpty() || p.id().toLowerCase(Locale.ROOT).contains(q) || p.title().toLowerCase(Locale.ROOT).contains(q)) shown.add(p);
        long enabled = all.stream().filter(Datapacks.Pack::enabled).count();
        Ui.Box list = Ui.col().id("pack-list").gap(2).scrollY(Look.on() ? ServerMenu.LIST_PX + 30 : 300);
        if (all.isEmpty()) {
            list.child(Ui.text(ctx.text("server.datapacks.no-list")).style(Ui.TextStyle.MUTED).maxLines(2));
            list.child(Ui.button("pack-list-copy").label(lang.ref("player.copy")).onClick(a -> {
                sm.plugin.core().admin().actions().copyAsCommand(a.player(), Vystorm.vystorm_core.actions.ActionPreview.builder("datapack.list").command("/datapack list").build());
                return Result.ok(lang.plain(a.player(), "footer.copied"));
            }));
        } else if (shown.isEmpty()) list.child(Ui.text(ctx.text("home.none")).style(Ui.TextStyle.MUTED));
        int i = 0;
        for (Datapacks.Pack p : shown) {
            if (i++ >= ServerMenu.MAX_ROWS) break;
            String under = ctx.text(p.enabled() ? "server.datapacks.enabled" : "server.datapacks.disabled") + (p.locked() ? "  |  " + ctx.text("server.datapacks.required-tag") : "")
                    + (p.title().equals(p.id()) ? "" : "  |  " + p.title());
            ActionPreview preview = actions.datapackPreview(ctx.player(), p, !p.enabled());
            Ui.Button b;
            String rowId = "pack-" + ServerMenu.id(p.id());
            if (rowId.length() > 60) rowId = "pack-" + Integer.toHexString(p.id().hashCode());
            if (packs.canToggle()) {
                b = Ui.button(rowId).label(lang.ref(p.enabled() ? "server.datapacks.disable" : "server.datapacks.enable")).tooltip(preview.command())
                        .disabled(p.enabled() && p.locked()).onClick(a -> sm.confirmed(a, actions.datapackPreview(a.player(), p, !p.enabled()),
                                (pl, ok) -> actions.datapack(pl, p.id(), !p.enabled(), ok)));
                if (p.enabled()) Look.danger(b);
            } else {
                b = Ui.button(rowId).label(lang.ref("player.copy")).tooltip(preview.command()).onClick(a -> {
                    sm.plugin.core().admin().actions().copyAsCommand(a.player(), actions.datapackPreview(a.player(), p, !p.enabled()));
                    return Result.ok(lang.plain(a.player(), "footer.copied"));
                });
            }
            list.child(Look.on() ? packRow(p.id(), under, b) : sm.row(p.id(), under, b));
        }
        sm.more(ctx, list, shown.size());
        String note = packs.canToggle() ? "server.datapacks.note-paper" : all.isEmpty() ? "server.datapacks.note-none" : "server.datapacks.note-spigot";
        return new Ui.Element<?>[]{ServerMenu.card(Ui.col().gap(2)).child(sm.group(ctx, "server.datapacks.title", "enabled", enabled, "count", all.size())).child(list)
                .child(Look.small(Ui.text(ctx.text(note)).style(Ui.TextStyle.MUTED).maxLines(2)))};
    }

    /** A datapack in one line on the screen layout: name, its state small beside it, the button. */
    private Ui.Box packRow(String name, String state, Ui.Element<?> button) {
        Ui.Box r = Look.listRow(Ui.row().gap(6), false);
        r.child(Ui.text(name).nowrap().grow(2)).child(Look.small(Ui.text(state).style(Ui.TextStyle.MUTED).nowrap()).grow(3)).child(button);
        return r;
    }

    Ui.Element<?>[] tick(PanelContext ctx, ControlState.View v) {
        Lang lang = sm.plugin.lang();
        Player viewer = ctx.player();
        ServerActions actions = sm.plugin.serverActions();
        ServerTickManager tm = ServerActions.ticks();
        if (tm == null) return new Ui.Element<?>[]{Ui.text(ctx.text("server.tick.missing")).style(Ui.TextStyle.MUTED)};
        double[] tps = sm.plugin.core().compat().platform().getTPS();
        Ui.Kv kv = Look.valuesRight(Ui.kv()).row(lang.ref("server.tick.rate"), ServerActions.rate(tm.getTickRate()) + " / s")
                .row(lang.ref("server.tick.state"), ctx.text(tm.isSprinting() ? "server.tick.sprinting" : tm.isStepping() ? "server.tick.stepping"
                        : tm.isFrozen() ? "server.tick.frozen" : "server.tick.normal"))
                .row(lang.ref("server.info.tps"), ServerMenu.tps(tps));
        Ui.Box state = ServerMenu.card(Ui.col().gap(3)).child(sm.group(ctx, "server.tick.title")).child(kv);
        boolean frozen = tm.isFrozen();
        Ui.Grid g = Ui.grid(3).gap(4);
        g.child(Ui.button("tick-freeze").label(lang.ref(frozen ? "server.tick.unfreeze" : "server.tick.freeze")).tooltip(frozen ? "/tick unfreeze" : "/tick freeze")
                .onClick(a -> sm.answer(a, actions.freeze(a.player(), !frozen))));
        g.child(formButton(v, "tick-step", lang.ref("server.tick.step"), !frozen, x -> x.tickSteps = Math.clamp(x.tickSteps, 1, ServerActions.MAX_STEPS)));
        g.child(formButton(v, "tick-rate", lang.ref("server.tick.set-rate"), false, x -> x.tickRate = Math.clamp(Math.round(tm.getTickRate() * 2) / 2.0, ServerActions.MIN_RATE, ServerActions.MAX_RATE)));
        Ui.Button sprint = formButton(v, "tick-sprint", lang.ref("server.tick.sprint"), tm.isSprinting(), x -> x.sprintTicks = Math.clamp(x.sprintTicks, 1, ServerActions.MAX_SPRINT));
        if (!"tick-sprint".equals(v.serverForm)) Look.danger(sprint);
        g.child(sprint);
        if (tm.isSprinting()) g.child(Ui.button("tick-sprint-stop").label(lang.ref("server.tick.sprint-stop")).tooltip("/tick sprint stop")
                .onClick(a -> sm.answer(a, actions.sprint(a.player(), 0, false))));
        if (tm.isStepping()) g.child(Ui.button("tick-step-stop").label(lang.ref("server.tick.step-stop")).tooltip("/tick step stop")
                .onClick(a -> sm.answer(a, actions.step(a.player(), 0))));
        state.child(g).child(Look.small(Ui.text(ctx.text("server.tick.note")).style(Ui.TextStyle.MUTED).maxLines(3)));
        List<Ui.Element<?>> out = new ArrayList<>(List.of(state));
        ActionPreview preview = actions.formPreview(viewer, v);
        if (preview != null && v.serverForm != null && v.serverForm.startsWith("tick-")) {
            Ui.Element<?> field = switch (v.serverForm) {
                case "tick-step" -> Ui.number("tick-steps", lang.ref("server.tick.ticks")).range(1, ServerActions.MAX_STEPS, 1).value(v.tickSteps)
                        .onChange((x, value) -> { sm.plugin.state().of(x.player().getUniqueId()).tickSteps = (int) Math.round(value); x.refresh(); return Result.ok(); });
                case "tick-rate" -> Ui.number("tick-rate-value", lang.ref("server.tick.per-second")).range(ServerActions.MIN_RATE, ServerActions.MAX_RATE, 0.5).decimals(1).value(v.tickRate)
                        .onChange((x, value) -> { sm.plugin.state().of(x.player().getUniqueId()).tickRate = value; x.refresh(); return Result.ok(); });
                default -> Ui.number("sprint-ticks", lang.ref("server.tick.ticks")).range(1, ServerActions.MAX_SPRINT, 1).value(v.sprintTicks)
                        .onChange((x, value) -> { sm.plugin.state().of(x.player().getUniqueId()).sprintTicks = (int) Math.round(value); x.refresh(); return Result.ok(); });
            };
            out.add(sm.formCard(ctx, ctx.text("server.tick.form." + v.serverForm), "tick-sprint".equals(v.serverForm), preview, field));
        }
        return out.toArray(Ui.Element[]::new);
    }

    /** A tile that opens (or closes) its form on this page. */
    private Ui.Button formButton(ControlState.View v, String form, Object label, boolean off, java.util.function.Consumer<ControlState.View> init) {
        Ui.Button b = Ui.button(form).label(label).disabled(off);
        if (form.equals(v.serverForm)) Look.chosen(b);
        return b.onClick(x -> {
            ControlState.View view = sm.plugin.state().of(x.player().getUniqueId());
            view.serverForm(form, null);
            if (form.equals(view.serverForm)) init.accept(view);
            view.notice = null;
            x.refresh();
            return Result.ok();
        });
    }

    World forceWorld(Player p, ControlState.View v) {
        World w = v.forceWorld == null ? null : Bukkit.getWorld(v.forceWorld);
        if (w == null) w = p.getWorld();
        v.forceWorld = w.getName();
        return w;
    }

    Ui.Element<?>[] forceload(PanelContext ctx, ControlState.View v) {
        Lang lang = sm.plugin.lang();
        Player viewer = ctx.player();
        ServerActions actions = sm.plugin.serverActions();
        World w = sm.forceWorld(viewer, v);
        Ui.Select worlds = Ui.select("fl-world", Look.on() ? "" : lang.ref("menu.world"));
        for (World each : Bukkit.getWorlds()) worlds.option(each.getName(), each.getName());
        if (Look.on()) Look.chips(worlds); else if (Bukkit.getWorlds().size() <= 6) worlds.segmented(); else worlds.searchable();
        worlds.value(w.getName()).onChange((a, value) -> {
            if (Bukkit.getWorld(value) == null) return Result.error(lang.plain(a.player(), "menu.no-world", "world", value));
            v.forceWorld = value;
            v.forcePage = 0;
            a.refresh();
            return Result.ok();
        });
        List<int[]> chunks = ServerActions.forced(w);
        boolean here = w.equals(viewer.getWorld());
        int cx = viewer.getLocation().getBlockX() >> 4, cz = viewer.getLocation().getBlockZ() >> 4;
        Ui.Box act = ServerMenu.card(Ui.col().gap(3)).child(sm.group(ctx, "server.forceload.title", "world", w.getName()));
        if (Look.on()) act.child(Ui.row().gap(6).children(Ui.text(ctx.text("menu.world")).style(Ui.TextStyle.MUTED).nowrap().width(40), worlds.grow(3)));
        else act.child(worlds);
        boolean mineForced = here && w.isChunkForceLoaded(cx, cz);
        Ui.Button addHere = Ui.button("fl-here").label(mineForced ? ctx.text("server.forceload.already", "x", cx, "z", cz)
                : here ? ctx.text("server.forceload.add-here", "x", cx, "z", cz) : ctx.text("server.forceload.add-here-other"));
        if (here && !mineForced) addHere.primary();
        act.child(addHere.disabled(!here || mineForced).tooltip(here ? actions.forceAddPreview(viewer, w, cx, cz, true).command() : ctx.text("spawn.other-world"))
                .onClick(a -> {
                    World world = Bukkit.getWorld(w.getName());
                    if (world == null || !world.equals(a.player().getWorld())) return Result.error(lang.plain(a.player(), "spawn.other-world"));
                    return sm.answer(a, actions.forceAdd(a.player(), world, a.player().getLocation().getBlockX() >> 4, a.player().getLocation().getBlockZ() >> 4, true));
                }));
        if (sm.plugin.core().gui().pickers().available())
            act.child(Ui.button("fl-area").label(lang.ref("server.forceload.add-area")).onClick(a -> sm.pickArea(a, w)));
        Ui.Button clear = Look.danger(Ui.button("fl-clear").label(lang.ref("server.forceload.clear"))).disabled(chunks.isEmpty())
                .onClick(a -> {
                    World world = Bukkit.getWorld(w.getName());
                    return world == null ? Result.error("?") : sm.confirmed(a, actions.forceClearPreview(a.player(), world), (pl, ok) -> actions.forceClear(pl, world, ok));
                });
        act.child(clear).child(Look.small(Ui.text(ctx.text("server.forceload.note", "max", ServerActions.MAX_FORCELOAD_AREA)).style(Ui.TextStyle.MUTED).maxLines(3)));

        Ui.Box list = Ui.col().id("fl-list").gap(2).scrollY(Look.on() ? ServerMenu.LIST_PX : 300);
        var visible = v.chunkPage(chunks, ServerMenu.MAX_ROWS);
        list.child(Ui.input("fl-filter", lang.ref("chunk-filter")).value(v.forceFilter).search((a, value) -> {
            v.forceFilter = value == null ? "" : value.trim(); v.forcePage = 0; a.refresh(); return Result.ok();
        }));
        list.child(Ui.row().children(Ui.button("fl-prev").label(lang.ref("chest.previous")).disabled(v.forcePage == 0)
                        .onClick(a -> { v.forcePage--; a.refresh(); return Result.ok(); }),
                Ui.text((v.forcePage + 1) + " / " + v.forcePages),
                Ui.button("fl-next").label(lang.ref("chest.next")).disabled(v.forcePage + 1 >= v.forcePages)
                        .onClick(a -> { v.forcePage++; a.refresh(); return Result.ok(); })));
        if (visible.isEmpty()) list.child(Ui.text(ctx.text(chunks.isEmpty() ? "server.forceload.none" : "chunk-no-match", "world", w.getName())).style(Ui.TextStyle.MUTED));
        for (int[] c : visible) {
            int x = c[0], z = c[1];
            String key = (x < 0 ? "m" + -x : Integer.toString(x)) + "_" + (z < 0 ? "m" + -z : Integer.toString(z));
            list.child(sm.row(ctx.text("server.forceload.chunk", "x", x, "z", z), ctx.text("server.forceload.blocks", "x1", x * 16, "x2", x * 16 + 15, "z1", z * 16, "z2", z * 16 + 15),
                    Ui.button("fl-rm-" + key).label(lang.ref("server.whitelist.remove")).tooltip(actions.forceAddPreview(viewer, w, x, z, false).command())
                            .onClick(a -> {
                                World world = Bukkit.getWorld(w.getName());
                                return world == null ? Result.error("?") : sm.answer(a, actions.forceAdd(a.player(), world, x, z, false));
                            })));
        }
        Ui.Box listed = ServerMenu.card(Ui.col().gap(2).grow(2)).child(sm.group(ctx, "server.forceload.list", "count", chunks.size())).child(list);
        if (Look.on()) return new Ui.Element<?>[]{Ui.row().gap(8).children(act.grow(1), listed)};
        return new Ui.Element<?>[]{act, listed};
    }

    /**
     * The forceload area pick (screen and chest): at most 241 x 241 blocks, so the box touches at most 16 x 16 = 256
     * chunks (vanilla's limit); {@code reopen} runs after the confirm dialog of the box.
     */
    WorldPick areaPick(World w, java.util.function.Consumer<Player> reopen) {
        AreaRules rules = AreaRules.builder().height(AreaHeight.FULL).maxSize(241, 4064, 241).build();
        return WorldPick.builder(sm.plugin.lang().ref("server.forceload.pick-title")).target(PickKind.AREA).area(rules).reach(64)
                .worlds(x -> x.equals(w))
                .onPick((viewer, c) -> {
                    if (!(c.target() instanceof Picked.Area box)) return Result.error(sm.plugin.lang().plain(viewer, "pick.wrong"));
                    int x1 = box.min().x(), z1 = box.min().z(), x2 = box.max().x(), z2 = box.max().z();
                    ActionResult r = sm.plugin.serverActions().forceArea(viewer, w, x1, z1, x2, z2, false);
                    if (r.code().equals(ActionResult.NEEDS_CONFIRM)) {
                        String text = sm.plugin.serverActions().forceAreaPreview(viewer, w, x1, z1, x2, z2).text();
                        sm.plugin.tasks().entityLater(viewer, 2L, () -> {
                            if (viewer.isOnline()) sm.askConfirm(viewer, text, (pl, ok) -> sm.plugin.serverActions().forceArea(pl, w, x1, z1, x2, z2, ok), reopen);
                        });
                        return Result.ok();
                    }
                    sm.plugin.state().of(viewer.getUniqueId()).notice = r.isOk() ? r.message() : r.message().isEmpty() ? sm.plugin.lang().plain(viewer, "result." + r.code()) : r.message();
                    return r.isOk() ? Result.ok(r.message()) : Result.error(r.message());
                }).build();
    }

    Ui.Element<?>[] info(PanelContext ctx, ControlState.View v) {
        Lang lang = sm.plugin.lang();
        Player viewer = ctx.player();
        ServerActions actions = sm.plugin.serverActions();
        List<Ui.Element<?>> out = new ArrayList<>();
        if (sm.may(viewer, ServerAction.INFO)) {
            Ui.Kv kv = Look.valuesRight(Ui.kv()).row(lang.ref("server.info.server"), Bukkit.getName() + " " + Bukkit.getBukkitVersion().split("-")[0])
                    .row(lang.ref("server.info.version"), ServerMenu.shortVersion(Bukkit.getVersion()))
                    .row(lang.ref("server.info.players"), Bukkit.getOnlinePlayers().size() + " / " + Bukkit.getMaxPlayers())
                    .row(lang.ref("server.info.worlds"), ServerMenu.worldNames())
                    .row(lang.ref("server.info.tps"), ServerMenu.tps(sm.plugin.core().compat().platform().getTPS()));
            ServerTickManager tm = ServerActions.ticks();
            if (tm != null) kv.row(lang.ref("server.tick.rate"), ServerActions.rate(tm.getTickRate()) + " / s");
            kv.row(lang.ref("server.info.whitelist"), ctx.text(Bukkit.hasWhitelist() ? "value.is-on" : "value.is-off"))
                    .row(lang.ref("server.info.idle"), actions.idleText(viewer, Bukkit.getIdleTimeout()));
            if (sm.may(viewer, ServerAction.SEED)) kv.row(lang.ref("server.info.seed"), Long.toString(Bukkit.getWorlds().getFirst().getSeed()));
            Ui.Box card = ServerMenu.card(Ui.col().gap(3)).child(sm.group(ctx, "server.info.title")).child(kv);
            if (!sm.may(viewer, ServerAction.SEED)) card.child(Look.small(Ui.text(ctx.text("server.info.seed-hidden")).style(Ui.TextStyle.MUTED).maxLines(2)));
            out.add(card);
        }
        if (sm.may(viewer, ServerAction.IDLE)) {
            Ui.Box idle = ServerMenu.card(Ui.col().gap(3)).child(sm.group(ctx, "server.info.idle-title"))
                    .child(Ui.text(ctx.text("server.info.idle-now", "value", actions.idleText(viewer, Bukkit.getIdleTimeout()))).maxLines(2))
                    .child(formButton(v, "idle", lang.ref("server.info.idle-change"), false, x -> x.idleMinutes = Math.clamp(Bukkit.getIdleTimeout(), 0, ServerActions.MAX_IDLE)))
                    .child(Look.small(Ui.text(ctx.text("server.info.idle-note")).style(Ui.TextStyle.MUTED).maxLines(3)));
            out.add(idle);
            if ("idle".equals(v.serverForm)) {
                ActionPreview preview = actions.formPreview(viewer, v);
                if (preview != null) out.add(sm.formCard(ctx, ctx.text("server.info.form-idle"), false, preview,
                        Ui.number("idle-minutes", lang.ref("server.info.minutes")).range(0, ServerActions.MAX_IDLE, 1).value(Math.clamp(v.idleMinutes < 0 ? Bukkit.getIdleTimeout() : v.idleMinutes, 0, ServerActions.MAX_IDLE))
                                .onChange((x, value) -> { sm.plugin.state().of(x.player().getUniqueId()).idleMinutes = (int) Math.round(value); x.refresh(); return Result.ok(); })));
            }
        }
        out.add(Look.small(Ui.text(ctx.text("server.info.never")).style(Ui.TextStyle.MUTED).maxLines(2)));
        if (Look.on() && out.size() >= 3) return new Ui.Element<?>[]{Ui.row().gap(8).children(Ui.col().gap(4).grow(1).child(out.get(0)),
                Ui.col().gap(4).grow(1).children(out.subList(1, out.size()).toArray(Ui.Element[]::new)))};
        return out.toArray(Ui.Element[]::new);
    }
}
