package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.CoreApi;
import Vystorm.vystorm_core.lang.Lang;
import at.esoren.vystormcontrol.difficulty.DifficultyImport;
import at.esoren.vystormcontrol.difficulty.DifficultyPart;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Vystorm Control: admin menus for vanilla commands. The home page ({@link HomeMenu}), the World menu (game rules, time, weather, difficulty,
 * border, spawn, log), the player page ({@link PlayerMenu}, 0.2.0) and the Server menu ({@link ServerMenu}, 0.3.0). Built on Core's action runner, game-rule part and pickers; every menu has its own
 * permission nodes ({@link Section}, {@link PlayerAction}, {@link ServerAction}).
 */
public final class FullMode implements Listener {
    private final JavaPlugin owner;

    FullMode(JavaPlugin owner) {
        this.owner = owner;
        dashboard = new DashboardGate(owner, this::mayOpen);
    }

    JavaPlugin owner() { return owner; }
    static final List<String> CAPABILITIES = List.of("admin-actions", "game-rules", "rule-claims");

    private API core;
    private Lang lang;
    private final ControlState state = new ControlState();
    private final WorldsLink worlds = new WorldsLink();
    private WorldActions actions;
    private WorldMenu menu;
    private PlayerActions playerActions;
    private ItemActions itemActions;
    private PlayerMenu playerMenu;
    private InventoryCopies inventoryCopies;
    private HomeMenu home;
    private ServerActions serverActions;
    private ServerMenu serverMenu;
    /** Day length per world and the duration actions (0.5.0). */
    private DayLength dayLength;
    private DurationActions durations;
    /** Time and Weather page additions (0.5.0): their actions, own weather lengths and the time sync. */
    private SkyActions sky;
    private WeatherLengths weatherLengths;
    private TimeSync timeSync;
    // 0.5.0 entries: teleport to a spot or the world spawn, spread, transfer, Locate and Place, Entities, Functions, Broadcast
    private MoveActions moveActions;
    private MoveForms moveForms;
    private WorldTools worldTools;
    private WorldToolsPage worldToolsPage;
    private ServerTools serverTools;
    private ServerToolsPage serverToolsPage;
    private volatile List<MoveActions.Target> transferTargets = List.of();
    /** The /vadmin module's node, kept on everyone who may use any Control page (see {@link DashboardGate}). */
    private final DashboardGate dashboard;
    private final Map<UUID, List<String>> favourites = new ConcurrentHashMap<>();
    private volatile boolean hideDenied = true, staffNote = true;
    /** Control's own on/off switches in config.yml; their names are lang keys switch-names.KEY and switches.KEY. */
    static final java.util.List<String> OWN_SWITCHES = java.util.List.of("hide-denied", "worlds-link", "day-length", InventoryCopies.SWITCH);
    /** The difficulty part; null while it does not run (standalone Vystorm Difficulty installed, or it failed to start). */
    private volatile DifficultyPart difficulty;

    API core() { return core; }

    /** One-off work on a player's, a block's or the global thread (Folia), else the main thread; closed in onDisable. */
    private volatile Vystorm.vystorm_core.schedule.TaskGroup tasks;

    Vystorm.vystorm_core.schedule.TaskGroup tasks() {
        var group = tasks;
        if (group == null) synchronized (this) {
            group = tasks;
            if (group == null) tasks = group = core.tasks().of(owner, "control");
        }
        return group;
    }

    /** Runs at once outside Folia (the caller is on the main thread); on Folia on the entity's own thread. */
    static void runFor(FullMode plugin, org.bukkit.entity.Entity entity, Runnable action) {
        if (!folia()) action.run(); else plugin.tasks().runFor(entity, action);
    }

    /**
     * The way back from a Core picker: {@code then} runs on the admin's own thread. Core 0.88.0 runs a picker's return on
     * Folia's global thread, where reopening a menu reads the world off its thread; outside Folia at once, as before.
     */
    static Vystorm.vystorm_core.picker.PickReturn back(FullMode plugin, java.util.function.Consumer<Player> then) {
        return Vystorm.vystorm_core.picker.PickReturn.to(p -> runFor(plugin, p, () -> { if (p.isOnline()) then.accept(p); }));
    }

    /** Runs at once outside Folia (the caller is on the main thread); on Folia on the global thread. */
    static void runGlobal(FullMode plugin, Runnable action) {
        if (!folia()) action.run(); else plugin.tasks().runGlobal(action);
    }

