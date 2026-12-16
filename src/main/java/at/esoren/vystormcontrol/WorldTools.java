package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.actions.ActionPreview;
import Vystorm.vystorm_core.actions.ActionResult;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import org.bukkit.Bukkit;
import org.bukkit.Keyed;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Tameable;

/**
 * The action layer of the World pages Locate (with Place) and Entities, 0.5.0. Every run goes through Core's action
 * runner like the other World actions (permissions checked again, log line, staff note, Recent).
 *
 * <p>Locate uses Bukkit's {@code World.locateNearestStructure} and {@code locateNearestBiome}. Both must run on the
 * server thread (Bukkit has no asynchronous search), so a search is bounded the way vanilla's {@code /locate} is (100
 * chunks for structures, 6,400 blocks for biomes) and the time it took is shown. Place runs vanilla's {@code /place
 * structure} through Core's vanilla dispatch (no API places a structure with its jigsaw pieces). Entities counts and
 * removes loaded entities by type; players are never touched, named, tamed, leashed and ridden mobs and the ender dragon
 * only when the admin asks for them too. Server thread.
 */
final class WorldTools {
    static final String LOCATE = "locate.find", LOCATE_TP = "locate.teleport", PLACE = "place.structure", ENTITIES = "entities.remove";
    static final List<String> PLACE_NODES = List.of("vystormcontrol.world.place", "minecraft.command.place");
    /** Vanilla's /locate radius: 100 chunks for structures, 6,400 blocks for biomes. */
    static final int STRUCTURE_CHUNKS = 100, BIOME_BLOCKS = 6_400;
    static final List<Integer> RADII = List.of(16, 32, 64, 128, 0);
    static final int MAX_RADIUS = 256;

    /** Where a search found something. */
    record Found(double x, double y, double z) {}

    /** The searches (a seam: tests and server checks without a world generator put a stand-in here). */
    interface Locator {
        Found structure(World w, Location from, String id, int chunks);
        Found biome(World w, Location from, String id, int blocks);
    }

    /** Bukkit's searches. Structures and biomes are looked up by key and only touched as {@link Keyed}. */
    static final Locator BUKKIT = new Locator() {
        @Override public Found structure(World w, Location from, String id, int chunks) {
            NamespacedKey key = NamespacedKey.fromString(id);
            Object s = key == null ? null : Registry.STRUCTURE.get(key);
            if (s == null) return null;
            var r = w.locateNearestStructure(from, (org.bukkit.generator.structure.Structure) s, chunks, false);
            return r == null ? null : new Found(r.getLocation().getX(), r.getLocation().getY(), r.getLocation().getZ());
        }

        @Override public Found biome(World w, Location from, String id, int blocks) {
            NamespacedKey key = NamespacedKey.fromString(id);
            Object b = key == null ? null : Registry.BIOME.get(key);
            if (b == null) return null;
            var r = w.locateNearestBiome(from, blocks, (org.bukkit.block.Biome) b);
            return r == null ? null : new Found(r.getLocation().getX(), r.getLocation().getY(), r.getLocation().getZ());
        }
    };

    static volatile Locator locator = BUKKIT;

    /** The structure ids of the server (a seam for tests). */
    static volatile Supplier<List<String>> structures = () -> keys(Registry.STRUCTURE);
    /** The biome ids of the server when Core has no registry lists (a seam for tests). */
    static volatile Supplier<List<String>> biomes = () -> keys(Registry.BIOME);
    /** An entity's type id, e.g. minecraft:zombie (a seam: EntityType cannot be made in a unit test). */
    static volatile Function<Entity, String> typeOf = e -> ((Keyed) e.getType()).getKey().toString();

    private final FullMode plugin;

    WorldTools(FullMode plugin) { this.plugin = plugin; }

    private String t(CommandSender viewer, String key, Object... args) { return plugin.lang().plain(viewer, key, args); }

    static List<String> keys(Iterable<?> registry) {
        List<String> out = new ArrayList<>();
        try { for (Object o : registry) if (o instanceof Keyed k) out.add(k.getKey().toString()); }
        catch (RuntimeException | LinkageError none) { /* empty */ }
        out.sort(Comparator.naturalOrder());
        return out;
    }

    /** "minecraft:village_plains" -> "Village Plains". */
    static String pretty(String id) { return ItemActions.pretty(id); }

