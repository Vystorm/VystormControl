package at.esoren.vystormcontrol.difficulty;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.region.Region;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.Map;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExhaustionEvent;
import org.bukkit.event.entity.EntityRegainHealthEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.projectiles.ProjectileSource;

/**
 * The difficulty part of Vystorm Control (formerly the plugin Vystorm Difficulty): every player chooses their own
 * difficulty profile with {@code /vdifficulty}. Mob attributes follow the world's base profile; damage between mobs and a
 * player, hunger, regeneration, environment damage, death rules and XP rewards follow that player's profile.
 *
 * <p>The part runs inside Control: its settings are the {@code difficulty:} section of Control's config.yml, its data
 * lives in {@code plugins/VystormControl/difficulty/}, its texts under {@code difficulty.} in Control's language files.
 * Everything Core needs a plugin for (events, tasks, panels, commands, placeholders, threat) is registered for Control.
 */
public final class DifficultyPart implements Listener {
    /** Internal part of this class, see {@link DifficultyChoices}; made on first use (stateless, a second copy from a race does no harm). */
    private DifficultyChoices choicesPart;
    private DifficultyChoices choices() { DifficultyChoices h = choicesPart; if (h == null) choicesPart = h = new DifficultyChoices(this); return h; }
    /** Internal part of this class, see {@link DifficultyCommandActions}; made on first use (stateless, a second copy from a race does no harm). */
    private DifficultyCommandActions commandsPart;
    private DifficultyCommandActions commands() { DifficultyCommandActions h = commandsPart; if (h == null) commandsPart = h = new DifficultyCommandActions(this); return h; }
    /** Internal part of this class, see {@link DifficultyEvents}; made on first use (stateless, a second copy from a race does no harm). */
    private DifficultyEvents eventsPart;
    private DifficultyEvents events() { DifficultyEvents h = eventsPart; if (h == null) eventsPart = h = new DifficultyEvents(this); return h; }

    static final String USE = "vystormdifficulty.use", KEEP = "vystormdifficulty.keepinventory", ADMIN = "vystormdifficulty.admin",
            BYPASS = "vystormdifficulty.bypass-cooldown", VANILLA_PERMISSION = "minecraft.command.difficulty";
    /** The node that sees the players' choices in Control's World menu. */
    public static final String ADMIN_NODE = ADMIN;
    /** The standalone plugin this part replaces; while it is installed and enabled the part does not start. */
    public static final String STANDALONE = "VystormDifficulty";
    /** The section of Control's config.yml with the part's settings, also the prefix of its feature switches. */
    public static final String SECTION = "difficulty";
    static final Set<String> VANILLA_NAMES = Set.of("peaceful", "easy", "normal", "hard");

    final JavaPlugin host;
    private final Logger log;
    private final File folder;
    private volatile boolean running, stopped;
    API core;
    PartLang lang;
    ProfileRegistry profiles;
    private final Map<UUID, String> adminWorlds = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, Integer> adminPages = new java.util.concurrent.ConcurrentHashMap<>();
    WorldSettings worlds = new WorldSettings();
    PlayerStore store;
    MobScaler mobs;
    Contributors contributors = new Contributors();
    /** The XP fractions of the players' kills (memory only, dropped on quit). */
    XpCarry xpCarry = new XpCarry();
    /** rewards.scale-with-player-damage: the XP bonus follows the share of the mob's health the players took off. */
    boolean scaleWithPlayerDamage = true;
    private volatile Feature.Switches switches;
    private Feature.Switches commandSwitches;
    Caps caps = Caps.DEFAULT;
    Switching.Rules rules = Switching.Rules.DEFAULT;
    double keepXpCap = 1.0;
    private Set<String> skipReasons = Set.of("CUSTOM", "COMMAND");
    private int sweepPerSecond = 200;
    /** /difficulty cleanup: no mob is scaled until the next reload or restart. */
    boolean attributesPaused;
    String commandLabel = "vdifficulty";
    DifficultyPanels panels;
    NamespacedKey threatKey;
    private List<org.bukkit.permissions.Permission> permissions = List.of();

    public DifficultyPart(JavaPlugin host) {
        this.host = host;
        this.log = new PartLogger(host.getLogger());
        this.folder = new File(host.getDataFolder(), SECTION);
    }

    API core() { return core; }
    PartLang lang() { return lang; }
    JavaPlugin host() { return host; }

    // ---- what the plugin object gave the standalone plugin

    Logger getLogger() { return log; }

    /** {@code plugins/VystormControl/difficulty/}: worlds.yml, profiles/, data/players.json. */
    File getDataFolder() { return folder; }