    /**
     * A world-wide admin action (time, weather, difficulty, border, spawn, server lists). Outside Folia, and on Folia's
     * global thread (the console), at once with its answer. Folia from a player's menu: on the next tick of the global
     * thread; the answer then is "done" and a refusal reaches the admin as a chat line.
     */
    static Vystorm.vystorm_core.actions.ActionResult global(FullMode plugin, org.bukkit.command.CommandSender actor,
            java.util.function.Supplier<Vystorm.vystorm_core.actions.ActionResult> action) {
        if (!folia() || Vystorm.vystorm_core.schedule.TaskGroup.ownsGlobal()) return action.get();
        plugin.tasks().now(() -> {
            Vystorm.vystorm_core.actions.ActionResult r = action.get();
            if (!r.isOk() && actor instanceof Player p && p.isOnline() && r.message() != null && !r.message().isEmpty()) p.sendMessage(r.message());
        });
        return Vystorm.vystorm_core.actions.ActionResult.ok(plugin.lang().plain(actor, "action.done"));
    }

    /** True on Folia: regions tick on their own threads. */
    static boolean folia() { return Vystorm.vystorm_core.schedule.TaskGroup.regionThreaded(); }

    /**
     * Moves an entity. Paper and Spigot: at once, with the server's answer. Folia: see
     * {@link #teleport(FullMode, org.bukkit.entity.Entity, org.bukkit.entity.Entity, java.util.function.Supplier)};
     * the server's answer when it is already known, else true (still on its way).
     */
    boolean move(org.bukkit.entity.Entity who, org.bukkit.Location to) { return move(this, who, to); }

    /** {@link #move(org.bukkit.entity.Entity, org.bukkit.Location)} for a plugin object (also a test's). */
    static boolean move(FullMode plugin, org.bukkit.entity.Entity who, org.bukkit.Location to) {
        if (!folia()) return who.teleport(to);
        java.util.concurrent.CompletableFuture<Boolean> moving = teleport(plugin, who, null, () -> to);
        return !moving.isDone() || Boolean.TRUE.equals(moving.getNow(false));
    }

    /**
     * Moves {@code who} to the spot {@code spot} gives and completes with the server's answer. Paper and Spigot: at once
     * on this (main) thread. Folia: the spot is read on the thread of {@code from} (the player whose position it is; null:
     * here), then on the mover's thread his screen menu closes and the asynchronous teleport starts. An open Vystorm
     * screen holds a player on its seat, and Folia's teleport begins with a dismount that the screen refuses, so without
     * closing it first the teleport failed and nothing happened (Paper closes the screen through the teleport event).
     * When everything is on this thread and in this region, the future is already complete on return.
     */
    static java.util.concurrent.CompletableFuture<Boolean> teleport(FullMode plugin, org.bukkit.entity.Entity who,
            org.bukkit.entity.Entity from, java.util.function.Supplier<org.bukkit.Location> spot) {
        if (!folia()) {
            org.bukkit.Location to = spot.get();
            return java.util.concurrent.CompletableFuture.completedFuture(to != null && who.teleport(to));
        }
        java.util.concurrent.CompletableFuture<org.bukkit.Location> where = from == null
                ? java.util.concurrent.CompletableFuture.completedFuture(spot.get()) : plugin.tasks().call(from, spot);
        return where.thenCompose(to -> to == null ? java.util.concurrent.CompletableFuture.completedFuture(false)
                        : plugin.tasks().call(who, () -> {
                            if (who instanceof Player player) closeScreen(plugin, player);
                            return plugin.core().compat().platform().teleportAsync(who, to,
                                    org.bukkit.event.player.PlayerTeleportEvent.TeleportCause.PLUGIN);
                        }).thenCompose(started -> started))
                .exceptionally(gone -> false);   // the mover or the player whose spot it is left first
    }

    /** Folia: closes the player's open Vystorm screen (it would refuse the dismount a Folia teleport starts with). */
    static void closeScreen(FullMode plugin, Player player) {
        try {
            var screens = plugin.core().gui().screens().of(plugin.owner());
            if (screens.session(player).isPresent()) screens.close(player);
        } catch (RuntimeException | LinkageError noScreens) {
            // no screens: nothing holds him
        }
    }

