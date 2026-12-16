package at.esoren.vystormcontrol.difficulty;

import Vystorm.vystorm_core._uiMethods.menu.MenuCategory;
import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.PanelOpenResult;
import Vystorm.vystorm_core.panel.PanelSpec;
import Vystorm.vystorm_core.panel.Panels;
import Vystorm.vystorm_core.panel.PanelsInterface;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/**
 * The menus as Core panels (Vystorm Screens for players with the pack, the client mod's native screen for its users).
 * Every panel has its own chest fallback ({@link ChestMenus}): Core's automatic dialog would put all section titles
 * above all inputs of these multi-section pages.
 */
final class DifficultyPanels {
    /** Panel names inside Control's panel namespace (Control's own are "world" and "gamerules"). */
    static final String PLAYER = "difficulty", ADMIN = "difficulty-admin", PROFILE = "difficulty-profile";
    private final DifficultyPart plugin;
    private final Panels panels;
    /** The profile a player edits in the "profile" panel (the chest fallback gets only the player). */
    private final Map<UUID, String> editing = new java.util.concurrent.ConcurrentHashMap<>();

    DifficultyPanels(DifficultyPart plugin, PanelsInterface panelsPart) {
        this.plugin = plugin;
        this.panels = panelsPart.of(plugin.host());
    }

    void register() {
        var lang = plugin.lang();
        panels.register(PLAYER, PanelSpec.builder(lang.ref("menu.title"))
                .access(p -> plugin.isEnabled() && plugin.on(Feature.DIFFICULTY) && p.hasPermission(DifficultyPart.USE))
                .menu(MenuCategory.CHARACTER, Material.IRON_SWORD, lang.ref("menu.vmenu-desc"))
                .dialogFallback(true)
                .render(this::renderPlayer)
                .fallback(p -> ChestMenus.player(plugin, p)).build());
        panels.register(ADMIN, PanelSpec.builder(lang.ref("admin.title"))
                .access(p -> plugin.isEnabled() && p.hasPermission(DifficultyPart.ADMIN))
                .dialogFallback(true)
                .render(this::renderAdmin)
                .fallback(p -> ChestMenus.admin(plugin, p)).build());
        panels.register(PROFILE, PanelSpec.builder(lang.ref("editor.title"))
                .access(p -> plugin.isEnabled() && p.hasPermission(DifficultyPart.ADMIN))
                .dialogFallback(true)
                .render(this::renderProfile)
                .fallback(p -> ChestMenus.editor(plugin, p, plugin.profiles.orVanilla(editing.get(p.getUniqueId())))).build());
    }

    static boolean opened(PanelOpenResult result) { return result != null && result != PanelOpenResult.NONE; }

    boolean openPlayer(Player p) { return opened(panels.open(p, PLAYER)); }

    boolean openAdmin(Player p) { return opened(panels.open(p, ADMIN)); }

    boolean openEditor(Player p, String id) { editing.put(p.getUniqueId(), id); return opened(panels.open(p, PROFILE, id)); }

    void refresh(Player p) { try { panels.refresh(p, PLAYER); } catch (RuntimeException ignored) { } }

    void refreshAll() {
        for (String name : List.of(PLAYER, ADMIN, PROFILE)) try { panels.refreshAll(name); } catch (RuntimeException ignored) { }
    }

    void forget(UUID id) { editing.remove(id); }

    // ---- player page