    /** The {@code difficulty:} section of Control's config.yml (its defaults when the file has none yet). */
    ConfigurationSection getConfig() {
        ConfigurationSection s = host.getConfig().getConfigurationSection(SECTION);
        if (s != null) return s;
        ConfigurationSection d = host.getConfig().getDefaults() == null ? null : host.getConfig().getDefaults().getConfigurationSection(SECTION);
        return d != null ? d : new MemoryConfiguration();
    }

    /** True while Control is enabled and the part started. */
    public boolean isEnabled() { return running && host.isEnabled(); }

    /** Log lines of the part start with "[Difficulty]" behind Control's own prefix. */
    static final class PartLogger extends Logger {
        private final Logger parent;

        PartLogger(Logger parent) {
            super(parent.getName() + ".Difficulty", null);
            this.parent = parent;
            setParent(parent);
        }

        @Override public void log(LogRecord record) {
            record.setMessage("[Difficulty] " + record.getMessage());
            record.setLoggerName(parent.getName()); // Paper prints the logger name as the prefix: "[VystormControl] [Difficulty] ..."
            parent.log(record);
        }
    }

    // ---- switches

    static boolean enabled(DifficultyPart plugin, Feature feature) {
        Feature.Switches current = plugin == null ? null : plugin.switches;
        return current == null || current.on(feature);
    }

    boolean on(Feature feature) { return enabled(this, feature); }

    boolean off(CommandSender sender, Feature feature) {
        if (on(feature)) return false;
        Feature.Switches current = switches;
        if (feature != Feature.DIFFICULTY && current != null && !current.off().contains(feature))
            lang.send(sender, "feature-needs", "switch", Feature.DIFFICULTY.full(), "name", lang.plain(sender, Feature.DIFFICULTY.label()));
        else lang.send(sender, "feature-off");
        return true;
    }

    // ---- lifecycle

    /**
     * Starts the part inside Control (after Control's config and language are loaded). Control has checked the Core
     * version, the standalone plugin and done the one-time import before.
     */
    public void start(API core, Lang controlLang) {
        this.core = core;
        permissions = PartPermissions.register(host.getServer().getPluginManager());
        loadSettings();
        lang = new PartLang(controlLang);
        threatKey = new NamespacedKey(host, "difficulty");
        var files = core.data().files();
        profiles = new ProfileRegistry(getDataFolder().toPath().resolve("profiles"), files::write, core.data().yaml(), getLogger());
        try { profiles.load(); } catch (IOException failure) { getLogger().log(Level.SEVERE, "Profiles could not be read", failure); }
        loadWorlds();
        store = new PlayerStore(PlayerStore.file(getDataFolder().toPath().resolve("data").resolve("players.json"), files),
                Executors.newSingleThreadExecutor(task -> { Thread t = new Thread(task, "VystormControl difficulty players.json"); t.setDaemon(true); return t; }), getLogger());
        store.load();
        mobs = new MobScaler(core.compat().server(), core.compat().gameplay(), this::skipped);
        running = true;
        host.getServer().getPluginManager().registerEvents(this, host);
        host.getServer().getPluginManager().registerEvents(new ChestMenus.Clicks(), host);
        handleEvents(core.priority().stages());
        var tasks = core.tasks().of(host, "difficulty");
        tasks.timer(100, 100, store::flush);
        // Folia: no sweep over the mobs of all regions; each mob is set on its own thread when its chunk loads
        if (!Vystorm.vystorm_core.schedule.TaskGroup.regionThreaded())
            tasks.timer(1, 1, () -> { if (!mobs.attributes().isEmpty()) mobs.sweep(Math.max(1, sweepPerSecond / 20), this::mobProfile); });
        // each player on his own thread (Folia); all at once on the main thread elsewhere
        tasks.timer(20, 20, () -> tasks.eachPlayer(this::observeRules));
        tasks.timer(200, 200, () -> { contributors.purge(System.currentTimeMillis()); tasks.eachPlayer(this::pushThreat); });
        if (!Vystorm.vystorm_core.schedule.TaskGroup.regionThreaded()) for (World w : Bukkit.getWorlds()) mobs.enqueue(w);
        try { DifficultyPlaceholders.register(core.placeholders(), this); }
        catch (RuntimeException failure) { getLogger().log(Level.WARNING, "Placeholders not registered", failure); }
        try { panels = new DifficultyPanels(this, core.gui().panels()); panels.register(); }
        catch (RuntimeException | LinkageError failure) { panels = null; getLogger().log(Level.WARNING, "Menus not registered as panels; the chest menus are used", failure); }
        registerCommands();
        getLogger().info(profiles.all().size() + " profiles loaded (" + String.join(", ", profiles.ids()) + "), " + store.all().size()
                + " player choices; /" + commandLabel + " opens the menu" + (commandLabel.equals("difficulty") ? ", the vanilla command is /minecraft:difficulty." : "."));
    }