    /**
     * The answer of an admin action that moved someone through {@link #teleport}: the server's answer when it is known
     * already ({@code ok} or "refused"); on Folia while the teleport is still on its way "done", and a refusal then
     * reaches the admin as a chat line and the console (as {@link #global} does).
     */
    static Vystorm.vystorm_core.actions.ActionResult moved(FullMode plugin, CommandSender actor,
            java.util.concurrent.CompletableFuture<Boolean> moving, java.util.function.Supplier<Vystorm.vystorm_core.actions.ActionResult> ok) {
        if (moving.isDone()) return Boolean.TRUE.equals(moving.getNow(false)) ? ok.get()
                : Vystorm.vystorm_core.actions.ActionResult.failed(plugin.lang().plain(actor, "player.refused.teleport"));
        moving.thenAccept(landed -> {
            if (Boolean.TRUE.equals(landed)) return;
            String refused = plugin.lang().plain(actor, "player.refused.teleport");
            plugin.owner().getLogger().info("[" + actor.getName() + ": teleport] refused: " + refused);
            if (!(actor instanceof Player p) || p.isOnline()) actor.sendMessage(refused);
        });
        return Vystorm.vystorm_core.actions.ActionResult.ok(plugin.lang().plain(actor, "action.done"));
    }
    Lang lang() { return lang; }
    ControlState state() { return state; }
    WorldsLink worlds() { return worlds; }
    WorldActions actions() { return actions; }
    WorldMenu menu() { return menu; }
    PlayerActions playerActions() { return playerActions; }
    ItemActions itemActions() { return itemActions; }
    PlayerMenu playerMenu() { return playerMenu; }

    InventoryCopies inventoryCopies() { return inventoryCopies; }
    HomeMenu home() { return home; }
    ServerActions serverActions() { return serverActions; }
    ServerMenu serverMenu() { return serverMenu; }
    DayLength dayLength() { return dayLength; }
    DurationActions durations() { return durations; }
    SkyActions sky() { return sky; }
    WeatherLengths weatherLengths() { return weatherLengths; }
    TimeSync timeSync() { return timeSync; }
    MoveActions moveActions() { return moveActions; }
    MoveForms moveForms() { return moveForms; }
    WorldTools worldTools() { return worldTools; }
    WorldToolsPage worldToolsPage() { return worldToolsPage; }
    ServerTools serverTools() { return serverTools; }
    ServerToolsPage serverToolsPage() { return serverToolsPage; }
    /** The servers of config.yml transfer.targets (the Transfer tile shows only when there is one). */
    List<MoveActions.Target> transferTargets() { return transferTargets; }
    boolean hideDenied() { return hideDenied; }
    boolean staffNote() { return staffNote; }
    DifficultyPart difficulty() { return difficulty; }

    static String missingCapability() {
        for (String c : CAPABILITIES) if (!CoreApi.has(c)) return c;
        return null;
    }