    Panel renderPlayer(PanelContext ctx) {
        Player p = ctx.player();
        Resolver.Effective e = plugin.effective(p);
        Profile current = plugin.current(p);
        Set<String> allowed = plugin.world(p.getWorld()).allowed();
        var lang = plugin.lang();
        boolean readOnly = plugin.store.readOnly();
        Ui.Element<?>[] rows = plugin.profiles.all().stream().filter(pr -> Resolver.allowed(allowed, pr.id)).map(pr -> {
            boolean chosen = pr.id.equals(current.id);
            List<String> lines = plugin.tooltip(p, pr);
            String label = (chosen ? "✔ " : "") + plugin.name(p, pr);
            return (Ui.Element<?>) Ui.row().children(Ui.button("p-" + pr.id).disabled(readOnly).label(label).icon(icon(pr)).tooltip(lines.toArray())
                    .onClick(a -> {
                        boolean ok = plugin.choose(a.player(), a.player(), a.player().getUniqueId(), pr, false);
                        a.refresh();
                        return ok ? Result.ok() : Result.error(plugin.lang().plain(a.player(), "menu.refused"));
                    }), Ui.button("preview-" + pr.id).label(lang.ref("preview")).onClick(a -> {
                        a.closeAndThen(who -> plugin.simulate(who, pr.id));
                        return Result.ok();
                    }));
        }).toArray(Ui.Element<?>[]::new);
        var choose = Ui.section(lang.ref("menu.choose")).list().children(rows);
        var options = Ui.section(lang.ref("menu.options")).list();
        if (readOnly) options.child(Ui.text(lang.ref("storage-unavailable")).maxLines(2));
        options.child(Ui.button("follow").disabled(readOnly).label(ctx.text(PartLang.key("follow"), "profile", plugin.name(p, plugin.profiles.orVanilla(plugin.world(p.getWorld()).baseProfile()))))
                .onClick(a -> { boolean ok = plugin.followWorld(a.player()); a.refresh(); return ok ? Result.ok() : Result.error(lang.plain(p, "menu.refused")); }));
        if (plugin.on(Feature.KEEP_INVENTORY) && plugin.world(p.getWorld()).keepChoice() && p.hasPermission(DifficultyPart.KEEP)) {
            PlayerState s = plugin.store.peek(p.getUniqueId());
            options.child(Ui.toggle("keep", lang.ref("menu.keep")).disabled(readOnly).description(lang.ref("menu.keep-desc")).value(s != null && s.keepInventory)
                    .onChange((a, v) -> {
                        boolean ok = plugin.keepInventory(a.player(), a.player(), a.player().getUniqueId(), v, false);
                        a.refresh();
                        return ok ? Result.ok() : Result.error(plugin.lang().plain(a.player(), "menu.refused"));
                    }));
        }
        options.child(Ui.text(ctx.text(PartLang.key("menu.now"), "profile", plugin.name(p, e.profile()), "source", plugin.lang().plain(p, "source." + e.source().id()))));
        options.child(Ui.text(plugin.retentionText(p, p)).maxLines(3));
        PlayerState s = plugin.store.peek(p.getUniqueId());
        if (s != null) {
            Switching.Decision d = Switching.profile(s, current, plugin.lowest(), System.currentTimeMillis(), plugin.rules, p.hasPermission(DifficultyPart.BYPASS));
            if (!d.allowed() && d.outcome() != Switching.Outcome.SAME) options.child(Ui.text(ctx.text(PartLang.key("menu.wait"), "time", DifficultyPart.waitText(d))));
        }
        return Panel.page(lang.ref("menu.title")).subtitle(lang.ref("menu.subtitle")).icon(Ui.item(Material.IRON_SWORD)).size(Panel.Size.MEDIUM)
                .child(Ui.tabs("difficulty-tabs").tab("profiles", lang.ref("menu.choose"), choose, options)
                        .lazyTab("hub", lang.ref("hub")).onTab((a, tab) -> {
                            if ("hub".equals(tab)) a.closeAndThen(plugin::openHub);
                            return Result.ok();
                        }));
    }

    static Ui.Icon icon(Profile p) {
        Material m = Material.matchMaterial(p.icon);
        return m == null ? Ui.item(Material.PAPER) : Ui.item(m);
    }

    // ---- admin page