    /** Control's onDisable. */
    public void stop() {
        running = false;
        // After stop (also after a failed start) every handler finds the part switched off; nothing re-enables it.
        stopped = true;
        switches = Feature.Switches.without(Feature.DIFFICULTY);
        PartPermissions.unregister(host.getServer().getPluginManager(), permissions);
        permissions = List.of();
        if (store != null) store.close();
        try { if (core != null) core.runtime().threat().get().removeOwner(host); } catch (RuntimeException | LinkageError ignored) { }
    }

    /** Reads the difficulty section of Control's config.yml (Control has read the file); Control's reload hook calls it. */
    public void loadSettings() {
        if (stopped) return;
        var c = getConfig();
        Feature.Switches before = switches;
        switches = Feature.Switches.read(c);
        Caps previousCaps = caps;
        caps = Caps.read(c);
        rules = new Switching.Rules(Math.max(0, c.getLong("switching.cooldown-minutes", 30)) * 60_000L,
                Math.max(0, c.getLong("switching.combat-seconds", 15)) * 1000L, Math.max(0, c.getLong("switching.death-rules-delay-minutes", 30)) * 60_000L);
        keepXpCap = Math.max(0, c.getDouble("keep-inventory.xp-cap", 1.0));
        scaleWithPlayerDamage = c.getBoolean("rewards.scale-with-player-damage", true);
        Set<String> reasons = new java.util.HashSet<>();
        for (String r : c.getStringList("mobs.skip-spawn-reasons")) reasons.add(r.trim().toUpperCase(Locale.ROOT));
        skipReasons = Set.copyOf(reasons);
        sweepPerSecond = Math.max(1, c.getInt("mobs.sweep-per-second", 200));
        if (mobs != null && (before == null || !before.equals(switches) || !caps.equals(previousCaps))) for (World w : Bukkit.getWorlds()) mobs.enqueue(w);
        if (commandSwitches != null && !commandSwitches.equals(switches)) {
            commandSwitches = switches;
            try { core.command().refresh(); } catch (RuntimeException failure) { getLogger().warning("Command lists could not be sent again: " + failure); }
        }
    }

    /** Labels of the part's feature switches in Core's /vadmin features (Control registers its config.yml itself). */
    public static void declareSettings(Vystorm.vystorm_core._uiMethods.settings.ConfigEditorInterface config,
                                       org.bukkit.plugin.Plugin plugin, Lang controlLang, boolean embedded) {
        PartLang lang = new PartLang(controlLang);
        for (Feature feature : Feature.values()) {
            if (!embedded && feature == Feature.REPLACE_COMMAND) continue;
            config.feature(plugin, feature.full(), lang.ref(feature.label()), lang.ref(feature.description()));
            if (feature.needsRestart()) config.activation(plugin, feature.full(), Vystorm.vystorm_core._uiMethods.settings.SettingPolicy.Activation.RESTART);
        }
    }

    // ---- what Control's World menu reads

    /** Opens a player's own difficulty page (the same as /difficulty). */
    public void openPage(Player p) { menu(p); }

    int adminPage(Player p) { return adminPages.getOrDefault(p.getUniqueId(), 0); }
    void adminPage(Player p, int page) { adminPages.put(p.getUniqueId(), page); }
    String adminWorld(Player p) { return adminWorlds.getOrDefault(p.getUniqueId(), p.getWorld().getName()); }
    List<String> worldNames() {
        Set<String> names = new LinkedHashSet<>(List.of(WorldSettings.DEFAULT));
        for (World w : Bukkit.getWorlds()) names.add(w.getName());
        for (String saved : worlds.explicit().keySet()) if (names.stream().noneMatch(saved::equalsIgnoreCase)) names.add(saved);
        return List.copyOf(names);
    }
    void selectWorld(Player p, String key) {
        adminWorlds.put(p.getUniqueId(), key);
        adminPage(p, 0);
    }
    WorldSettings.World settings(String key) { return worlds.of(key); }

    /** Opens the part's admin page (world base profiles, profiles, caps) for holders of vystormdifficulty.admin. */
    public void openAdminPage(Player p) { openAdminPage(p, p.getWorld().getName()); }

    public void openAdminPage(Player p, String world) {
        if (!p.hasPermission(ADMIN)) { lang.send(p, "no-permission"); return; }
        selectWorld(p, world);
        openAdmin(p);
    }

    /** The chosen profile's shown name of an online player, or null when they chose none. */
    public String choiceName(CommandSender viewer, Player p) {
        PlayerState s = store == null ? null : store.peek(p.getUniqueId());
        Profile chosen = s == null ? null : profiles.get(s.choice);
        return chosen == null ? null : name(viewer, chosen);
    }