    public void onEnable() {
        if (!CoreApi.atLeast(ControlPlugin.MIN_CORE) || missingCapability() != null) {
            owner.getLogger().severe("Vystorm Core " + ControlPlugin.MIN_CORE + " or newer with the admin actions and game rules is required ("
                    + (missingCapability() == null ? "older Core" : "missing " + missingCapability()) + "); please update Core first.");
            owner.getServer().getPluginManager().disablePlugin(owner);
            return;
        }
        core = CoreApi.api().orElseThrow();
        owner.saveDefaultConfig();
        boolean standalone = standaloneDifficulty();
        if (!standalone) importDifficulty();
        loadSettings();
        loadSettingsLogOnce();
        tasks().asyncTimer(1200L, 24 * 60 * 60 * 20L, this::pruneArchive);
        lang = core.lang().register(owner);
        try {
            core.settings().config().register(owner, "config.yml", this::loadSettings);
            core.settings().config().range(owner, "log.archive-months", 0, 1200, 1);
            core.settings().config().label(owner, "log.archive-months", lang.ref("archive-name"), lang.ref("archive-desc"));
            core.settings().config().range(owner, "log.keep-months", 1, 120, 1);
            DifficultyPart.declareSettings(core.settings().config(), owner, lang, !standalone);
            for (String key : OWN_SWITCHES)
                core.settings().config().feature(owner, key, lang.ref("switch-names." + key), lang.ref("switches." + key));
        } catch (RuntimeException failure) { owner.getLogger().fine("Config editor not registered: " + failure); }
        loadFavourites();
        actions = new WorldActions(this);
        playerActions = new PlayerActions(this);
        itemActions = new ItemActions(this);
        menu = new WorldMenu(this);
        playerMenu = new PlayerMenu(this);
        inventoryCopies = new InventoryCopies(this, owner.getDataFolder().toPath().resolve("data").resolve("inventories"));
        home = new HomeMenu(this);
        serverActions = new ServerActions(this);
        serverMenu = new ServerMenu(this);
        durations = new DurationActions(this);
        dayLength = new DayLength(this);
        dayLength.enabled(owner.getConfig().getBoolean("day-length", true));
        try { dayLength.start(); } catch (RuntimeException | LinkageError failure) { owner.getLogger().log(Level.WARNING, "Day length driver not started", failure); }
        sky = new SkyActions(this);
        weatherLengths = new WeatherLengths(this);
        try { weatherLengths.start(); } catch (RuntimeException | LinkageError failure) { owner.getLogger().log(Level.WARNING, "Weather lengths not started", failure); }
        timeSync = new TimeSync(this);
        try { timeSync.start(); } catch (RuntimeException | LinkageError failure) { owner.getLogger().log(Level.WARNING, "Time sync not started", failure); }
        if (!Look.has(Look.ITEM_PICKER)) owner.getLogger().info("Give item picker unavailable on this Core.");
        if (!Look.has(Look.REGISTRY_PICKER)) owner.getLogger().info("Effect, enchantment and summon pickers unavailable on this Core.");
        moveActions = new MoveActions(this);
        moveForms = new MoveForms(this);
        worldTools = new WorldTools(this);
        worldToolsPage = new WorldToolsPage(this);
        serverTools = new ServerTools(this);
        ServerTools.watchReload(this);
        serverToolsPage = new ServerToolsPage(this);
        owner.getServer().getPluginManager().registerEvents(this, owner);
        owner.getServer().getPluginManager().registerEvents(new ControlChest.Clicks(), owner);
        try { menu.register(); playerMenu.register(); serverMenu.register(); home.register(); }
        catch (RuntimeException | LinkageError failure) { owner.getLogger().log(Level.WARNING, "Menu not registered as a panel; the chest menu is used", failure); }
        core.command().register(owner, lang, ControlCommands.spec(this));
        registerAdmin();
        // each player on his own thread (Folia); all at once on the main thread elsewhere
        tasks().timer(40L, 600L, () -> tasks().eachPlayer(this::refreshDashboard));
        playerMenu.registerPlayerMenuEntry();
        if (standalone) owner.getLogger().warning("Vystorm Difficulty (VystormDifficulty) is still installed, so Control's difficulty part does not start "
                + "(no double handling of damage, hunger, deaths and XP). Remove VystormDifficulty-*.jar: the part replaces it and copies its data once.");
        else startDifficulty();
        owner.getLogger().info("/vcontrol opens the menu (World, Players and Server; datapacks: " + serverActions.packs().source()
                + (ServerActions.tickAvailable() ? ", tick page" : ", no tick manager") + "); game rules: " + core.compat().gameRules().rules(Bukkit.getWorlds().getFirst()).size()
                + " (" + core.compat().gameRules().shape() + "), answers of vanilla commands " + (core.admin().actions().capturesAnswers() ? "captured" : "in chat")
                + (worlds.plugin() != null ? ", Vystorm Worlds linked" : "") + ".");
    }

    public void onDisable() {
        InventoryCopies copies = inventoryCopies;
        // Folia: only players this thread owns; the others were saved when they left or by their own region
        if (copies != null) for (Player p : List.copyOf(Bukkit.getOnlinePlayers()))
            if (Vystorm.vystorm_core.schedule.TaskGroup.owns(p)) copies.save(p);
        if (core != null) saveFavourites();
        DayLength dl = dayLength;
        if (dl != null) dl.stop();
        if (weatherLengths != null) weatherLengths.stop();
        if (timeSync != null) timeSync.stop();
        if (serverActions != null) serverActions.restorePauses();
        dashboard.clear(Bukkit::getPlayer);
        DifficultyPart d = difficulty;
        difficulty = null;
        if (d != null) d.stop();
        var oneOff = tasks;
        if (oneOff != null) { oneOff.close(); tasks = null; }
    }

    // ---- the difficulty part

    /** The standalone plugin is installed and enabled (Control soft-depends on it, so it is enabled before this). */
    boolean standaloneDifficulty() {
        Plugin p = owner.getServer().getPluginManager().getPlugin(DifficultyPart.STANDALONE);
        return p != null && p != owner && p.isEnabled();
    }

