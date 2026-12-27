package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.CoreApi;
import Vystorm.vystorm_core.lang.Lang;
import at.esoren.vystormcontrol.difficulty.DifficultyPart;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Vystorm Control: admin menus for vanilla commands. The home page ({@link HomeMenu}), the World menu (game rules, time, weather, difficulty,
 * border, spawn, log), the player page ({@link PlayerMenu}, 0.2.0) and the Server menu ({@link ServerMenu}, 0.3.0). Built on Core's action runner, game-rule part and pickers; every menu has its own
 * permission nodes ({@link Section}, {@link PlayerAction}, {@link ServerAction}).
 */
public final class FullMode implements Listener {
    /** Internal part of this class, see {@link FullModeMenus}; made on first use (stateless, a second copy from a race does no harm). */
    private FullModeMenus menusPart;
    private FullModeMenus menus() { FullModeMenus h = menusPart; if (h == null) menusPart = h = new FullModeMenus(this); return h; }
    /** Internal part of this class, see {@link FullModeSetup}; made on first use (stateless, a second copy from a race does no harm). */
    private FullModeSetup setupPart;
    private FullModeSetup setup() { FullModeSetup h = setupPart; if (h == null) setupPart = h = new FullModeSetup(this); return h; }
    final JavaPlugin owner;

    FullMode(JavaPlugin owner) {
        this.owner = owner;
        dashboard = new DashboardGate(owner, this::mayOpen);
    }

    JavaPlugin owner() { return owner; }
    static final List<String> CAPABILITIES = List.of("admin-actions", "game-rules", "rule-claims");