    /** The shown name of the profile that applies to an online player where they stand. */
    public String effectiveName(CommandSender viewer, Player p) { return name(viewer, effective(p).profile()); }

    /** difficulty.enabled of Control's config.yml. */
    public boolean switchedOn() { return on(Feature.DIFFICULTY); }

    /** Reads worlds.yml; a file with an error is left alone and the last settings stay. */
    void loadWorlds() {
        Path file = getDataFolder().toPath().resolve("worlds.yml");
        try {
            if (!Files.exists(file)) {
                worlds.put(WorldSettings.DEFAULT, WorldSettings.World.VANILLA.withKeep(false, DeathLoss.KeepMode.FULL, 50));
                worldsBroken = false;
                saveWorlds();
                return;
            }
            List<String> problems = new ArrayList<>();
            WorldSettings candidate = WorldSettings.read(Files.readString(file, StandardCharsets.UTF_8), problems);
            candidate.validate(profiles.ids(), problems);
            if (!problems.isEmpty()) throw new org.bukkit.configuration.InvalidConfigurationException(String.join(", ", problems));
            worlds = candidate;
            for (String p : problems) getLogger().warning("worlds.yml: " + p);
            worldsBroken = false;
        } catch (org.bukkit.configuration.InvalidConfigurationException | IOException broken) {
            worldsBroken = true;
            getLogger().severe("worlds.yml could not be read (" + ProfileRegistry.why(core.data().yaml(), file, broken) + "); it is not written until it is fixed. The previous settings remain active.");
        }
    }

    private boolean worldsBroken;

    boolean saveWorlds() {
        if (worldsBroken) return false;
        try { core.data().files().write(getDataFolder().toPath().resolve("worlds.yml"), worlds.write().getBytes(StandardCharsets.UTF_8)); return true; }
        catch (IOException failure) { getLogger().warning("Cannot save worlds.yml: " + failure.getMessage()); return false; }
    }

    // ---- resolving

    WorldSettings.World world(World w) { return worlds.of(w == null ? null : w.getName()); }

    /** The profile that scales the mobs of a world (vanilla while switched off or paused). */
    Profile mobProfile(World w) {
        if (!on(Feature.MOB_ATTRIBUTES) || attributesPaused) return null;
        Profile profile = profiles.orVanilla(world(w).baseProfile());
        double health = profile.get(Setting.MOB_HEALTH);
        double capped = Caps.within(health, caps.mobHealth());
        return capped == health ? profile : profile.with(Setting.MOB_HEALTH, capped);
    }

    String regionValue(Location at) {
        if (at == null || at.getWorld() == null) return null;
        try {
            for (Region r : core.area().regions().at(at)) {
                Optional<String> v = r.attribute(Resolver.ATTRIBUTE);
                if (v.isPresent()) return v.get();
            }
        } catch (RuntimeException | LinkageError failure) { return null; }
        return null;
    }

    Resolver.Effective effective(Player p) { return effective(p.getUniqueId(), p.getLocation(), false); }

    /** {@code forDeath}: the death rules' profile, which stays harder for a while after an easier change. */
    Resolver.Effective effective(UUID id, Location at, boolean forDeath) {
        World w = at == null ? null : at.getWorld();
        WorldSettings.World ws = world(w);
        Profile base = profiles.orVanilla(ws.baseProfile());
        if (!on(Feature.DIFFICULTY)) return new Resolver.Effective(Profile.vanilla(), Resolver.Source.WORLD);
        PlayerState s = store.peek(id);
        String choiceId = s == null ? null : forDeath ? Switching.deathChoice(s, System.currentTimeMillis()) : s.choice;
        return Resolver.effective(base, ws.allowed(), on(Feature.REGIONS) ? regionValue(at) : null, profiles.get(choiceId), profiles::get,
                on(Feature.PLAYER_CHOICE), on(Feature.REGIONS));
    }

    /** The profile a player's own choice is measured against: the choice, else the world's base profile. */
    Profile current(Player p) {
        PlayerState s = store.peek(p.getUniqueId());
        Profile choice = s == null ? null : profiles.get(s.choice);
        return choice != null ? choice : profiles.orVanilla(world(p.getWorld()).baseProfile());
    }

    boolean keepAllowed(Player p) { return on(Feature.KEEP_INVENTORY) && world(p.getWorld()).keepChoice() && p.hasPermission(KEEP); }

    boolean keepOn(Player p) {
        PlayerState s = store.peek(p.getUniqueId());
        return s != null && keepAllowed(p) && Switching.keepsOnDeath(s, System.currentTimeMillis());
    }