    /**
     * The one-time copy of plugins/VystormDifficulty/ (see {@link DifficultyImport}); the old folder is only read. An old
     * setting replaces a value of Control's config.yml only while that value is still the shipped default (Core writes
     * the defaults into config.yml at every start, also while the standalone plugin still runs), so a value an admin
     * already set in Control is kept. The marker is written only after config.yml was saved.
     */
    private void importDifficulty() {
        Path old = owner.getDataFolder().toPath().getParent().resolve(DifficultyPart.STANDALONE);
        Path target = owner.getDataFolder().toPath().resolve(DifficultyPart.SECTION);
        try {
            DifficultyImport.Outcome o = DifficultyImport.run(old, target);
            switch (o.kind()) {
                case IMPORTED -> {
                    owner.reloadConfig();
                    var c = owner.getConfig();
                    int taken = 0, kept = 0;
                    for (var e : o.settings().entrySet()) {
                        Object now = c.isSet(e.getKey()) ? c.get(e.getKey()) : null;
                        Object shipped = c.getDefaults() == null ? null : c.getDefaults().get(e.getKey());
                        if (now != null && !DifficultyImport.same(now, shipped)) { kept++; continue; }
                        if (!DifficultyImport.same(e.getValue(), now)) { c.set(e.getKey(), e.getValue()); taken++; }
                    }
                    if (taken > 0) c.save(new java.io.File(owner.getDataFolder(), "config.yml"));
                    String line = taken + " settings taken over into config.yml" + (kept > 0 ? ", " + kept + " kept because they were already changed in Control" : "");
                    DifficultyImport.finish(old, target, o, line + (o.note() != null ? " (" + o.note() + ")" : ""));
                    owner.getLogger().info("Imported plugins/" + DifficultyPart.STANDALONE + "/ once: " + o.files().size() + " files into difficulty/, "
                            + line + (o.note() != null ? " (" + o.note() + ")" : "") + "; the old folder is left as it is.");
                }
                case SKIPPED_HAS_DATA -> owner.getLogger().info("plugins/" + DifficultyPart.STANDALONE + "/ was not imported: difficulty/ already has newer data (see "
                        + DifficultyImport.MARKER + ").");
                default -> { }
            }
        } catch (IOException | RuntimeException failure) {
            owner.getLogger().log(Level.WARNING, "The import of plugins/" + DifficultyPart.STANDALONE + "/ failed; nothing was changed there", failure);
        }
    }

    private void startDifficulty() {
        DifficultyPart d = new DifficultyPart(owner);
        d.configReload(this::loadSettings);
        try {
            d.start(core, lang);
            difficulty = d;
        } catch (RuntimeException | LinkageError failure) {
            d.stop();
            owner.getLogger().log(Level.SEVERE, "The difficulty part could not start; the rest of Control works", failure);
        }
    }

    /** loadSettings runs before {@code core} is set on the first start; this applies the log settings then. */
    private void loadSettingsLogOnce() {
        var log = core.admin().actions().log(owner);
        log.keepMonths(Math.clamp(owner.getConfig().getInt("log.keep-months", 12), 1, 120));
        log.readNode(Section.LOG.node);
    }

    private volatile int archiveMonths;

    private void pruneArchive() {
        int months = archiveMonths;
        if (months <= 0) return;
        try {
            pruneArchive(owner.getDataFolder().toPath().resolve("log").resolve("old"), java.time.YearMonth.now(), months);
        } catch (java.io.IOException failure) { owner.getLogger().warning("Cannot expire archived logs: " + failure); }
    }