    private ActionPreview.Builder preview(String id, World w, List<String> nodes) {
        ActionPreview.Builder b = ActionPreview.builder(id).world(w == null ? null : w.getName());
        for (String n : nodes) b.permission(n);
        if (plugin.staffNote()) b.notify(Section.NOTIFY);
        return b;
    }

    private ActionResult run(CommandSender actor, ActionPreview p, boolean confirmed, Supplier<ActionResult> action) {
        ActionResult r = plugin.core().admin().actions().run(plugin.owner(), actor, p, confirmed, action);
        if (r.isOk() && actor instanceof Player admin) plugin.used(admin, Catalog.ofAction(p.id()), p.world(), p.world());
        return r;
    }

    boolean may(CommandSender viewer, List<String> nodes) { return plugin.core().admin().actions().missing(viewer, nodes) == null; }

    // ---- Locate

    /** The ids of a kind ("structure" or "biome") that contain the search. */
    List<String> ids(String kind, String search) {
        List<String> all;
        if ("biome".equals(kind)) {
            all = new ArrayList<>();
            if (Look.has(Look.REGISTRY_PICKER)) {
                try { for (var e : plugin.core().compat().registries().list(Vystorm.vystorm_core.compat.registry.RegistryKind.BIOME)) all.add(e.id()); }
                catch (RuntimeException | LinkageError none) { all.clear(); }
            }
            if (all.isEmpty()) all = biomes.get();
        } else all = structures.get();
        String q = search == null ? "" : search.trim().toLowerCase(Locale.ROOT).replace(' ', '_');
        List<String> out = new ArrayList<>();
        for (String id : all) if (q.isEmpty() || id.contains(q) || pretty(id).toLowerCase(Locale.ROOT).contains(q.replace('_', ' '))) out.add(id);
        return out;
    }

    /** {English name, translation key or null}: biomes from Core's lists, structures from their id. */
    String[] name(String kind, String id) {
        return "biome".equals(kind) ? CorePicks.name(plugin, "BIOME", id) : new String[]{pretty(id), null};
    }

    ActionPreview locatePreview(CommandSender viewer, World w, String kind, String id) {
        return locatePreview(viewer, w, kind, id, 1024);
    }

    private ActionPreview locatePreview(CommandSender viewer, World w, String kind, String id, int radius) {
        String what = name(kind, id)[0];
        return preview(LOCATE, w, Section.LOCATE.nodes()).target(id)
                .text(t(viewer, "entries.action.locate", "what", what, "world", w.getName()))
                .apiCall(w.getName() + ("biome".equals(kind) ? ".locateNearestBiome(here, " + radius + ", " + id + ")"
                        : ".locateNearestStructure(here, " + id + ", " + STRUCTURE_CHUNKS + ", false)"))
                .command(plugin.actions().in(w, "locate " + ("biome".equals(kind) ? "biome " : "structure ") + id)).build();
    }

    /**
     * Searches from the admin's position (or the world spawn when the admin is elsewhere) and keeps the answer in the
     * admin's entries state: the line to show and the spot for "teleport me there".
     */
    ActionResult locate(Player actor, World w, String kind, String id, EntryState e) {
        if (id == null || !ids(kind, "").contains(id)) return ActionResult.failed(t(actor, "entries.refused.locate-none"));
        Location from = actor.getWorld().equals(w) ? actor.getLocation() : w.getSpawnLocation();
        String query = w.getUID() + "/" + kind + "/" + id + "/" + from.getBlockX() + "/" + from.getBlockY() + "/" + from.getBlockZ();
        boolean recent = query.equals(e.lastSearch) && System.currentTimeMillis() - e.searchedAt < 30_000;
        int radius = recent && e.expandBiome ? BIOME_BLOCKS : 1024;
        String what = name(kind, id)[0];
        return run(actor, locatePreview(actor, w, kind, id, radius), false, () -> {
            if (recent && !e.expandBiome && e.locateResult != null) return ActionResult.ok(e.locateResult, "", "cached");
            long start = System.nanoTime();
            Found f;
            try { f = "biome".equals(kind) ? locator.biome(w, from, id, radius) : locator.structure(w, from, id, STRUCTURE_CHUNKS); }
            catch (RuntimeException | LinkageError failed) {
                plugin.owner().getLogger().warning("Locate " + id + " in " + w.getName() + " failed: " + failed);
                e.lastSearch = null;
                e.found = false;
                e.locateResult = t(actor, "entries.refused.locate-error") + " (" + failed.getClass().getSimpleName() + ")";
                return ActionResult.failed(e.locateResult);
            }
            long ms = (System.nanoTime() - start) / 1_000_000;
            e.lastSearch = query;
            e.searchedAt = System.currentTimeMillis();
            e.expandBiome = "biome".equals(kind) && radius < BIOME_BLOCKS && f == null;
            e.found = f != null;
            if (f == null) {
                e.locateResult = t(actor, "entries.locate.not-found", "what", what, "world", w.getName(), "ms", ms);
                if (e.expandBiome) e.locateResult += " " + t(actor, "entries.locate.wider");
                return ActionResult.ok(e.locateResult, "", "-");
            }
            e.foundWorld = w.getName();
            e.foundX = Math.floor(f.x()) + 0.5;
            e.foundY = f.y();
            e.foundZ = Math.floor(f.z()) + 0.5;
            long distance = Math.round(Math.hypot(f.x() - from.getX(), f.z() - from.getZ()));
            e.locateResult = t(actor, "entries.locate.found", "what", what, "x", (long) Math.floor(f.x()), "z", (long) Math.floor(f.z()),
                    "distance", distance, "ms", ms);
            return ActionResult.ok(e.locateResult, "", (long) Math.floor(f.x()) + " " + (long) Math.floor(f.z()));
        });
    }