    /** The XP factor of a player's kills here: profile factor, at most 1 in a peaceful zone and with keep inventory on. */
    double xpFactor(Player p) {
        if (!on(Feature.REWARDS)) return 1;
        Resolver.Effective e = effective(p);
        double f = e.profile().get(Setting.XP);
        if (e.peaceful()) f = Math.min(f, 1);
        if (keepOn(p)) f = Math.min(f, keepXpCap);
        return f;
    }

    boolean skipped(LivingEntity e) {
        try {
            if (core.loot().mobs().owner(e).isPresent()) return true;
            if (core.mobs().service().map(s -> s.byEntity(e).isPresent()).orElse(false)) return true;
        } catch (RuntimeException | LinkageError ignored) { }
        try {
            CreatureSpawnEvent.SpawnReason reason = core.compat().gameplay().getEntitySpawnReason(e);
            return reason != null && skipReasons.contains(reason.name());
        } catch (RuntimeException | LinkageError unknown) { return false; }
    }

    /** A mob whose damage and health follow the players' profiles. */
    boolean relational(Entity e) { return e instanceof LivingEntity le && mobs != null && mobs.eligible(le); }

    static Entity source(Entity damager) {
        if (damager instanceof Projectile projectile) {
            ProjectileSource shooter = projectile.getShooter();
            if (shooter instanceof Entity entity) return entity;
        }
        return damager;
    }

    // ---- events

    void handleEvents(EventStages stages) {
        stages.handle(host(), EntityDamageEvent.class, EventStage.ADJUST, this::damage);
        stages.handle(host(), EntityDamageEvent.class, EventStage.OBSERVE, this::damaged);
        stages.handle(host(), EntityRegainHealthEvent.class, EventStage.ADJUST, this::regain);
        stages.handle(host(), EntityExhaustionEvent.class, EventStage.ADJUST, this::exhaustion);
        stages.handle(host(), PlayerDeathEvent.class, EventStage.ADJUST, this::death);
        stages.handle(host(), EntityDeathEvent.class, EventStage.ADJUST, this::mobDeath);
        stages.handle(host(), CreatureSpawnEvent.class, EventStage.OBSERVE, this::spawned);
    }

    public void damage(EntityDamageEvent event) { events().damage(event); }
    public void damaged(EntityDamageEvent event) { events().damaged(event); }

    /** The health a hit really takes off a mob: the final damage, at most the health the mob still has. */
    static double dealt(EntityDamageEvent event) {
        double damage = event.getFinalDamage();
        if (event.getEntity() instanceof LivingEntity le) damage = Math.min(damage, Math.max(0, le.getHealth()));
        return Math.max(0, damage);
    }

    /** The mob's max health (attribute value, with every modifier). */
    @SuppressWarnings("deprecation")
    static double maxHealth(LivingEntity mob) {
        try { return mob.getMaxHealth(); } catch (RuntimeException | LinkageError unknown) { return 0; }
    }

    public void regain(EntityRegainHealthEvent event) { events().regain(event); }
    public void exhaustion(EntityExhaustionEvent event) { events().exhaustion(event); }
    public void spawned(CreatureSpawnEvent event) { events().spawned(event); }

    @EventHandler
    public void entitiesLoaded(EntitiesLoadEvent event) {
        if (mobs == null) return;
        List<LivingEntity> living = new ArrayList<>();
        for (Entity e : event.getEntities()) if (e instanceof LivingEntity le && !(e instanceof Player)) living.add(le);
        if (Vystorm.vystorm_core.schedule.TaskGroup.regionThreaded()) {
            // Folia: on the mob's own thread next tick instead of the shared sweep
            if (mobs.attributes().isEmpty()) return;
            var tasks = core.tasks().of(host, "difficulty");
            for (LivingEntity le : living) tasks.entity(le, () -> { if (le.isValid() && !attributesPaused) mobs.apply(le, mobProfile(le.getWorld())); });
            return;
        }
        mobs.enqueue(living);
    }

    @EventHandler public void join(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        pushThreat(player);
        PlayerState state = store.peek(player.getUniqueId());
        if (state != null && state.keepNotice) {
            lang.send(player, state.keepInventory ? "keep-on" : "keep-off", "cap", fmt(keepXpCap));
            player.sendMessage(retentionText(player, player));
            state.keepNotice = false;
            store.changed();
        }
    }

    @EventHandler public void changedWorld(PlayerChangedWorldEvent event) { pushThreat(event.getPlayer()); }

    @EventHandler public void quit(PlayerQuitEvent event) {
        xpCarry.forget(event.getPlayer().getUniqueId());
        forgetMenus(event.getPlayer().getUniqueId());
    }