    static void pruneArchive(java.nio.file.Path archive, java.time.YearMonth now, int months) throws java.io.IOException {
        if (months <= 0 || !java.nio.file.Files.isDirectory(archive, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return;
        try (var files = java.nio.file.Files.newDirectoryStream(archive, "*.log")) {
            for (var file : files) {
                String name = file.getFileName().toString();
                if (!name.matches("[0-9]{4}-(0[1-9]|1[0-2])\\.log") || !java.nio.file.Files.isRegularFile(file, java.nio.file.LinkOption.NOFOLLOW_LINKS)) continue;
                if (java.time.YearMonth.parse(name.substring(0, 7)).isBefore(now.minusMonths(months - 1L)))
                    java.nio.file.Files.deleteIfExists(file);
            }
        }
    }

    void loadSettings() {
        owner.reloadConfig();
        var c = owner.getConfig();
        archiveMonths = Math.clamp(c.getInt("log.archive-months", 0), 0, 1200);
        hideDenied = c.getBoolean("hide-denied", true);
        staffNote = c.getBoolean("log.staff-note", true);
        worlds.enabled(c.getBoolean("worlds-link", true));
        DayLength dl = dayLength;
        if (dl != null) dl.enabled(c.getBoolean("day-length", true));
        List<String> broken = new ArrayList<>();
        transferTargets = List.copyOf(MoveActions.targets(c.getStringList("transfer.targets"), broken));
        for (String b : broken) owner.getLogger().warning("transfer.targets: \"" + LogLines.clean(b) + "\" is not host:port or name = host:port; skipped.");
        DifficultyPart d = difficulty;
        if (d != null) d.loadSettings();
        if (core != null) {
            var log = core.admin().actions().log(owner);
            log.keepMonths(Math.clamp(c.getInt("log.keep-months", 12), 1, 120));
            log.readNode(Section.LOG.node);
        }
    }

    private void registerAdmin() {
        try {
            core.admin().register(owner, new Vystorm.vystorm_core._uiMethods.admin.AdminModule("control", lang.ref("admin.title"), owner.getName(), "vcontrol",
                    DashboardGate.NODE, "vcontrol",
                    List.of(new Vystorm.vystorm_core._uiMethods.admin.AdminAction("log", lang.ref("admin.log"), Section.LOG.node, "log", "[filter]", "spawn_phantoms", false))));
        } catch (RuntimeException failure) { owner.getLogger().fine("Admin module not registered: " + failure); }
    }

    // ---- access

    /** Whether the viewer may use at least one page of the menu (own node AND vanilla node, family rule). */
    boolean mayOpen(Player p) { return mayWorld(p) || mayPlayers(p) || mayServer(p); }

    /** At least one page of the Server menu. */
    boolean mayServer(Player p) {
        if (p == null || !owner.isEnabled() || serverMenu == null) return false;
        return !serverMenu.visible(p).isEmpty();
    }

    /** {@code /vcontrol server [page]}: the Server menu (on that page). */
    void openServer(CommandSender sender, String page) {
        if (!(sender instanceof Player p)) { lang.send(sender, "console-only-log"); return; }
        if (!mayServer(p)) { lang.send(p, "no-permission"); return; }
        ControlState.View v = state.of(p.getUniqueId());
        if (page != null && !page.isBlank()) {
            ServerPage s = ServerPage.of(page.trim().toLowerCase(java.util.Locale.ROOT));
            if (s == null || !serverMenu.may(p, s)) { lang.send(p, "server.no-page", "page", page); return; }
            ServerMenu.applyArg(v, s.key());
        }
        v.notice = null;
        serverMenu.open(p);
    }

    /** Core's /vadmin asks a module for one node only: checked on join, before /vadmin and /vmenu, and every 30 seconds. */
    void refreshDashboard(Player p) { dashboard.refresh(p); }

    @EventHandler public void join(org.bukkit.event.player.PlayerJoinEvent event) {
        Player p = event.getPlayer();
        tasks().entityLater(p, 20L, () -> refreshDashboard(p));
    }

    @EventHandler(priority = org.bukkit.event.EventPriority.LOWEST)
    public void command(org.bukkit.event.player.PlayerCommandPreprocessEvent event) {
        String m = event.getMessage().toLowerCase(java.util.Locale.ROOT);
        if (m.startsWith("/vadmin") || m.startsWith("/vystorm_core:vadmin") || m.startsWith("/vmenu")) refreshDashboard(event.getPlayer());
    }

    /** At least one World page. */
    boolean mayWorld(Player p) {
        if (p == null || !owner.isEnabled()) return false;
        for (Section s : Section.WORLD) if (core.admin().actions().missing(p, s.nodes()) == null) return true;
        return false;
    }

    /** At least one action of the player page. */
    boolean mayPlayers(Player p) {
        if (p == null || !owner.isEnabled()) return false;
        for (PlayerAction a : PlayerAction.values()) if (core.admin().actions().missing(p, a.nodes) == null) return true;
        return false;
    }

    /** {@code /vcontrol}: the home page. */
    void openHome(CommandSender sender) {
        if (!(sender instanceof Player p)) { lang.send(sender, "console-only-log"); return; }
        if (!mayOpen(p)) { lang.send(p, "no-permission"); return; }
        state.of(p.getUniqueId()).notice = null;
        home.open(p);
    }

    /** {@code /vcontrol world [world]}: the World menu. */
    void openMenu(CommandSender sender, String world) {
        if (!(sender instanceof Player p)) { lang.send(sender, "console-only-log"); return; }
        if (!mayWorld(p)) { lang.send(p, "no-permission"); return; }
        ControlState.View v = state.of(p.getUniqueId());
        if (world != null) {
            if (Bukkit.getWorld(world) == null) { lang.send(p, "menu.no-world", "world", world); return; }
            v.world = world;
        }
        v.notice = null;
        menu.open(p);
    }

    /** {@code /vcontrol player [name]}: the player page of an online or known player; without a name the player picker. */
    /** {@code /vcontrol inventory <player> [ender]}: the read-only view (live when online, the copy saved at logout when not). */
    void openInventory(CommandSender sender, String name, String which) {
        if (!(sender instanceof Player p)) { lang.send(sender, "console-only-log"); return; }
        if (!p.hasPermission(InventoryCopies.NODE)) { lang.send(p, "no-permission"); return; }
        if (name == null || name.isBlank()) { lang.send(p, "player.unknown", "player", "?"); return; }
        Player online = Bukkit.getPlayerExact(name);
        UUID id = online != null ? online.getUniqueId() : core.data().knownPlayers().byName(name).map(k -> k.id()).orElse(null);
        String shown = online != null ? online.getName() : core.data().knownPlayers().byName(name).map(k -> k.name()).orElse(name);
        if (id == null) { lang.send(p, "player.unknown", "player", name); return; }
        inventoryCopies.open(p, id, shown, which != null && which.toLowerCase(java.util.Locale.ROOT).startsWith("e"));
    }

    void openPlayer(CommandSender sender, String name) {
        if (!(sender instanceof Player p)) { lang.send(sender, "console-only-log"); return; }
        if (!mayPlayers(p)) { lang.send(p, "no-permission"); return; }
        if (name == null || name.isBlank()) { playerMenu.pick(p, null, false); return; }
        Player online = Bukkit.getPlayerExact(name);
        UUID id = online != null ? online.getUniqueId() : core.data().knownPlayers().byName(name).map(k -> k.id()).orElse(null);
        String shown = online != null ? online.getName() : core.data().knownPlayers().byName(name).map(k -> k.name()).orElse(name);
        if (id == null) { lang.send(p, "player.unknown", "player", name); return; }
        playerMenu.open(p, id, shown);
    }

    // ---- Recent and Favourites of the home page (Core player data: the admin's persistent data)

    static final String RECENT_PREF = "recent", FAVOURITES_PREF = "favourite-actions";

    List<Catalog.Used> recent(Player p) {
        try { return Catalog.decode(core.settings().prefs().text(owner, p, RECENT_PREF, ""), Catalog.RECENT); }
        catch (RuntimeException | LinkageError unreadable) { return List.of(); }
    }

    List<Catalog.Used> favouriteActions(Player p) {
        try { return Catalog.decode(core.settings().prefs().text(owner, p, FAVOURITES_PREF, ""), Catalog.FAVOURITES); }
        catch (RuntimeException | LinkageError unreadable) { return List.of(); }
    }

    /** Remembers a successful action for the admin's Recent list (newest first, at most 10). */
    void used(Player admin, Catalog.Entry entry, String target, String name) {
        if (entry == null || admin == null) return;
        try {
            List<Catalog.Used> list = Catalog.push(recent(admin), new Catalog.Used(entry.id(), target, name), Catalog.RECENT);
            core.settings().prefs().setText(owner, admin, RECENT_PREF, Catalog.encode(list));
        } catch (RuntimeException | LinkageError unsaved) { owner.getLogger().fine("Recent not saved: " + unsaved); }
    }

    void toggleFavouriteAction(Player admin, String id) {
        try { core.settings().prefs().setText(owner, admin, FAVOURITES_PREF, Catalog.encode(Catalog.toggle(favouriteActions(admin), id))); }
        catch (RuntimeException | LinkageError unsaved) { owner.getLogger().fine("Favourite not saved: " + unsaved); }
    }

    /** Vystorm Chat runs and the viewer may mute there (its own node; the mute itself is Chat's). */
    boolean chatMute(Player viewer) {
        Plugin chat = Bukkit.getPluginManager().getPlugin("VystormChat");
        return chat != null && chat.isEnabled() && viewer.hasPermission("vystormchat.mute");
    }

    void showLog(CommandSender sender, String args) {
        if (!core.admin().actions().allowed(sender, Section.LOG.node)) { lang.send(sender, "no-permission"); return; }
        core.admin().actions().log(owner).readNode(Section.LOG.node);
        int page = 1;
        List<String> words = new ArrayList<>(List.of(args == null || args.isBlank() ? new String[0] : args.trim().split("\\s+")));
        if (!words.isEmpty() && words.getLast().matches("\\d{1,5}")) page = Integer.parseInt(words.removeLast());
        String filter = words.isEmpty() ? null : String.join(" ", words);
        int shown = page;
        core.admin().actions().log(owner).query(new Vystorm.vystorm_core.actions.LogQuery(filter, page, 10), entries -> {
            lang.send(sender, "log.header", "page", shown, "filter", filter == null ? "-" : LogLines.clean(filter));
            if (entries.isEmpty()) lang.send(sender, "log.empty");
            for (var e : entries) sender.sendMessage(LogLines.line(e));
        });
    }

    void reload(CommandSender sender) {
        if (!core.admin().actions().allowed(sender, "vystormcontrol.world.*")) { lang.send(sender, "no-permission"); return; }
        if (difficulty != null) difficulty.reload(sender);
        else { loadSettings(); lang.send(sender, "reloaded"); }
    }

    @EventHandler public void quit(PlayerQuitEvent event) {
        if (inventoryCopies != null) inventoryCopies.save(event.getPlayer());
        state.forget(event.getPlayer().getUniqueId());
        dashboard.forget(event.getPlayer().getUniqueId());
    }

    // ---- helpers for the menu

    /** Vystorm's English label of a rule, for the search (the viewer's own language is searched too). */
    String english(String id) {
        try {
            var l = Vystorm.vystorm_core.lang.Localization.get().core();
            String key = "game-rules.rule." + id + ".name";
            return l.has(key) ? l.plain("en", key) : id;
        } catch (RuntimeException | LinkageError failure) { return id; }
    }

    /** Vystorm Portals' spawn function (1.28.0+) is on: its /spawn and first-join spawn take precedence over the vanilla world spawn. */
    boolean portalsSpawn() {
        Plugin p = Bukkit.getPluginManager().getPlugin("VystormPortals");
        return p != null && p.isEnabled() && p.getConfig().isConfigurationSection("spawn") && p.getConfig().getBoolean("spawn.enabled", true);
    }

    /** "Changed back within 10 s": another plugin set the rule back after a menu write (until it adopts rule claims). */
    void watchRevert(CommandSender actor, World w, String rule, Object value) {
        if (!(actor instanceof Player p)) return;
        UUID id = p.getUniqueId();
        String world = w.getName();
        tasks().later(200L, () -> {
            World now = Bukkit.getWorld(world);
            if (now == null) return;
            Object v = core.compat().gameRules().value(now, rule).orElse(null);
            if (v == null || v.equals(value)) return;
            Player online = Bukkit.getPlayer(id);
            if (online == null) return;
            String text = lang.plain(online, "rules.reverted", "rule", rule, "world", world, "value", actions.show(online, v));
            ControlState.View view = state.peek(id);
            if (view != null) view.notice = text;
            online.sendMessage(LogLines.clean(text));
        });
    }

    // ---- favourites (data/favourites.yml)

    void toggleFavourite(Player p, String rule) {
        ControlState.View v = state.of(p.getUniqueId());
        v.toggleFavourite(rule);
        favourites.put(p.getUniqueId(), List.copyOf(v.favourites));
        saveFavourites();
    }

    private Path favouritesFile() { return owner.getDataFolder().toPath().resolve("data").resolve("favourites.yml"); }

    private void loadFavourites() {
        YamlConfiguration y = core.data().files().readYaml(favouritesFile(), owner.getLogger());
        if (y == null) return;
        for (String key : y.getKeys(false)) {
            try { favourites.put(UUID.fromString(key), List.copyOf(y.getStringList(key))); } catch (IllegalArgumentException ignored) { }
        }
        state.favourites(favourites);
    }

    private void saveFavourites() {
        YamlConfiguration y = new YamlConfiguration();
        favourites.forEach((id, list) -> y.set(id.toString(), list));
        try { core.data().files().write(favouritesFile(), y.saveToString().getBytes(StandardCharsets.UTF_8)); }
        catch (IOException failure) { owner.getLogger().warning("Cannot save favourites: " + failure.getMessage()); }
    }
}