    Panel renderAdmin(PanelContext ctx) {
        Player p = ctx.player();
        String key = plugin.adminWorld(p);
        WorldSettings.World ws = plugin.settings(key);
        var lang = plugin.lang();
        var base = Ui.select("base", lang.ref("admin.base")).value(ws.baseProfile()).onChange((a, v) -> {
            if (plugin.profiles.get(v) == null) return Result.error(v);
            return save(a, key, plugin.settings(key).withBase(v));
        });
        for (Profile pr : plugin.profiles.all()) base.option(pr.id, plugin.name(p, pr));
        var picker = Ui.select("world-picker", lang.ref("pick-world")).value(key).onChange((a, value) -> {
            plugin.selectWorld(a.player(), value);
            a.refresh();
            return Result.ok();
        });
        for (String name : plugin.worldNames()) picker.option(name, name);
        var world = Ui.section(ctx.text(PartLang.key("admin.world"), "world", key)).list().child(picker).child(base);
        for (Profile pr : plugin.profiles.all()) {
            world.child(Ui.toggle("allow-" + pr.id, ctx.text(PartLang.key("admin.allow"), "profile", plugin.name(p, pr))).value(Resolver.allowed(ws.allowed(), pr.id))
                    .onChange((a, v) -> {
                        WorldSettings.World now = plugin.settings(key);
                        a.closeAndThen(who -> plugin.confirmAllowed(who, key, now, plugin.allowedProfile(now, pr.id, v), () -> plugin.openAdmin(who)));
                        return Result.ok();
                    }));
        }
        world.child(Ui.toggle("keep-choice", lang.ref("admin.keep-choice")).description(lang.ref("admin.keep-choice-desc")).value(ws.keepChoice())
                .onChange((a, v) -> { WorldSettings.World now = plugin.settings(key); return save(a, key, now.withKeep(v, now.keepMode(), now.keepPercent())); }));
        var mode = Ui.select("keep-mode", lang.ref("admin.keep-mode")).value(ws.keepMode().id()).onChange((a, v) -> {
            WorldSettings.World now = plugin.settings(key);
            return save(a, key, now.withKeep(now.keepChoice(), DeathLoss.KeepMode.parse(v), now.keepPercent()));
        });
        for (DeathLoss.KeepMode m : DeathLoss.KeepMode.values()) mode.option(m.id(), lang.ref("keep-mode." + m.id()));
        world.child(mode);
        world.child(Ui.slider("keep-percent", lang.ref("admin.keep-percent")).range(0, 100, 5).value(ws.keepPercent()).format("{v} %")
                .onChange((a, v) -> { WorldSettings.World now = plugin.settings(key); return save(a, key, now.withKeep(now.keepChoice(), now.keepMode(), (int) Math.round(v))); }));
        var profiles = Ui.section(lang.ref("admin.profiles")).list();
        profiles.child(Ui.button("profile-create").label(lang.ref("create")).onClick(a -> {
            a.closeAndThen(who -> plugin.newProfile(who, null, () -> plugin.openAdmin(who))); return Result.ok();
        }));
        for (Profile pr : plugin.profiles.all()) {
            var row = Ui.row().child(Ui.button("edit-" + pr.id).label(plugin.name(p, pr)).icon(icon(pr))
                    .tooltip(plugin.tooltip(p, pr).toArray()).navigate(PROFILE, pr.id));
            row.child(Ui.button("copy-" + pr.id).label(lang.ref("copy")).onClick(a -> {
                a.closeAndThen(who -> plugin.newProfile(who, pr.id, () -> plugin.openAdmin(who))); return Result.ok();
            }));
            if (!Profile.VANILLA.equals(pr.id)) row.child(Ui.button("delete-" + pr.id).label(lang.ref("delete")).onClick(a -> {
                a.closeAndThen(who -> plugin.requestDelete(who, pr.id, null, () -> plugin.openAdmin(who))); return Result.ok();
            }));
            profiles.child(row);
        }
        var caps = Ui.section(lang.ref("admin.caps")).child(Ui.kv()
                .row(lang.plain(p, "admin.cap-mob-health"), "x" + DifficultyPart.fmt(plugin.caps.mobHealth()))
                .row(lang.plain(p, "admin.cap-mob-damage"), "x" + DifficultyPart.fmt(plugin.caps.mobDamage()))
                .row(lang.plain(p, "admin.cap-player-damage"), "x" + DifficultyPart.fmt(plugin.caps.playerDamageTaken()))
                .row(lang.plain(p, "admin.cap-xp"), "x" + DifficultyPart.fmt(plugin.caps.xp())))
                .child(Ui.text(lang.ref("admin.caps-hint")));
        return Panel.page(lang.ref("admin.title")).icon(Ui.item(Material.COMPARATOR)).size(Panel.Size.LARGE).children(world, profiles, caps);
    }

    private Result save(Vystorm.vystorm_core.panel.PanelAction a, String key, WorldSettings.World next) {
        boolean ok = plugin.saveWorld(a.player(), key, next);
        a.refresh();
        return ok ? Result.ok() : Result.error(plugin.lang().plain(a.player(), "save-failed"));
    }

    // ---- profile editor

    Panel renderProfile(PanelContext ctx) {
        Player p = ctx.player();
        String id = ctx.arg() != null && !ctx.arg().isBlank() ? ctx.arg() : editing.get(p.getUniqueId());
        Profile pr = plugin.profiles.get(id);
        var lang = plugin.lang();
        if (pr == null) return Panel.page(lang.ref("editor.title")).child(Ui.text(lang.ref("editor.gone")))
                .footer(Ui.button("back").label(lang.ref("editor.back")).navigate(ADMIN, null));
        editing.put(p.getUniqueId(), pr.id);
        Panel page = Panel.page(ctx.text(PartLang.key("editor.title-of"), "profile", plugin.name(p, pr))).subtitle(ctx.text(PartLang.key("editor.subtitle"), "id", pr.id))
                .icon(icon(pr)).size(Panel.Size.LARGE);
        for (Setting.Group g : Setting.Group.values()) {
            var section = Ui.section(lang.ref("groups." + g.id())).list();
            for (Setting s : g.settings()) {
                if (s.flag) section.child(Ui.toggle(s.elementId(), lang.ref(s.label())).description(lang.ref(s.description())).value(pr.flag(s))
                        .onChange((a, v) -> change(a, pr.id, s, v ? 1 : 0)));
                else section.child(Ui.slider(s.elementId(), lang.ref(s.label())).range(s.min, s.max, s.step).value(pr.get(s))
                        .decimals(s.step >= 1 ? 0 : 2).tooltip(lang.ref(s.description())).onChange((a, v) -> change(a, pr.id, s, v)));
            }
            page.child(section);
        }
        return page.footer(Ui.button("back").label(lang.ref("editor.back")).navigate(ADMIN, null));
    }

    private Result change(Vystorm.vystorm_core.panel.PanelAction a, String id, Setting s, double v) {
        Profile now = plugin.profiles.get(id);
        if (now == null) return Result.error(plugin.lang().plain(a.player(), "editor.gone"));
        String error = plugin.setValue(a.player(), now, s, v);
        a.refresh();
        return error == null ? Result.ok() : Result.error(error);
    }
}