    void forgetMenus(UUID id) {
        adminWorlds.remove(id);
        adminPages.remove(id);
        if (panels != null) panels.forget(id);
    }

    public void death(PlayerDeathEvent event) { events().death(event); }
    DeathLoss.Rules deathRules(Player p, long now) { return events().deathRules(p, now); }
    void applyDeath(PlayerDeathEvent event, Player p, DeathLoss.Rules r, long now) { events().applyDeath(event, p, r, now); }

    /** What the last death handled (for /difficulty info and the server proof). */
    record DeathReport(UUID player, int kept, int lost, DeathLoss.Rules rules) {}
    void recordDeath(Player player, int kept, int lost, DeathLoss.Rules rules) { events().recordDeath(player, kept, lost, rules); }
    public void mobDeath(EntityDeathEvent event) { events().mobDeath(event); }

    record KillReport(int base, int paid, List<Double> factors, double effective) {}

    void recordKill(UUID player, int base, int paid, List<Double> factors, double effective) { events().recordKill(player, base, paid, factors, effective); }

    // ---- threat

    void mute(Player player) { choices().mute(player); }
    void observeRules(Player player) { choices().observeRules(player); }
    void pushThreat(Player p) { choices().pushThreat(p); }

    // ---- changes from commands and menus

    /** The language key and wait time of a decision that refused a change. */
    static String refusalKey(Switching.Decision d) { return d.outcome() == Switching.Outcome.COMBAT ? "refused-combat" : "refused-cooldown"; }

    static String waitText(Switching.Decision d) { return Durations.format(Math.max(1, (d.waitMillis() + 999) / 1000)); }

    void refuse(CommandSender to, Switching.Decision d) { lang.send(to, refusalKey(d), "time", waitText(d)); }

    boolean followWorld(Player player) { return choices().followWorld(player); }
    boolean choose(CommandSender by, Player target, UUID id, Profile to, boolean force) { return choices().choose(by, target, id, to, force); }

    boolean keepInventory(CommandSender by, Player target, UUID id, boolean wanted, boolean force) { return choices().keepInventory(by, target, id, wanted, force); }
    String name(CommandSender viewer, Profile p) { return choices().name(viewer, p); }
    List<String> summary(CommandSender viewer, Profile p) { return choices().summary(viewer, p); }

    static boolean worldAttribute(Setting s) {
        return s == Setting.MOB_SPEED || s == Setting.MOB_FOLLOW_RANGE || s == Setting.MOB_KNOCKBACK_BONUS;
    }

    String value(CommandSender viewer, Setting s, double v) {
        return s.flag ? lang.plain(viewer, v >= 0.5 ? "yes" : "no") : valueText(s, v);
    }

    static String valueText(Setting s, double v) {
        return s == Setting.KEEP_PERCENT || s == Setting.XP_KEEP_PERCENT ? ProfileFiles.format(s, v) + " %"
                : s == Setting.STARVATION_FLOOR ? ProfileFiles.format(s, v) : s == Setting.MOB_KNOCKBACK_BONUS ? "+" + ProfileFiles.format(s, v) : "x" + ProfileFiles.format(s, v);
    }

    List<String> tooltip(CommandSender viewer, Profile p) { return choices().tooltip(viewer, p); }

    static List<String> grouped(Profile p, java.util.function.Function<Setting.Group, String> group, java.util.function.Function<Setting, String> label,
                                java.util.function.BiFunction<Setting, Double, String> value, String nothing) {
        List<String> out = new ArrayList<>();
        for (Setting.Group g : Setting.Group.values()) {
            List<String> parts = new ArrayList<>();
            for (Setting s : g.settings()) { double v = p.get(s); if (v != s.vanilla) parts.add(label.apply(s) + " " + value.apply(s, v)); }
            if (!parts.isEmpty()) out.add(group.apply(g) + ": " + String.join(", ", parts));
        }
        if (out.isEmpty()) out.add(nothing);
        return out;
    }

    /** After a profile or world change: mobs of the affected worlds are brought up to date, threat follows. */
    void profilesChanged() {
        for (World w : Bukkit.getWorlds()) mobs.enqueue(w);
        for (Player p : Bukkit.getOnlinePlayers()) pushThreat(p);
        if (panels != null) panels.refreshAll();
    }

    /** Control's own reload of config.yml (which calls {@link #loadSettings()}); /difficulty reload uses it. */
    private Runnable configReload;

    public void configReload(Runnable reload) { this.configReload = reload; }

    void reloadAll() {
        if (configReload != null) configReload.run();
        else { host.reloadConfig(); loadSettings(); }
        reloadFiles();
    }