    static Location landing(World w, EntryState e, boolean surface) {
        int x = (int) Math.floor(e.foundX), z = (int) Math.floor(e.foundZ);
        int y = surface ? w.getHighestBlockYAt(x, z) + 1 : (int) Math.floor(e.foundY);
        if (surface && w.getEnvironment() == World.Environment.NETHER) return null;
        for (int delta = 0; delta <= (surface ? 0 : 16); delta++) {
            for (int test : delta == 0 ? new int[]{y} : new int[]{y + delta, y - delta}) {
                if (test <= w.getMinHeight() || test + 1 >= w.getMaxHeight()) continue;
                Location to = new Location(w, x + 0.5, test, z + 0.5);
                if (safeLanding(to)) return to;
            }
        }
        return null;
    }

    private static boolean safeLanding(Location to) {
        World w = to.getWorld();
        int x = to.getBlockX(), y = to.getBlockY(), z = to.getBlockZ();
        if (!w.getWorldBorder().isInside(to)) return false;
        var floor = w.getBlockAt(x, y - 1, z);
        return floor.getType().isSolid() && MoveActions.safe(floor.getType().name())
                && w.getBlockAt(x, y, z).getType().isAir() && w.getBlockAt(x, y + 1, z).getType().isAir();
    }

    ActionPreview teleportPreview(Player viewer, World w, Location destination) {
        String where = PlayerActions.at(destination);
        return preview(LOCATE_TP, w, PlayerAction.GOTO.nodes).target(viewer.getName())
                .text(t(viewer, "entries.action.locate-tp", "position", where, "world", w.getName()))
                .apiCall(viewer.getName() + ".teleport(" + where.replace(' ', ',') + ")").command(plugin.actions().in(w, "tp " + viewer.getName() + " " + where))
                .change(PlayerActions.at(viewer.getLocation()), where).build();
    }

    ActionResult teleport(Player actor, Location to) {
        if (to != null && FullMode.folia() && !Vystorm.vystorm_core.schedule.TaskGroup.owns(to)) {
            // Folia: the landing is checked on the thread of its region, then the admin is moved
            plugin.tasks().region(to, () -> {
                if (!safeLanding(to)) { if (actor.isOnline()) actor.sendMessage(t(actor, "entries.refused.spot")); return; }
                FullMode.move(plugin, actor, to);
            });
            return ActionResult.ok(t(actor, "action.done"));
        }
        if (to == null || !safeLanding(to)) return ActionResult.failed(t(actor, "entries.refused.spot"));
        World w = to.getWorld();
        String before = PlayerActions.at(actor.getLocation());
        return run(actor, teleportPreview(actor, w, to), false, () -> FullMode.moved(plugin, actor,
                FullMode.teleport(plugin, actor, null, () -> to), () -> ActionResult.ok(t(actor, "action.done"), before, PlayerActions.at(to))));
    }

    // ---- Place