    API core;
    Lang lang;
    final ControlState state = new ControlState();
    final WorldsLink worlds = new WorldsLink();
    WorldActions actions;
    WorldMenu menu;
    private PlayerActions playerActions;
    private ItemActions itemActions;
    PlayerMenu playerMenu;
    InventoryCopies inventoryCopies;
    HomeMenu home;
    private ServerActions serverActions;
    ServerMenu serverMenu;
    /** Day length per world and the duration actions (0.5.0). */
    DayLength dayLength;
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
    volatile List<MoveActions.Target> transferTargets = List.of();
    /** The /vadmin module's node, kept on everyone who may use any Control page (see {@link DashboardGate}). */
    private final DashboardGate dashboard;
    final Map<UUID, List<String>> favourites = new ConcurrentHashMap<>();
    volatile boolean hideDenied = true, staffNote = true;
    /** Control's own on/off switches in config.yml; their names are lang keys switch-names.KEY and switches.KEY. */
    static final java.util.List<String> OWN_SWITCHES = java.util.List.of("hide-denied", "worlds-link", "day-length", InventoryCopies.SWITCH);
    /** The difficulty part; null while it does not run (standalone Vystorm Difficulty installed, or it failed to start). */
    volatile DifficultyPart difficulty;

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
        if (!standalone) setup().importDifficulty();
        loadSettings();
        setup().loadSettingsLogOnce();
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
        } catch (RuntimeException failure) { owner.getLogger().warning("Config editor not registered, so /vadmin config cannot show or change Control's settings: " + failure); }
        menus().loadFavourites();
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
        setup().registerAdmin();
        // each player on his own thread (Folia); all at once on the main thread elsewhere
        tasks().timer(40L, 600L, () -> tasks().eachPlayer(this::refreshDashboard));
        playerMenu.registerPlayerMenuEntry();
        if (standalone) owner.getLogger().warning("Vystorm Difficulty (VystormDifficulty) is still installed, so Control's difficulty part does not start "
                + "(no double handling of damage, hunger, deaths and XP). Remove VystormDifficulty-*.jar: the part replaces it and copies its data once.");
        else setup().startDifficulty();
        owner.getLogger().info("/vcontrol opens the menu (World, Players and Server; datapacks: " + serverActions.packs().source()
                + (ServerActions.tickAvailable() ? ", tick page" : ", no tick manager") + "); game rules: " + core.compat().gameRules().rules(Bukkit.getWorlds().getFirst()).size()
                + " (" + core.compat().gameRules().shape() + "), answers of vanilla commands " + (core.admin().actions().capturesAnswers() ? "captured" : "in chat")
                + (worlds.plugin() != null ? ", Vystorm Worlds linked" : "") + ".");
    }

    /**
     * Whether an open inventory is one of this plugin's chest menus (Control chest, difficulty menus or any later one):
     * its holder is a class of this plugin. Internal, not API.
     */
    static boolean ownMenu(Object holder) {
        return holder != null && holder.getClass().getName().startsWith("at.esoren.vystormcontrol.");
    }

    public void onDisable() {
        var inventory = core == null ? null : core.compat().inventory();
        if (inventory != null) for (Player p : List.copyOf(Bukkit.getOnlinePlayers())) {
            if (!Vystorm.vystorm_core.schedule.TaskGroup.owns(p)) continue; // Folia: players are kicked before plugins stop
            if (ownMenu(inventory.top(p.getOpenInventory()).getHolder())) p.closeInventory();   // the icons of a menu left open could be taken out
        }
        InventoryCopies copies = inventoryCopies;
        // Folia: only players this thread owns; the others were saved when they left or by their own region
        if (copies != null) {
            copies.flush();   // copies of players who left and are still waiting for the background write
            for (Player p : List.copyOf(Bukkit.getOnlinePlayers()))
                if (Vystorm.vystorm_core.schedule.TaskGroup.owns(p)) copies.saveNow(p);
        }
        if (core != null) menus().saveFavourites();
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

    boolean standaloneDifficulty() { return setup().standaloneDifficulty(); }

    volatile int archiveMonths;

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

    void loadSettings() { setup().loadSettings(); }

    // ---- access

    /** Whether the viewer may use at least one page of the menu (own node AND vanilla node, family rule). */
    boolean mayOpen(Player p) { return mayWorld(p) || mayPlayers(p) || mayServer(p); }

    boolean mayServer(Player p) { return menus().mayServer(p); }
    void openServer(CommandSender sender, String page) { menus().openServer(sender, page); }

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

    boolean mayWorld(Player p) { return menus().mayWorld(p); }
    boolean mayPlayers(Player p) { return menus().mayPlayers(p); }
    void openHome(CommandSender sender) { menus().openHome(sender); }
    void openMenu(CommandSender sender, String world) { menus().openMenu(sender, world); }
    void openInventory(CommandSender sender, String name, String which) { menus().openInventory(sender, name, which); }
    void openPlayer(CommandSender sender, String name) { menus().openPlayer(sender, name); }

    // ---- Recent and Favourites of the home page (Core player data: the admin's persistent data)

    static final String RECENT_PREF = "recent", FAVOURITES_PREF = "favourite-actions";

    List<Catalog.Used> recent(Player p) { return menus().recent(p); }
    List<Catalog.Used> favouriteActions(Player p) { return menus().favouriteActions(p); }
    void used(Player admin, Catalog.Entry entry, String target, String name) { menus().used(admin, entry, target, name); }
    void toggleFavouriteAction(Player admin, String id) { menus().toggleFavouriteAction(admin, id); }
    boolean chatMute(Player viewer) { return menus().chatMute(viewer); }
    void showLog(CommandSender sender, String args) { menus().showLog(sender, args); }
    void reload(CommandSender sender) { menus().reload(sender); }

    @EventHandler public void quit(PlayerQuitEvent event) {
        if (inventoryCopies != null) inventoryCopies.save(event.getPlayer());
        state.forget(event.getPlayer().getUniqueId());
        dashboard.forget(event.getPlayer().getUniqueId());
    }

    // ---- helpers for the menu

    String english(String id) { return menus().english(id); }
    boolean portalsSpawn() { return menus().portalsSpawn(); }
    void watchRevert(CommandSender actor, World w, String rule, Object value) { menus().watchRevert(actor, w, rule, value); }

    // ---- favourites (data/favourites.yml)

    void toggleFavourite(Player p, String rule) { menus().toggleFavourite(p, rule); }

    Path favouritesFile() { return owner.getDataFolder().toPath().resolve("data").resolve("favourites.yml"); }

}