    private void reloadFiles() {
        if (store != null && store.readOnly()) store.load();
        attributesPaused = false;
        try { profiles.load(); } catch (IOException failure) { getLogger().log(Level.SEVERE, "Profiles could not be read", failure); }
        loadWorlds();
        profilesChanged();
    }

    // ---- commands

    @SuppressWarnings("deprecation")
    static OfflinePlayer resolve(String name) {
        if (name == null) return null;
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) return online;
        try { return Bukkit.getOfflinePlayer(UUID.fromString(name)); } catch (IllegalArgumentException notUuid) { }
        OfflinePlayer offline = Bukkit.getOfflinePlayer(name);
        return offline.hasPlayedBefore() ? offline : null;
    }

    private void registerCommands() {
        commandSwitches = switches == null ? Feature.Switches.without() : switches;
        boolean replace = getConfig().getBoolean(Feature.REPLACE_COMMAND.path, false);

        core.command().register(host, lang.bundle(), DifficultyCommands.spec(this, commandLabel));
        if (replace) core.command().register(host, lang.bundle(), DifficultyCommands.spec(this, "difficulty"));
    }

    String commandLabel() { return commandLabel; }

    /** Bare {@code /difficulty} and {@code /difficulty <word>}: menu, own profile, or the vanilla command. */
    void personalRoot(CommandSender sender, String args) {
        if (!(sender instanceof Player p)) { lang.send(sender, "console-hint", "label", commandLabel); return; }
        if (!p.hasPermission(USE)) { lang.send(sender, "no-permission"); return; }
        if (args == null || args.isBlank()) menu(p);
        else set(sender, args.trim().toLowerCase(Locale.ROOT), null);
    }

    void root(CommandSender sender, String args) {
        String text = args == null ? "" : args.trim();
        Player player = sender instanceof Player p ? p : null;
        RootAction action = rootAction(player != null, on(Feature.DIFFICULTY), sender.hasPermission(VANILLA_PERMISSION), text, id -> profiles.get(id) != null);
        String first = text.isEmpty() ? "" : text.split("\\s+")[0].toLowerCase(Locale.ROOT);
        switch (action) {
            case VANILLA -> vanilla(sender, text);
            case VANILLA_CONSOLE_HINT -> { vanilla(sender, text); lang.send(sender, "console-hint", "label", commandLabel); }
            case VANILLA_PLAYER_HINT -> { vanilla(sender, text); lang.send(sender, "vanilla-hint", "label", commandLabel, "profile", profiles.get(first) != null ? first : "PROFILE"); }
            case OFF -> lang.send(sender, "feature-off");
            case MENU -> menu(player);
            case CHOOSE -> {
                if (!player.hasPermission(USE)) { lang.send(sender, "no-permission"); return; }
                choose(player, player, player.getUniqueId(), profiles.get(first), false);
            }
            case UNKNOWN -> lang.send(sender, "unknown-profile", "profile", first, "profiles", String.join(", ", choosable(player)));
        }
    }

    enum RootAction { VANILLA, VANILLA_CONSOLE_HINT, VANILLA_PLAYER_HINT, OFF, MENU, CHOOSE, UNKNOWN }

    /**
     * What {@code /difficulty [args]} does. Console, command blocks and every other non-player sender always reach
     * vanilla (bare: plus one hint line). A player reaches vanilla with a vanilla difficulty name only when they have
     * the vanilla permission (or while the plugin is switched off); otherwise the word is a profile of their own.
     */
    static RootAction rootAction(boolean player, boolean pluginOn, boolean vanillaPermission, String args, java.util.function.Predicate<String> isProfile) {
        String text = args == null ? "" : args.trim();
        String[] parts = text.isEmpty() ? new String[0] : text.split("\\s+");
        if (!player) return parts.length == 0 ? RootAction.VANILLA_CONSOLE_HINT : RootAction.VANILLA;
        if (!pluginOn) return vanillaPermission ? RootAction.VANILLA : RootAction.OFF;
        if (parts.length == 0) return RootAction.MENU;
        String first = parts[0].toLowerCase(Locale.ROOT);
        if (VANILLA_NAMES.contains(first) && vanillaPermission) return RootAction.VANILLA_PLAYER_HINT;
        if (parts.length == 1 && isProfile.test(first)) return RootAction.CHOOSE;
        return RootAction.UNKNOWN;
    }

    List<String> choosable(Player p) { return commands().choosable(p); }

    void menu(Player p) {
        // Bare /difficulty has no permission of its own: without vystormdifficulty.use the chest fallback must not open either.
        if (!p.hasPermission(USE)) { lang.send(p, "no-permission"); return; }
        if (off(p, Feature.DIFFICULTY)) return;
        openMenu(p);
    }

    void admin(Player p) { openAdminPage(p, p.getWorld().getName()); }

    void set(CommandSender sender, String id, String playerName) { commands().set(sender, id, playerName); }
    void keep(CommandSender sender, Boolean state, String playerName) { commands().keep(sender, state, playerName); }

    void info(CommandSender sender, String playerName) { commands().info(sender, playerName); }
    String retentionText(CommandSender sender, Player online) { return commands().retentionText(sender, online); }
    Profile lowest() { return commands().lowest(); }
    void simulate(CommandSender sender, String id) { commands().simulate(sender, id); }

    static String fmt(double v) { return String.valueOf(Math.round(v * 100) / 100.0); }

    void worldCommand(CommandSender sender, String worldName, String action, String value) { commands().worldCommand(sender, worldName, action, value); }
    WorldSettings.World allowedProfile(WorldSettings.World now, String id, boolean allow) { return commands().allowedProfile(now, id, allow); }
    boolean saveWorld(CommandSender sender, String key, WorldSettings.World next) { return commands().saveWorld(sender, key, next); }

    String allowedText(CommandSender sender, WorldSettings.World w) { return commands().allowedText(sender, w); }
    void profileList(CommandSender sender) { commands().profileList(sender); }
    void profileShow(CommandSender sender, String id) { commands().profileShow(sender, id); }
    void confirmAllowed(Player p, String key, WorldSettings.World before, WorldSettings.World after, Runnable back) { commands().confirmAllowed(p, key, before, after, back); }
    void newProfile(Player p, String from, Runnable back) { commands().newProfile(p, from, back); }
    void requestDelete(CommandSender sender, String id, String confirmation, Runnable back) { commands().requestDelete(sender, id, confirmation, back); }
    void profileCreate(CommandSender sender, String id, String fromId) { commands().profileCreate(sender, id, fromId); }

    void profileSet(CommandSender sender, String id, String key, String value) { commands().profileSet(sender, id, key, value); }
    String setValue(Player by, Profile p, Setting s, double v) { return commands().setValue(by, p, s, v); }

    void cleanup(CommandSender sender) {
        // Folia: the mobs of all worlds cannot be read from one thread
        if (Vystorm.vystorm_core.schedule.TaskGroup.regionThreaded()) { lang.send(sender, "folia-off"); return; }
        attributesPaused = true;
        int n = mobs.cleanup(Bukkit.getWorlds());
        lang.send(sender, "cleanup", "count", n, "label", commandLabel);
    }

    public void reload(CommandSender sender) {
        reloadAll();
        lang.send(sender, "reloaded", "profiles", profiles.all().size());
        if (!profiles.broken().isEmpty()) lang.send(sender, "reload-errors", "files", String.join(", ", profiles.broken()));
        if (worldsBroken) lang.send(sender, "reload-errors", "files", "worlds.yml");
        if (store != null && store.readOnly()) lang.send(sender, "storage-unavailable");
    }

    DifficultyPanels panels() { return panels; }

    /** Opens the player's menu: the panel (screen) when Core can, else the chest menu. */
    void openHub(Player p) { core.gui().hub().open(p, null); }

    void openCharacter(Player p) {
        core.gui().openDirectory(p, 0, Vystorm.vystorm_core._uiMethods.menu.MenuCategory.CHARACTER.group());
    }

    void openMenu(Player p) {
        try { if (panels != null && panels.openPlayer(p)) return; }
        catch (RuntimeException | LinkageError failure) { getLogger().log(Level.WARNING, "The menu panel could not be opened; the chest menu is used", failure); }
        ChestMenus.player(this, p);
    }

    void openAdmin(Player p) {
        try { if (panels != null && panels.openAdmin(p)) return; }
        catch (RuntimeException | LinkageError failure) { getLogger().log(Level.WARNING, "The admin panel could not be opened; the chest menu is used", failure); }
        ChestMenus.admin(this, p);
    }

    /** Passes a command to vanilla {@code /minecraft:difficulty} with the same sender. */
    void vanilla(CommandSender sender, String args) {
        String line = "minecraft:difficulty" + (args == null || args.isBlank() ? "" : " " + args.trim());
        if (Vystorm.vystorm_core.schedule.TaskGroup.regionThreaded()) {
            // Folia: a player's command on his own thread, any other sender's as the console on the global thread
            var tasks = core.tasks().of(host, "difficulty");
            if (sender instanceof Player p) tasks.command(p, line); else tasks.console(line);
            return;
        }
        Bukkit.dispatchCommand(sender, line);
    }

    Set<Feature> offSwitches() { Feature.Switches s = switches; return s == null ? EnumSet.noneOf(Feature.class) : s.off(); }
}
