package at.esoren.vystormcontrol.difficulty;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.region.Region;
import Vystorm.vystorm_core.threat.ThreatTarget;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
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
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExhaustionEvent;
import org.bukkit.event.entity.EntityRegainHealthEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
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
    static final String USE = "vystormdifficulty.use", KEEP = "vystormdifficulty.keepinventory", ADMIN = "vystormdifficulty.admin",
            BYPASS = "vystormdifficulty.bypass-cooldown", VANILLA_PERMISSION = "minecraft.command.difficulty";
    /** The node that sees the players' choices in Control's World menu. */
    public static final String ADMIN_NODE = ADMIN;
    /** The standalone plugin this part replaces; while it is installed and enabled the part does not start. */
    public static final String STANDALONE = "VystormDifficulty";
    /** The section of Control's config.yml with the part's settings, also the prefix of its feature switches. */
    public static final String SECTION = "difficulty";
    static final Set<String> VANILLA_NAMES = Set.of("peaceful", "easy", "normal", "hard");

    private final JavaPlugin host;
    private final Logger log;
    private final File folder;
    private volatile boolean running, stopped;
    private API core;
    private PartLang lang;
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
    private String commandLabel = "vdifficulty";
    private DifficultyPanels panels;
    private NamespacedKey threatKey;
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
        profiles = new ProfileRegistry(getDataFolder().toPath().resolve("profiles"), files::write, getLogger());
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
            getLogger().severe("worlds.yml could not be read (" + YamlCheck.describe(broken.getMessage()) + "); it is not written until it is fixed. The previous settings remain active.");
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

    /** Stage ADJUST: every damage number of the plugin. */
    public void damage(EntityDamageEvent event) {
        if (!on(Feature.DIFFICULTY)) return;
        Entity victim = event.getEntity();
        if (victim instanceof Player player) {
            if (event instanceof EntityDamageByEntityEvent byEntity) {
                Entity from = source(byEntity.getDamager());
                if (from instanceof org.bukkit.entity.Mob) {
                    Resolver.Effective e = effective(player);
                    if (e.peaceful()) { event.setCancelled(true); return; }
                    if (relational(from) && on(Feature.MOB_DAMAGE)) event.setDamage(DamageMath.mobHitsPlayer(event.getDamage(), e.profile(), caps));
                }
                return;
            }
            if (!on(Feature.PLAYER_RULES)) return;
            Profile p = effective(player).profile();
            switch (event.getCause().name()) {
                case "FALL" -> event.setDamage(DamageMath.environment(event.getDamage(), p, Setting.FALL, caps));
                case "FIRE", "FIRE_TICK", "LAVA", "HOT_FLOOR", "CAMPFIRE" -> event.setDamage(DamageMath.environment(event.getDamage(), p, Setting.FIRE, caps));
                case "DROWNING" -> event.setDamage(DamageMath.environment(event.getDamage(), p, Setting.DROWNING, caps));
                case "STARVATION" -> {
                    double d = DamageMath.starvation(event.getDamage(), player.getHealth(), p);
                    if (d <= 0) event.setCancelled(true); else event.setDamage(d);
                }
                default -> { }
            }
            return;
        }
        if (event instanceof EntityDamageByEntityEvent byEntity && on(Feature.MOB_DAMAGE)
                && source(byEntity.getDamager()) instanceof Player player && relational(victim)) {
            event.setDamage(DamageMath.playerHitsMob(event.getDamage(), mobs.healthFactor((LivingEntity) victim), effective(player).profile(), caps));
        }
    }

    /** Stage OBSERVE: the combat lock and who hit which mob. */
    public void damaged(EntityDamageEvent event) {
        long now = System.currentTimeMillis();
        if (!(event instanceof EntityDamageByEntityEvent hit) || !(source(hit.getDamager()) instanceof LivingEntity)
                || !(event.getEntity() instanceof LivingEntity)) return;
        if (event.getEntity() instanceof Player victim) combat(victim, now);
        if (event instanceof EntityDamageByEntityEvent byEntity && source(byEntity.getDamager()) instanceof Player attacker) {
            combat(attacker, now);
            if (!(event.getEntity() instanceof Player) && relational(event.getEntity()))
                contributors.hit(event.getEntity().getUniqueId(), attacker.getUniqueId(), xpFactor(attacker), dealt(event), now);
        }
    }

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

    private void combat(Player p, long now) {
        PlayerState s = store.peek(p.getUniqueId());
        if (s != null) s.lastCombat = now;
        else store.get(p.getUniqueId()).lastCombat = now;
    }

    /** Stage ADJUST: natural regeneration from a full food bar. */
    public void regain(EntityRegainHealthEvent event) {
        if (!on(Feature.PLAYER_RULES) || !(event.getEntity() instanceof Player p)) return;
        if (event.getRegainReason() != EntityRegainHealthEvent.RegainReason.SATIATED) return;
        event.setAmount(DamageMath.regen(event.getAmount(), effective(p).profile()));
    }

    /** Stage ADJUST: hunger drain. */
    public void exhaustion(EntityExhaustionEvent event) {
        if (!on(Feature.PLAYER_RULES) || !(event.getEntity() instanceof Player p)) return;
        event.setExhaustion(DamageMath.exhaustion(event.getExhaustion(), effective(p).profile()));
    }

    /** Stage OBSERVE: a mob that really spawned gets its attributes one tick later. */
    public void spawned(CreatureSpawnEvent event) {
        LivingEntity e = event.getEntity();
        core.tasks().of(host, "difficulty").entityLater(e, 1, () -> { if (e.isValid()) mobs.apply(e, mobProfile(e.getWorld())); });
    }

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

    /** Stage ADJUST: what the player keeps, by profile and by the keep-inventory option. */
    public void death(PlayerDeathEvent event) {
        if (!on(Feature.DIFFICULTY)) return;
        if (event.getKeepInventory()) {
            Player player = event.getEntity();
            int kept = (int) java.util.Arrays.stream(player.getInventory().getContents()).filter(java.util.Objects::nonNull).count();
            recordDeath(player, kept, event.getDrops().size(), new DeathLoss.Rules(true, true, 100, event.getKeepLevel() ? 100 : 0));
            return;
        }
        Player p = event.getEntity();
        long now = System.currentTimeMillis();
        DeathLoss.Rules r = deathRules(p, now);
        if (r.keepsNothing()) { recordDeath(p, 0, event.getDrops().size(), r); return; }
        applyDeath(event, p, r, now);
    }

    DeathLoss.Rules deathRules(Player p, long now) {
        DeathLoss.Rules r = DeathLoss.Rules.NONE;
        if (on(Feature.DEATH_RULES)) r = DeathLoss.Rules.of(effective(p.getUniqueId(), p.getLocation(), true).profile());
        PlayerState s = store.peek(p.getUniqueId());
        WorldSettings.World ws = world(p.getWorld());
        if (s != null && keepAllowed(p) && Switching.keepsOnDeath(s, now)) r = r.or(ws.keepMode().rules(ws.keepPercent()));
        return r;
    }

    void applyDeath(PlayerDeathEvent event, Player p, DeathLoss.Rules r, long now) {
        PlayerInventory inv = p.getInventory();
        ItemStack[] contents = inv.getContents();
        List<ItemStack> drops = event.getDrops();
        boolean[] used = new boolean[drops.size()];
        int[] dropOf = new int[contents.length];
        List<DeathLoss.Slot> slots = new ArrayList<>();
        for (int i = 0; i < contents.length; i++) {
            ItemStack item = contents[i];
            dropOf[i] = -1;
            if (item == null || item.getType() == org.bukkit.Material.AIR || item.getAmount() <= 0) continue;
            int match = -1;
            for (int j = 0; j < drops.size() && match < 0; j++) if (!used[j] && drops.get(j) == item) match = j;
            for (int j = 0; j < drops.size() && match < 0; j++) if (!used[j] && item.equals(drops.get(j))) match = j;
            if (match >= 0) { used[match] = true; dropOf[i] = match; }
            slots.add(new DeathLoss.Slot(i, match >= 0));
        }
        int deaths = 0;
        try { deaths = p.getStatistic(org.bukkit.Statistic.DEATHS); } catch (RuntimeException | LinkageError ignored) { }
        DeathLoss.Plan plan = DeathLoss.plan(slots, r, DeathLoss.seed(p.getUniqueId(), deaths));
        if (plan.keepsAny()) {
            event.setKeepInventory(true);
            List<Integer> remove = new ArrayList<>();
            for (int slot : plan.kept()) if (dropOf[slot] >= 0) remove.add(dropOf[slot]);
            remove.sort(java.util.Comparator.reverseOrder());
            for (int index : remove) drops.remove(index);
            for (int slot : plan.lost()) inv.setItem(slot, null);
        }
        if (r.xpPercent() >= 100) { event.setKeepLevel(true); event.setDroppedExp(0); }
        else if (r.xpPercent() > 0) {
            int total;
            try { total = core.compat().platform().calculateTotalExperiencePoints(p); } catch (RuntimeException | LinkageError e) { total = p.getTotalExperience(); }
            int kept = XpMath.kept(total, r.xpPercent());
            int level = XpMath.level(kept);
            event.setKeepLevel(false);
            event.setNewLevel(level);
            event.setNewExp(kept - XpMath.pointsForLevel(level));
            event.setNewTotalExp(kept);
            event.setDroppedExp((int) Math.round(event.getDroppedExp() * (100 - r.xpPercent()) / 100.0));
        }
        recordDeath(p, plan.kept().size(), (int) slots.stream().filter(slot -> slot.candidate() && plan.lost().contains(slot.index())).count(), r);
    }

    /** What the last death handled (for /difficulty info and the server proof). */
    record DeathReport(UUID player, int kept, int lost, DeathLoss.Rules rules) {}
    void recordDeath(Player player, int kept, int lost, DeathLoss.Rules rules) {
        store.get(player.getUniqueId()).lastDeath = new DeathReport(player.getUniqueId(), kept, lost, rules);
    }

    /**
     * Stage ADJUST: XP of a killed mob with the lowest factor of its contributors. With
     * {@code rewards.scale-with-player-damage} a bonus counts only by the share of the mob's max health the players took
     * off. The fraction an orb cannot pay is carried to the killer's next kill (or to the contributor whose factor
     * decided, when no counting player made the last hit).
     */
    public void mobDeath(EntityDeathEvent event) {
        if (event instanceof PlayerDeathEvent || event.getEntity() instanceof Player) return;
        LivingEntity mob = event.getEntity();
        long now = System.currentTimeMillis();
        UUID id = mob.getUniqueId();
        List<Double> factors = contributors.factors(id, now);
        double playerDamage = contributors.playerDamage(id, now);
        Player killer = mob.getKiller();
        UUID payee = killer != null && contributors.counts(id, killer.getUniqueId(), now) ? killer.getUniqueId() : contributors.lowest(id, now);
        contributors.forget(id);
        if (!on(Feature.DIFFICULTY) || !on(Feature.REWARDS) || !relational(mob)) return;
        boolean spawner;
        try { spawner = core.compat().gameplay().fromMobSpawner(mob); } catch (RuntimeException | LinkageError e) { spawner = false; }
        double factor = Contributors.reward(factors, spawner ? 1.0 : caps.xp());
        if (scaleWithPlayerDamage) factor = Contributors.scaled(factor, Contributors.share(playerDamage, maxHealth(mob)));
        int original = event.getDroppedExp();
        int paid = xpCarry.pay(payee, original, factor, caps);
        event.setDroppedExp(paid);
        if (payee != null) recordKill(payee, original, paid, factors, factor);
    }

    record KillReport(int base, int paid, List<Double> factors, double effective) {}

    void recordKill(UUID player, int base, int paid, List<Double> factors, double effective) {
        store.get(player).lastKill = new KillReport(base, paid, List.copyOf(factors), effective);
    }

    // ---- threat

    void mute(Player player) {
        if (store.readOnly()) { lang.send(player, "storage-unavailable"); return; }
        PlayerState state = store.get(player.getUniqueId());
        state.muted = !state.muted;
        store.changed();
        lang.send(player, "notices", "value", lang.plain(player, state.muted ? "no" : "yes"));
    }

    void observeRules(Player player) {
        if (!on(Feature.DIFFICULTY)) return;
        PlayerState state = store.get(player.getUniqueId());
        Location here = player.getLocation();
        Location last = state.lastArea;
        if (last != null && last.getWorld() == here.getWorld() && last.getBlockX() == here.getBlockX()
                && last.getBlockY() == here.getBlockY() && last.getBlockZ() == here.getBlockZ()) return;
        state.lastArea = here;
        var effective = effective(player);
        var death = deathRules(player, System.currentTimeMillis());
        String rules = effective.profile().changed() + "/" + effective.peaceful() + "/" + death + "/"
                + core.compat().gameRules().value(here.getWorld(), "keep_inventory").orElse(false);
        if (state.lastRules != null && !rules.equals(state.lastRules) && !state.muted) {
            lang.send(player, "menu.now", "profile", name(player, effective.profile()), "source", lang.plain(player, "source." + effective.source().id()));
            if (effective.peaceful()) lang.send(player, "peaceful-attacks");
        }
        state.lastRules = rules;
    }

    void pushThreat(Player p) {
        if (core == null || threatKey == null) return;
        try {
            var threat = core.runtime().threat().get();
            ThreatTarget target = ThreatTarget.player(p.getUniqueId());
            double m = on(Feature.THREAT) && on(Feature.DIFFICULTY) ? effective(p).profile().get(Setting.THREAT) : 1;
            if (m == 1) threat.removeModifier(host, target, threatKey);
            else threat.setMultiplier(host, target, threatKey, m, null);
        } catch (RuntimeException | LinkageError failure) { getLogger().fine("Threat not passed on: " + failure); }
    }

    // ---- changes from commands and menus

    /** The language key and wait time of a decision that refused a change. */
    static String refusalKey(Switching.Decision d) { return d.outcome() == Switching.Outcome.COMBAT ? "refused-combat" : "refused-cooldown"; }

    static String waitText(Switching.Decision d) { return Durations.format(Math.max(1, (d.waitMillis() + 999) / 1000)); }

    void refuse(CommandSender to, Switching.Decision d) { lang.send(to, refusalKey(d), "time", waitText(d)); }

    /**
     * A player's own choice (or an admin's for them with {@code force}). True when it was applied (or already set);
     * every outcome is told to {@code by}.
     */
    boolean followWorld(Player player) {
        if (!on(Feature.DIFFICULTY)) { off(player, Feature.DIFFICULTY); return false; }
        if (!player.hasPermission(USE)) { lang.send(player, "no-permission"); return false; }
        return choose(player, player, player.getUniqueId(), profiles.orVanilla(world(player.getWorld()).baseProfile()), false, true);
    }

    boolean choose(CommandSender by, Player target, UUID id, Profile to, boolean force) {
        return choose(by, target, id, to, force, false);
    }

    private boolean choose(CommandSender by, Player target, UUID id, Profile to, boolean force, boolean follow) {
        if (!on(Feature.PLAYER_CHOICE) && !force) { off(by, Feature.PLAYER_CHOICE); return false; }
        if (store.readOnly()) { lang.send(by, "storage-unavailable"); return false; }
        World w = target == null ? null : target.getWorld();
        if (!force && !follow && !Resolver.allowed(world(w).allowed(), to.id)) { lang.send(by, "not-allowed-here", "profile", name(by, to)); return false; }
        PlayerState s = store.get(id);
        Profile from = target != null ? current(target) : profiles.get(s.choice);
        long now = System.currentTimeMillis();
        boolean bypass = force || target != null && target.hasPermission(BYPASS);
        Switching.Decision d = Switching.profile(s, from, to, now, rules, bypass);
        if (d.outcome() == Switching.Outcome.SAME && follow) {
            s.choice = null;
            store.changed();
            lang.send(by, "follow", "profile", name(by, to));
            return true;
        }
        if (d.outcome() == Switching.Outcome.SAME) { lang.send(by, "already", "profile", name(by, to)); return true; }
        if (!d.allowed()) { refuse(by, d); return false; }
        Switching.applyProfile(s, from, to, follow ? null : to.id, now, rules);
        if (force) { s.previousChoice = null; s.deathRulesUntil = 0; } // an admin's change applies to deaths at once
        store.changed();
        if (target != null) pushThreat(target);
        lang.send(by, follow ? "follow" : "chosen", "profile", name(by, to));
        if (Switching.deathDelayed(s, now)) lang.send(by, "death-delay", "time", Durations.format(rules.deathDelayMillis() / 1000));
        if (target != null && by != target) lang.send(target, "chosen-by-admin", "profile", name(target, to));
        if (panels != null && target != null) panels.refresh(target);
        return true;
    }

    boolean keepInventory(CommandSender by, Player target, UUID id, boolean wanted, boolean force) {
        if (!on(Feature.KEEP_INVENTORY)) { off(by, Feature.KEEP_INVENTORY); return false; }
        if (store.readOnly()) { lang.send(by, "storage-unavailable"); return false; }
        if (!force && target != null && !keepAllowed(target)) { lang.send(by, "keep-not-allowed"); return false; }
        PlayerState s = store.get(id);
        long now = System.currentTimeMillis();
        Switching.Decision d = Switching.keepInventory(s, wanted, now, rules, force || target != null && target.hasPermission(BYPASS));
        if (d.outcome() == Switching.Outcome.SAME) { lang.send(by, wanted ? "keep-already-on" : "keep-already-off"); return true; }
        if (!d.allowed()) { refuse(by, d); return false; }
        Switching.applyKeepInventory(s, wanted, now, rules);
        s.keepNotice = force && target == null;
        if (force && target != null && target != by) {
            lang.send(target, wanted ? "keep-on" : "keep-off", "cap", fmt(keepXpCap));
            target.sendMessage(retentionText(target, target));
            if (wanted && s.keepFrom > now) lang.send(target, "keep-delay", "time", Durations.format((s.keepFrom - now + 999) / 1000));
        }
        store.changed();
        lang.send(by, wanted ? "keep-on" : "keep-off", "cap", ProfileFiles.format(Setting.XP, keepXpCap));
        if (wanted && s.keepFrom > now) lang.send(by, "keep-delay", "time", Durations.format((s.keepFrom - now) / 1000));
        if (panels != null && target != null) panels.refresh(target);
        return true;
    }

    /** The name of a profile in the viewer's language. */
    String name(CommandSender viewer, Profile p) {
        if (p.name != null) return p.name;
        String key = "profiles." + p.id + ".name";
        return lang != null && lang.has(key) ? lang.plain(viewer, key) : p.id;
    }

    /** One line per value the profile changes, in the viewer's language; one line "changes nothing" for none. */
    List<String> summary(CommandSender viewer, Profile p) {
        List<String> out = new ArrayList<>();
        Profile base = viewer instanceof Player player ? mobProfile(player.getWorld()) : null;
        for (Setting s : Setting.values()) {
            if (worldAttribute(s) && viewer instanceof Player) {
                out.add(lang.plain(viewer, "world-attribute", "setting", lang.plain(viewer, s.label()), "value", value(viewer, s, base == null ? s.vanilla : base.get(s))));
                continue;
            }
            double v = p.get(s);
            if (v == s.vanilla) continue;
            out.add(lang.plain(viewer, "summary-line", "setting", lang.plain(viewer, s.label()), "value", value(viewer, s, v)));
        }
        if (p.get(Setting.XP) != 1) out.add(lang.plain(viewer, Setting.XP.description()));
        if (out.isEmpty()) out.add(lang.plain(viewer, "summary-vanilla"));
        return out;
    }

    private static boolean worldAttribute(Setting s) {
        return s == Setting.MOB_SPEED || s == Setting.MOB_FOLLOW_RANGE || s == Setting.MOB_KNOCKBACK_BONUS;
    }

    private String value(CommandSender viewer, Setting s, double v) {
        return s.flag ? lang.plain(viewer, v >= 0.5 ? "yes" : "no") : valueText(s, v);
    }

    static String valueText(Setting s, double v) {
        return s == Setting.KEEP_PERCENT || s == Setting.XP_KEEP_PERCENT ? ProfileFiles.format(s, v) + " %"
                : s == Setting.STARVATION_FLOOR ? ProfileFiles.format(s, v) : s == Setting.MOB_KNOCKBACK_BONUS ? "+" + ProfileFiles.format(s, v) : "x" + ProfileFiles.format(s, v);
    }

    /** The same as one line per group (at most four lines; screens show at most eight tooltip lines). */
    List<String> tooltip(CommandSender viewer, Profile p) {
        if (viewer instanceof Player player) {
            Profile base = mobProfile(player.getWorld());
            for (Setting setting : Setting.values()) if (worldAttribute(setting)) p = p.with(setting, base == null ? setting.vanilla : base.get(setting));
        }
        List<String> lines = grouped(p, g -> lang.plain(viewer, "groups." + g.id()), s -> worldAttribute(s) ? lang.plain(viewer, "world-attribute", "setting", lang.plain(viewer, s.label()), "value", "") : lang.plain(viewer, s.label()), (s, v) -> value(viewer, s, v), lang.plain(viewer, "summary-vanilla"));
        if (p.get(Setting.XP) != 1) lines.add(lang.plain(viewer, Setting.XP.description()));
        return lines;
    }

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

    /** The ids a player may choose in their world. */
    List<String> choosable(Player p) {
        Set<String> allowed = world(p.getWorld()).allowed();
        List<String> out = new ArrayList<>();
        for (Profile profile : profiles.all()) if (Resolver.allowed(allowed, profile.id)) out.add(profile.id);
        return out;
    }

    void menu(Player p) {
        // Bare /difficulty has no permission of its own: without vystormdifficulty.use the chest fallback must not open either.
        if (!p.hasPermission(USE)) { lang.send(p, "no-permission"); return; }
        if (off(p, Feature.DIFFICULTY)) return;
        openMenu(p);
    }

    void admin(Player p) { openAdminPage(p, p.getWorld().getName()); }

    void set(CommandSender sender, String id, String playerName) {
        if (off(sender, Feature.DIFFICULTY)) return;
        Profile profile = profiles.get(id);
        if (profile == null) { lang.send(sender, "unknown-profile", "profile", id, "profiles", String.join(", ", profiles.ids())); return; }
        if (playerName == null || playerName.isBlank()) {
            if (!(sender instanceof Player p)) { lang.send(sender, "player-needed"); return; }
            choose(p, p, p.getUniqueId(), profile, false);
            return;
        }
        if (!sender.hasPermission(ADMIN)) { lang.send(sender, "no-permission"); return; }
        OfflinePlayer target = resolve(playerName);
        if (target == null) { lang.send(sender, "unknown-player", "player", playerName); return; }
        PlayerState prior = store.peek(target.getUniqueId());
        String before = prior == null || prior.choice == null ? "-" : prior.choice;
        auditChange(sender, target, "profile", before, profile.id, () -> choose(sender, target.getPlayer(), target.getUniqueId(), profile, true));
    }

    void keep(CommandSender sender, Boolean state, String playerName) {
        if (off(sender, Feature.DIFFICULTY)) return;
        boolean wanted = state != null && state;
        if (playerName == null || playerName.isBlank()) {
            if (!(sender instanceof Player p)) { lang.send(sender, "player-needed"); return; }
            keepInventory(p, p, p.getUniqueId(), wanted, false);
            return;
        }
        if (!sender.hasPermission(ADMIN)) { lang.send(sender, "no-permission"); return; }
        OfflinePlayer target = resolve(playerName);
        if (target == null) { lang.send(sender, "unknown-player", "player", playerName); return; }
        PlayerState prior = store.peek(target.getUniqueId());
        String before = Boolean.toString(prior != null && prior.keepInventory);
        auditChange(sender, target, "keepinventory", before, Boolean.toString(wanted), () -> keepInventory(sender, target.getPlayer(), target.getUniqueId(), wanted, true));
    }

    private void auditChange(CommandSender actor, OfflinePlayer target, String action, String before, String after,
                             java.util.function.BooleanSupplier change) {
        String name = target.getName() == null ? target.getUniqueId().toString() : target.getName() + " (" + target.getUniqueId() + ")";
        var preview = Vystorm.vystorm_core.actions.ActionPreview.builder("difficulty." + action).target(name)
                .text(action + " " + name).change(before, after).permission(ADMIN).build();
        core.admin().actions().run(host, actor, preview, false, () -> change.getAsBoolean()
                ? Vystorm.vystorm_core.actions.ActionResult.ok("", before, after)
                : Vystorm.vystorm_core.actions.ActionResult.failed(lang.plain(actor, "menu.refused")));
    }

    void info(CommandSender sender, String playerName) {
        OfflinePlayer target;
        if (playerName == null || playerName.isBlank()) {
            if (!(sender instanceof Player p)) { lang.send(sender, "player-needed"); return; }
            target = p;
        } else {
            if (!sender.hasPermission(ADMIN)) { lang.send(sender, "no-permission"); return; }
            target = resolve(playerName);
            if (target == null) { lang.send(sender, "unknown-player", "player", playerName); return; }
        }
        PlayerState s = store.peek(target.getUniqueId());
        long now = System.currentTimeMillis();
        Player online = target.getPlayer();
        String name = target.getName() == null ? target.getUniqueId().toString() : target.getName();
        String choice = s == null || s.choice == null ? lang.plain(sender, "none") : s.choice;
        String keep = lang.plain(sender, (online != null ? keepOn(online) : s != null && s.keepInventory) ? "yes" : "no");
        if (online != null) {
            Resolver.Effective e = effective(online);
            lang.send(sender, "info", "player", name, "profile", name(sender, e.profile()), "id", e.profile().id,
                    "source", lang.plain(sender, "source." + e.source().id()), "choice", choice, "keep", keep,
                    "world", online.getWorld().getName(), "base", world(online.getWorld()).baseProfile());
            sender.sendMessage(retentionText(sender, online));
        } else lang.send(sender, "info-offline", "player", name, "choice", choice, "keep", keep);
        if (s != null) {
            if (s.lastKill != null) lang.send(sender, "kill-report", "base", s.lastKill.base(), "xp", s.lastKill.paid(),
                    "factors", s.lastKill.factors(), "effective", fmt(s.lastKill.effective()));
            if (s.lastDeath != null) {
                DeathReport report = s.lastDeath;
                lang.send(sender, "last-death", "kept", report.kept(), "lost", report.lost(), "xp", report.rules().xpPercent(),
                        "percent", report.rules().percent(), "hotbar", lang.plain(sender, report.rules().hotbar() ? "yes" : "no"),
                        "armour", lang.plain(sender, report.rules().armour() ? "yes" : "no"));
            }
            if (s.keepInventory && s.keepFrom > now) lang.send(sender, "keep-delay", "time", Durations.format((s.keepFrom - now + 999) / 1000));
            Profile from = online != null ? current(online) : profiles.get(s.choice);
            Switching.Decision d = Switching.profile(s, from == null ? Profile.vanilla() : from, lowest(), now, rules, false);
            if (!d.allowed() && d.outcome() != Switching.Outcome.SAME) lang.send(sender, "info-wait", "time", waitText(d));
            if (Switching.deathDelayed(s, now)) lang.send(sender, "info-death-delay", "profile", s.previousChoice, "time", Durations.format((s.deathRulesUntil - now) / 1000));
        }
    }

    String retentionText(CommandSender sender, Player online) {
        boolean vanillaKeep = Boolean.TRUE.equals(core.compat().gameRules().value(online.getWorld(), "keep_inventory").orElse(false));
        DeathLoss.Rules rule = vanillaKeep ? DeathLoss.Rules.ALL : deathRules(online, System.currentTimeMillis());
        return lang.plain(sender, "retention", "world", lang.plain(sender, vanillaKeep ? "yes" : "no"),
                "hotbar", lang.plain(sender, rule.hotbar() ? "yes" : "no"), "armour", lang.plain(sender, rule.armour() ? "yes" : "no"),
                "percent", rule.percent(), "xp", rule.xpPercent());
    }

    /** The easiest profile (lowest level), for "when may I go easier". */
    Profile lowest() {
        Profile low = null;
        for (Profile p : profiles.all()) if (low == null || p.level < low.level) low = p;
        return low == null ? Profile.vanilla() : low;
    }

    /** What a profile does to a zombie and a player, with the numbers the events use. */
    void simulate(CommandSender sender, String id) {
        Profile p = profiles.get(id);
        if (p == null) { lang.send(sender, "unknown-profile", "profile", id, "profiles", String.join(", ", profiles.ids())); return; }
        World w = sender instanceof Player pl ? pl.getWorld() : Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().get(0);
        Profile base = profiles.orVanilla(world(w).baseProfile());
        double worldHealth = Caps.within(base.get(Setting.MOB_HEALTH), caps.mobHealth());
        double real = 20 * worldHealth;
        lang.send(sender, "simulate-head", "profile", name(sender, p), "world", w == null ? "-" : w.getName(), "base", base.id);
        lang.send(sender, "simulate-mob", "real", fmt(real), "health", fmt(DamageMath.effectiveHealth(real, worldHealth, p, caps)),
                "hit", fmt(DamageMath.mobHitsPlayer(3, p, caps)), "sword", fmt(DamageMath.playerHitsMob(6, worldHealth, p, caps)));
        lang.send(sender, "simulate-player", "fall", fmt(DamageMath.environment(10, p, Setting.FALL, caps)),
                "fire", fmt(DamageMath.environment(1, p, Setting.FIRE, caps)), "hunger", fmt(DamageMath.exhaustion(1f, p)),
                "regen", fmt(DamageMath.regen(1, p)), "floor", fmt(p.get(Setting.STARVATION_FLOOR)));
        DeathLoss.Rules r = DeathLoss.Rules.of(p);
        lang.send(sender, "simulate-death", "hotbar", lang.plain(sender, r.hotbar() ? "yes" : "no"), "armour", lang.plain(sender, r.armour() ? "yes" : "no"),
                "percent", r.percent(), "xp", r.xpPercent(), "reward", fmt(10 * Caps.upTo(p.get(Setting.XP), caps.xp())), "keepcap", fmt(10 * Caps.upTo(Math.min(p.get(Setting.XP), keepXpCap), caps.xp())));
    }

    static String fmt(double v) { return String.valueOf(Math.round(v * 100) / 100.0); }

    void worldCommand(CommandSender sender, String worldName, String action, String value) {
        String key = worldName.equalsIgnoreCase(WorldSettings.DEFAULT) ? WorldSettings.DEFAULT : worldName;
        if (!key.equals(WorldSettings.DEFAULT) && Bukkit.getWorld(worldName) == null && !worlds.explicit().containsKey(worldName.toLowerCase(Locale.ROOT))) {
            lang.send(sender, "unknown-world", "world", worldName); return;
        }
        WorldSettings.World w = key.equals(WorldSettings.DEFAULT) ? worlds.fallback() : worlds.of(worldName);
        String a = action == null ? "info" : action.toLowerCase(Locale.ROOT);
        String v = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        WorldSettings.World next;
        switch (a) {
            case "info" -> { worldInfo(sender, key, w); return; }
            case "base" -> {
                if (profiles.get(v) == null) { lang.send(sender, "unknown-profile", "profile", v, "profiles", String.join(", ", profiles.ids())); return; }
                next = w.withBase(v);
            }
            case "allow", "deny" -> {
                if (v.equals("all")) next = w.withAllowed(a.equals("allow") ? WorldSettings.ALL : Set.of());
                else if (profiles.get(v) == null) { lang.send(sender, "unknown-profile", "profile", v, "profiles", String.join(", ", profiles.ids())); return; }
                else next = allowedProfile(w, v, a.equals("allow"));
            }
            case "keepinventory" -> {
                String[] parts = v.isEmpty() ? new String[0] : v.split("\\s+");
                if (parts.length == 0 || !Set.of("on", "off", "true", "false").contains(parts[0])) { lang.send(sender, "world-keep-usage", "label", commandLabel); return; }
                boolean choice = parts[0].equals("on") || parts[0].equals("true");
                DeathLoss.KeepMode mode = parts.length > 1 ? DeathLoss.KeepMode.parse(parts[1]) : w.keepMode();
                int percent = w.keepPercent();
                if (parts.length > 2) try { percent = Integer.parseInt(parts[2]); } catch (NumberFormatException bad) { lang.send(sender, "world-keep-usage", "label", commandLabel); return; }
                if (parts.length > 3 || (parts.length > 1 && mode == DeathLoss.KeepMode.FULL && !"full".equals(parts[1])) || percent < 0 || percent > 100) {
                    lang.send(sender, "world-keep-usage", "label", commandLabel); return;
                }
                next = w.withKeep(choice, mode, percent);
            }
            default -> { lang.send(sender, "world-usage", "label", commandLabel); return; }
        }
        if (a.equals("allow") || a.equals("deny")) {
            if (sender instanceof Player p) {
                confirmAllowed(p, key, w, next, () -> {});
                return;
            }
            worldInfo(sender, key, next);
            saveWorld(sender, key, next);
        } else if (saveWorld(sender, key, next)) worldInfo(sender, key, next);
    }

    WorldSettings.World allowedProfile(WorldSettings.World now, String id, boolean allow) {
        Set<String> ids = new LinkedHashSet<>(now.allowed().equals(WorldSettings.ALL) ? profiles.ids() : now.allowed());
        if (allow) ids.add(id); else ids.remove(id);
        return now.withAllowed(ids.containsAll(profiles.ids()) ? WorldSettings.ALL : ids);
    }

    boolean saveWorld(CommandSender sender, String key, WorldSettings.World next) {
        if (!sender.hasPermission(ADMIN)) { lang.send(sender, "no-permission"); return false; }
        WorldSettings previous = worlds;
        worlds = worlds.copy();
        worlds.put(key, next);
        if (!saveWorlds()) {
            worlds = previous;
            lang.send(sender, "save-failed");
            return false;
        }
        profilesChanged();
        return true;
    }

    private void worldInfo(CommandSender sender, String key, WorldSettings.World w) {
        lang.send(sender, "world-info", "world", key, "base", w.baseProfile(),
                "allowed", allowedText(sender, w),
                "keep", lang.plain(sender, w.keepChoice() ? "yes" : "no"), "mode", w.keepMode().id(), "percent", w.keepPercent());
    }

    String allowedText(CommandSender sender, WorldSettings.World w) {
        if (w.allowed().equals(WorldSettings.ALL)) return lang.plain(sender, "all");
        return w.allowed().isEmpty() ? lang.plain(sender, "none") : String.join(", ", new java.util.TreeSet<>(w.allowed()));
    }

    void profileList(CommandSender sender) {
        for (Profile p : profiles.all()) lang.send(sender, "profile-line", "id", p.id, "name", name(sender, p), "level", p.level, "changes", p.changed().size());
        for (String b : profiles.broken()) lang.send(sender, "profile-broken", "id", b);
    }

    void profileShow(CommandSender sender, String id) {
        Profile p = profiles.get(id);
        if (p == null) { lang.send(sender, "unknown-profile", "profile", id, "profiles", String.join(", ", profiles.ids())); return; }
        lang.send(sender, "profile-head", "id", p.id, "name", name(sender, p), "level", p.level);
        for (String line : summary(sender, p)) lang.send(sender, "plain-line", "text", line);
    }

    void confirmAllowed(Player p, String key, WorldSettings.World before, WorldSettings.World after, Runnable back) {
        core.dialogs().confirm(host, p, lang.ref("admin.title"), lang.plain(p, "allowed-review", "world", key, "choices", allowedText(p, after)), () -> {
            if (settings(key).equals(before)) {
                if (saveWorld(p, key, after)) worldInfo(p, key, after);
            }
            else lang.send(p, "changed-review");
            back.run();
        }, back, Player::isOnline);
    }

    void newProfile(Player p, String from, Runnable back) {
        core.dialogs().prompt(host, p, lang.ref(from == null ? "create" : "copy"), lang.ref("profile-id"), "", value -> {
            if (value != null) profileCreate(p, value.trim(), from);
            back.run();
        }, back, Player::isOnline);
    }

    void requestDelete(CommandSender sender, String id, String confirmation, Runnable back) {
        if (!sender.hasPermission(ADMIN)) { lang.send(sender, "no-permission"); return; }
        Profile profile = profiles.get(id);
        if (profile == null) { lang.send(sender, "unknown-profile", "profile", id, "profiles", String.join(", ", profiles.ids())); return; }
        if (Profile.VANILLA.equals(profile.id)) { lang.send(sender, "profile-vanilla"); return; }
        if (sender instanceof Player p) {
            core().dialogs().confirm(host, p, lang.ref("delete"), lang.plain(p, "delete-review", "id", profile.id), () -> {
                if (profiles.get(profile.id) == profile) profileDelete(sender, profile.id); else lang.send(sender, "changed-review");
                back.run();
            }, back, Player::isOnline);
        } else if (profile.id.equals(confirmation)) profileDelete(sender, profile.id);
        else lang.send(sender, "delete-command", "id", profile.id);
    }

    void profileCreate(CommandSender sender, String id, String fromId) {
        if (!sender.hasPermission(ADMIN)) { lang.send(sender, "no-permission"); return; }
        String newId = id.toLowerCase(Locale.ROOT);
        if (!Profile.validId(newId)) { lang.send(sender, "bad-id", "id", id); return; }
        if (profiles.get(newId) != null) { lang.send(sender, "profile-exists", "id", newId); return; }
        Profile from = fromId == null ? Profile.vanilla() : profiles.get(fromId);
        if (from == null) { lang.send(sender, "unknown-profile", "profile", fromId, "profiles", String.join(", ", profiles.ids())); return; }
        try {
            profiles.save(from.withId(newId, null).withMeta(null, from.order + 1, from.level, from.icon));
            lang.send(sender, "profile-created", "id", newId, "from", from.id);
            profilesChanged();
        } catch (IOException failure) { lang.send(sender, "save-failed"); getLogger().warning("Cannot save profile " + newId + ": " + failure.getMessage()); }
    }

    private void profileDelete(CommandSender sender, String id) {
        if (!sender.hasPermission(ADMIN)) { lang.send(sender, "no-permission"); return; }
        if (Profile.VANILLA.equals(id)) { lang.send(sender, "profile-vanilla"); return; }
        try {
            if (!profiles.delete(id)) { lang.send(sender, "unknown-profile", "profile", id, "profiles", String.join(", ", profiles.ids())); return; }
            lang.send(sender, "profile-deleted", "id", id);
            profilesChanged();
        } catch (IOException failure) { lang.send(sender, "save-failed"); getLogger().warning("Cannot delete profile " + id + ": " + failure.getMessage()); }
    }

    void profileSet(CommandSender sender, String id, String key, String value) {
        Profile p = profiles.get(id);
        if (p == null) { lang.send(sender, "unknown-profile", "profile", id, "profiles", String.join(", ", profiles.ids())); return; }
        Setting s = Setting.byKey(key);
        String meta = key.toLowerCase(Locale.ROOT);
        try {
            if (s == null && Set.of("name", "order", "level", "icon").contains(meta)) {
                Profile next = switch (meta) {
                    case "name" -> p.withMeta(value.equals("-") ? null : value.replace('_', ' '), p.order, p.level, p.icon);
                    case "order" -> p.withMeta(p.name, Integer.parseInt(value), p.level, p.icon);
                    case "level" -> p.withMeta(p.name, p.order, Integer.parseInt(value), p.icon);
                    default -> p.withMeta(p.name, p.order, p.level, value);
                };
                profiles.save(next);
                lang.send(sender, "profile-set", "id", id, "key", meta, "value", value);
                profilesChanged();
                return;
            }
            if (s == null) { lang.send(sender, "unknown-setting", "key", key); return; }
            double v = s.flag ? ProfileFiles.flag(value) : Double.parseDouble(value);
            Profile next = p.with(s, v);
            profiles.save(next);
            lang.send(sender, "profile-set", "id", id, "key", s.key, "value", ProfileFiles.format(s, next.get(s)));
            profilesChanged();
        } catch (NumberFormatException bad) { lang.send(sender, "bad-number", "value", value); }
        catch (IOException failure) { lang.send(sender, "save-failed"); getLogger().warning("Cannot save profile " + id + ": " + failure.getMessage()); }
    }

    /** Sets one value of a profile from a menu; null on success, else the error text. */
    String setValue(Player by, Profile p, Setting s, double v) {
        try { profiles.save(p.with(s, v)); profilesChanged(); return null; }
        catch (IOException failure) { getLogger().warning("Cannot save profile " + p.id + ": " + failure.getMessage()); return lang.plain(by, "save-failed"); }
    }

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