    /** Where Place puts the structure: a picked spot, else the admin's block. */
    static Location placeAt(Player viewer, EntryState e) {
        World w = e.placeWorld == null ? null : Bukkit.getWorld(e.placeWorld);
        if (e.placePicked && w != null) return new Location(w, e.placeX, e.placeY, e.placeZ);
        Location me = viewer.getLocation();
        return new Location(me.getWorld(), me.getBlockX(), me.getBlockY(), me.getBlockZ());
    }

    ActionPreview placePreview(CommandSender viewer, String id, Location at) {
        World w = at.getWorld();
        String where = at.getBlockX() + " " + at.getBlockY() + " " + at.getBlockZ();
        return preview(PLACE, w, PLACE_NODES).target(id).confirm(true)
                .text(t(viewer, "entries.action.place", "what", pretty(id), "position", where, "world", w.getName()))
                .apiCall(t(viewer, "entries.place.api"))
                .command(plugin.actions().in(w, "place structure " + id + " " + where)).commandNote(t(viewer, "entries.cmd-note.place")).build();
    }

    /** Places through vanilla's command (confirmed only); vanilla's answer goes to the admin's chat and the page's notice. */
    ActionResult place(Player actor, String id, Location at, boolean confirmed) {
        if (id == null || !structures.get().contains(id)) return ActionResult.failed(t(actor, "entries.refused.place-none"));
        if (at == null || at.getWorld() == null) return ActionResult.failed(t(actor, "entries.refused.spot"));
        ActionPreview p = placePreview(actor, id, at);
        return run(actor, p, confirmed, () -> dispatch(actor, p.command()));
    }

    /** Runs a vanilla command line through Core (it checks the admin's vanilla nodes and refuses selectors) and reports the answer. */
    ActionResult dispatch(Player actor, String line) {
        try {
            plugin.core().admin().actions().dispatchVanilla(plugin.owner(), actor, line, r -> ServerTools.report(plugin, actor, r));
        } catch (RuntimeException | LinkageError failed) {
            return ActionResult.failed(t(actor, "entries.refused.dispatch"));
        }
        return ActionResult.ok(t(actor, plugin.core().admin().actions().capturesAnswers() ? "entries.sent" : "entries.sent-chat"), "", "sent");
    }

    // ---- Entities

    /**
     * Types that are never listed or removed: plugins build menus, holograms and click areas from them (Core's own
     * screens are text displays), and vanilla's lag is never caused by them.
     */
    static final Set<String> NEVER = Set.of("minecraft:text_display", "minecraft:block_display", "minecraft:item_display",
            "minecraft:interaction", "minecraft:marker");

    /** Whether an entity is left alone unless the admin asks for those too (players are never touched at all). */
    static boolean guarded(Entity e, String type) {
        if ("minecraft:ender_dragon".equals(type) || "minecraft:wither".equals(type)) return true;
        try {
            if (e instanceof org.bukkit.entity.Villager villager && (villager.getVillagerExperience() > 0 || villager.getRecipes().stream().anyMatch(recipe -> recipe.getUses() > 0))) return true;
            if (e instanceof org.bukkit.entity.ItemFrame frame && !frame.getItem().getType().isAir()) return true;
            if (e instanceof org.bukkit.inventory.InventoryHolder holder && !holder.getInventory().isEmpty()) return true;
            if (e.getCustomName() != null) return true;
            // plugin entities (tags, invisible armour stands used as holograms)
            if (!e.getScoreboardTags().isEmpty()) return true;
            if (e instanceof org.bukkit.entity.ArmorStand a && (!a.isVisible() || a.isMarker())) return true;
            if (e instanceof Tameable t && t.isTamed()) return true;
            if (e instanceof LivingEntity l && l.isLeashed()) return true;
            if (!e.getPassengers().isEmpty() || e.isInsideVehicle()) return true;
        } catch (RuntimeException | LinkageError unknown) { return true; }
        return false;
    }

    /** The loaded entities in scope: the whole world ({@code radius} 0) or a sphere around {@code center}; never players. */
    static List<Entity> inScope(World w, Location center, int radius) {
        List<Entity> out = new ArrayList<>();
        if (FullMode.folia()) {
            // Folia: no whole-world entity list; a radius works where this thread owns the area (the admin's region)
            if (radius <= 0 || center == null || !Vystorm.vystorm_core.schedule.TaskGroup.owns(center)) return out;
        }
        Iterable<Entity> all;
        try { all = radius <= 0 || center == null ? w.getEntities() : w.getNearbyEntities(center, radius, radius, radius); }
        catch (RuntimeException otherRegion) { if (FullMode.folia()) return out; throw otherRegion; }
        double r2 = (double) radius * radius;
        for (Entity e : all) {
            if (e instanceof Player) continue;
            try { if (NEVER.contains(typeOf.apply(e))) continue; } catch (RuntimeException | LinkageError unknown) { continue; }
            if (radius > 0 && center != null && e.getLocation().distanceSquared(center) > r2) continue;
            out.add(e);
        }
        return out;
    }

    /** Per type: {removable, guarded}, most first. */
    static Map<String, int[]> counts(List<Entity> scope) {
        Map<String, int[]> m = new LinkedHashMap<>();
        for (Entity e : scope) {
            String type = typeOf.apply(e);
            int[] c = m.computeIfAbsent(type, k -> new int[2]);
            c[guarded(e, type) ? 1 : 0]++;
        }
        List<Map.Entry<String, int[]>> sorted = new ArrayList<>(m.entrySet());
        sorted.sort((a, b) -> Integer.compare(b.getValue()[0] + b.getValue()[1], a.getValue()[0] + a.getValue()[1]));
        Map<String, int[]> out = new LinkedHashMap<>();
        for (var x : sorted) out.put(x.getKey(), x.getValue());
        return out;
    }

    /** The entities that a removal of these types takes now. */
    static List<Entity> matching(List<Entity> scope, Set<String> types, boolean guardedToo) {
        List<Entity> out = new ArrayList<>();
        for (Entity e : scope) {
            String type = typeOf.apply(e);
            if (types.contains(type) && (guardedToo || !guarded(e, type))) out.add(e);
        }
        return out;
    }

    /** The scope's centre for the admin: their position in that world; null (whole world) when they are elsewhere or chose it. */
    static Location center(Player viewer, World w, int radius) {
        return radius > 0 && viewer.getWorld().equals(w) ? viewer.getLocation() : null;
    }

    ActionPreview removePreview(CommandSender viewer, World w, Location center, int radius, Set<String> types, boolean guardedToo, int count) {
        boolean around = center != null && radius > 0;
        String scope = around ? t(viewer, "entries.entities.scope-radius", "radius", radius) : t(viewer, "entries.entities.scope-world");
        String first = types.isEmpty() ? "-" : types.iterator().next();
        return preview(ENTITIES, w, Section.ENTITIES.nodes()).confirm(true).target(types.size() == 1 ? first : types.size() + " types")
                .text(t(viewer, "entries.action.entities", "count", count, "types", types.size(), "scope", scope, "world", w.getName()))
                .apiCall("entity.remove() for " + count + " entities")
                .command(plugin.actions().in(w, "kill @e[type=" + first + (around ? ",distance=.." + radius : "") + "]"))
                .commandNote(t(viewer, guardedToo ? "entries.cmd-note.entities-all" : "entries.cmd-note.entities")).change(count, 0).build();
    }

    record Removal(World world, Location center, int radius, Set<String> types, boolean guarded, Set<java.util.UUID> ids) {}

    Removal snapshot(Player actor, World world, int radius, Set<String> types, boolean guarded) {
        Location center = center(actor, world, radius);
        Set<java.util.UUID> ids = new java.util.HashSet<>();
        if (!types.isEmpty() && radius >= 0 && radius <= MAX_RADIUS)
            for (Entity entity : matching(inScope(world, center, radius), types, guarded)) ids.add(entity.getUniqueId());
        return new Removal(world, center, radius, Set.copyOf(types), guarded, Set.copyOf(ids));
    }

    ActionPreview preview(Player actor, Removal plan) {
        return removePreview(actor, plan.world(), plan.center(), plan.radius(), plan.types(), plan.guarded(), plan.ids().size());
    }

    ActionResult remove(Player actor, Removal plan, boolean confirmed) {
        if (plan.ids().isEmpty()) return ActionResult.failed(t(actor, "entries.refused.entities-none"));
        return run(actor, preview(actor, plan), confirmed, () -> {
            int removed = 0;
            for (Entity entity : matching(inScope(plan.world(), plan.center(), plan.radius()), plan.types(), plan.guarded())) {
                if (plan.ids().contains(entity.getUniqueId())) { entity.remove(); removed++; }
            }
            return ActionResult.ok(t(actor, "entries.done.entities", "count", removed), plan.ids().size(), plan.ids().size() - removed);
        });
    }
}
