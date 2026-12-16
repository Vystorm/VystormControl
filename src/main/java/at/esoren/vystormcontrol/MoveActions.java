package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.actions.ActionPreview;
import Vystorm.vystorm_core.actions.ActionResult;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.function.Supplier;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * The action layer of the 0.5.0 player page entries: teleport to a spot, to the world spawn, spread players and
 * transfer. Like {@link PlayerActions} every run is an {@link ActionPreview} run by Core's action runner (permissions
 * checked again, danger actions refused without the confirmed call, log line, staff note, Recent).
 *
 * <p>Spread players runs through the API, not the vanilla command: {@code /spreadplayers} takes one target or a
 * selector, and Core's vanilla dispatch refuses selectors, so several chosen players could not be spread together.
 * The placement follows vanilla's rules (inside the square of the range around the centre, at least the spread
 * distance apart, standing on the highest block, never on a liquid, fire, magma or cactus). Server thread.
 */
final class MoveActions {
    /** World coordinates vanilla accepts for x and z. */
    static final double MAX_XZ = 29_999_984;
    static final int MAX_RANGE = 5_000, MAX_DISTANCE = 1_000, MAX_SPREAD = 100, TRIES = 400;

    /** One server of the config list {@code transfer.targets}: "Lobby = lobby.example.net:25565" or "host:port". */
    record Target(String key, String label, String host, int port) {
        String address() { return (host.contains(":") ? "[" + host + "]" : host) + ":" + port; }
    }

    private final FullMode plugin;
    /** The random numbers of spreading (a seam: tests give a fixed seed). */
    Random random = new Random();

    MoveActions(FullMode plugin) { this.plugin = plugin; }

    private String t(CommandSender viewer, String key, Object... args) { return plugin.lang().plain(viewer, key, args); }

    private ActionPreview.Builder preview(PlayerAction a, String target) {
        ActionPreview.Builder b = ActionPreview.builder(a.id).target(target).confirm(a.danger);
        for (String n : a.nodes) b.permission(n);
        if (plugin.staffNote()) b.notify(Section.NOTIFY);
        return b;
    }

    private ActionResult run(CommandSender actor, ActionPreview p, boolean confirmed, UUID target, Supplier<ActionResult> action) {
        ActionResult r = plugin.core().admin().actions().run(plugin.owner(), actor, p, confirmed, action);
        if (r.isOk() && actor instanceof Player admin) plugin.used(admin, Catalog.ofAction(p.id()), target == null ? "" : target.toString(), p.target());
        return r;
    }

    private ActionResult offline(CommandSender actor, String name) { return ActionResult.failed(t(actor, "player.refused.offline", "player", name)); }

    static String at(double x, double y, double z) { return num(x) + " " + num(y) + " " + num(z); }

    /** A coordinate as vanilla takes it: at most two decimals, no trailing zeros (100.5, 64, -19.25). */
    static String num(double d) { return java.math.BigDecimal.valueOf(Math.round(d * 100) / 100.0).stripTrailingZeros().toPlainString(); }

    // ---- teleport to a spot

    /**
     * "x y z" (spaces or commas, decimals allowed) as {x, y, z}; whole numbers are centred on the block like vanilla's
     * /tp. Null when it is not three numbers or outside the world's coordinates.
     */
    static double[] parseSpot(String text, int minY, int maxY) {
        if (text == null) return null;
        String[] parts = text.trim().replace(',', ' ').split("\\s+");
        if (parts.length != 3) return null;
        double[] out = new double[3];
        for (int i = 0; i < 3; i++) {
            if (!parts[i].matches("-?\\d{1,9}(\\.\\d{1,4})?")) return null;
            double d = Double.parseDouble(parts[i]);
            if (i != 1 && !parts[i].contains(".")) d += 0.5;
            out[i] = d;
        }
        if (Math.abs(out[0]) > MAX_XZ || Math.abs(out[2]) > MAX_XZ || out[1] < minY || out[1] > maxY + 256) return null;
        return out;
    }

    /** The spot the form shows: the typed one, else the admin's own position (in the admin's world). */
    Location spot(Player viewer, EntryState e) {
        World w = e.spotWorld == null ? null : Bukkit.getWorld(e.spotWorld);
        if (w == null) w = viewer.getWorld();
        if (e.spotText == null || e.spotText.isBlank()) {
            Location me = viewer.getLocation();
            return w.equals(me.getWorld()) ? me.clone() : w.getSpawnLocation();
        }
        double[] xyz = parseSpot(e.spotText, w.getMinHeight(), w.getMaxHeight());
        return xyz == null ? null : new Location(w, xyz[0], xyz[1], xyz[2]);
    }

    ActionPreview spotPreview(CommandSender viewer, Player t, Location to) {
        String where = at(to.getX(), to.getY(), to.getZ());
        return preview(PlayerAction.TP_SPOT, t.getName())
                .text(t(viewer, "entries.action.spot", "player", t.getName(), "position", where, "world", to.getWorld().getName()))
                .apiCall(t.getName() + ".teleport(" + where.replace(' ', ',') + " in " + to.getWorld().getName() + ")")
                .command(plugin.actions().in(to.getWorld(), "tp " + t.getName() + " " + where)).world(to.getWorld().getName())
                .change(PlayerActions.at(t.getLocation()), PlayerActions.at(to)).build();
    }

    ActionResult spot(CommandSender actor, Player t, Location to) {
        if (!t.isOnline()) return offline(actor, t.getName());
        if (to == null || to.getWorld() == null) return ActionResult.failed(t(actor, "entries.refused.spot"));
        String before = PlayerActions.at(t.getLocation());
        return run(actor, spotPreview(actor, t, to), false, t.getUniqueId(), () -> FullMode.moved(plugin, actor,
                FullMode.teleport(plugin, t, null, () -> to), () -> ActionResult.ok(t(actor, "action.done"), before, PlayerActions.at(to))));
    }

    // ---- teleport to the world spawn

    ActionPreview spawnPreview(CommandSender viewer, Player t) {
        World w = t.getWorld();
        Location s = w.getSpawnLocation();
        return preview(PlayerAction.TP_SPAWN, t.getName())
                .text(t(viewer, "entries.action.tp-spawn", "player", t.getName(), "position", PlayerActions.at(s), "world", w.getName()))
                .apiCall(t.getName() + ".teleport(" + w.getName() + ".getSpawnLocation())")
                .command(plugin.actions().in(w, "tp " + t.getName() + " " + s.getBlockX() + " " + s.getBlockY() + " " + s.getBlockZ())).world(w.getName())
                .change(PlayerActions.at(t.getLocation()), PlayerActions.at(s)).build();
    }

    ActionResult toSpawn(CommandSender actor, Player t) {
        if (!t.isOnline()) return offline(actor, t.getName());
        Location to = t.getWorld().getSpawnLocation().add(0.5, 0, 0.5);
        String before = PlayerActions.at(t.getLocation());
        return run(actor, spawnPreview(actor, t), false, t.getUniqueId(), () -> FullMode.moved(plugin, actor,
                FullMode.teleport(plugin, t, null, () -> to), () -> ActionResult.ok(t(actor, "action.done"), before, PlayerActions.at(to))));
    }

    // ---- spread players

    /** The centre of the spread form: a picked spot, else the admin's position. */
    Location spreadCenter(Player viewer, EntryState e) {
        World w = e.spreadWorld == null ? null : Bukkit.getWorld(e.spreadWorld);
        if (e.spreadPicked && w != null) return new Location(w, e.spreadX, 64, e.spreadZ);
        return viewer.getLocation();
    }

    ActionPreview spreadPreview(CommandSender viewer, Map<UUID, String> who, Location center, int distance, int range) {
        List<String> names = new ArrayList<>(who.values());
        String shown = names.isEmpty() ? "-" : names.size() <= 3 ? String.join(", ", names) : String.join(", ", names.subList(0, 3)) + " +" + (names.size() - 3);
        World w = center.getWorld();
        String c = num(Math.floor(center.getX()) + 0.5) + " " + num(Math.floor(center.getZ()) + 0.5);
        return preview(PlayerAction.SPREAD, shown)
                .text(t(viewer, "entries.action.spread", "count", names.size(), "players", shown, "center", c, "world", w.getName(), "distance", distance, "range", range))
                .apiCall("teleport " + names.size() + " players to random safe spots (" + c + ", range " + range + ", " + distance + " apart)")
                .command(plugin.actions().in(w, "spreadplayers " + c + " " + distance + " " + range + " false " + (names.isEmpty() ? "-" : names.getFirst())))
                .commandNote(names.size() > 1 ? t(viewer, "entries.cmd-note.spread") : "").world(w.getName()).change("", names.size()).build();
    }

    /** Whether a player can stand on top of this block (vanilla's spread refuses liquids and fire). */
    static boolean safe(String material) {
        String m = material.toUpperCase(Locale.ROOT);
        return !(m.equals("LAVA") || m.equals("WATER") || m.contains("FIRE") || m.equals("MAGMA_BLOCK") || m.equals("CACTUS") || m.equals("POWDER_SNOW")
                || m.endsWith("AIR") || m.equals("BEDROCK") || m.equals("SWEET_BERRY_BUSH"));
    }

    /** Random spots (x, z) in the square of {@code range} around the centre, at least {@code distance} apart; fewer when it does not fit. */
    static List<double[]> spots(Random random, double cx, double cz, int count, int distance, int range, java.util.function.BiPredicate<Integer, Integer> ok) {
        List<double[]> out = new ArrayList<>();
        for (int n = 0; n < count; n++) {
            for (int tries = 0; tries < TRIES; tries++) {
                double x = Math.floor(cx + (random.nextDouble() * 2 - 1) * range) + 0.5, z = Math.floor(cz + (random.nextDouble() * 2 - 1) * range) + 0.5;
                boolean far = true;
                for (double[] o : out) if (Math.hypot(o[0] - x, o[1] - z) < distance) { far = false; break; }
                if (!far || !ok.test((int) Math.floor(x), (int) Math.floor(z))) continue;
                out.add(new double[]{x, z});
                break;
            }
            if (out.size() <= n) break;
        }
        return out;
    }

    ActionResult spread(CommandSender actor, Map<UUID, String> who, Location center, int distance, int range, boolean confirmed) {
        if (who.isEmpty()) return ActionResult.failed(t(actor, "entries.refused.spread-none"));
        if (who.size() > MAX_SPREAD) return ActionResult.failed(t(actor, "entries.refused.spread-many", "max", MAX_SPREAD));
        if (range < 1 || range > MAX_RANGE || distance < 0 || distance >= range) return ActionResult.failed(t(actor, "entries.refused.spread-range", "max", MAX_RANGE));
        World w = center.getWorld();
        if (w == null) return ActionResult.failed(t(actor, "entries.refused.spot"));
        if (w.getEnvironment() == World.Environment.NETHER) return ActionResult.failed(t(actor, "entries.refused.spread-nether"));
        // Folia: the free spots are read all over the area, in many regions at once
        if (FullMode.folia()) return ActionResult.failed(t(actor, "result.folia-off"));
        List<Player> players = new ArrayList<>();
        for (UUID id : who.keySet()) {
            Player p = PlayerMenu.online(id);
            if (p == null || !p.isOnline()) return offline(actor, who.get(id));
            players.add(p);
        }
        return run(actor, spreadPreview(actor, who, center, distance, range), confirmed, null, () -> {
            List<double[]> at = spots(random, center.getX(), center.getZ(), players.size(), distance, range,
                    (x, z) -> w.getWorldBorder().isInside(new Location(w, x + 0.5, center.getY(), z + 0.5)) && safe(w.getHighestBlockAt(x, z).getType().name()));
            if (at.size() < players.size()) return ActionResult.failed(t(actor, "entries.refused.spread-room", "count", at.size(), "all", players.size()));
            EntryState state = actor instanceof Player admin ? plugin.state().of(admin.getUniqueId()).entries : null;
            if (state != null) { state.retryNames.clear(); state.retrySpots.clear(); }
            List<String> failed = new ArrayList<>();
            int moved = 0;
            for (int i = 0; i < players.size(); i++) {
                Block top = w.getHighestBlockAt((int) Math.floor(at.get(i)[0]), (int) Math.floor(at.get(i)[1]));
                Player p = players.get(i);
                Location to = new Location(w, at.get(i)[0], top.getY() + 1, at.get(i)[1], p.getLocation().getYaw(), p.getLocation().getPitch());
                if (w.getWorldBorder().isInside(to) && p.teleport(to)) moved++;
                else {
                    failed.add(p.getName());
                    if (state != null) { state.retryNames.put(p.getUniqueId(), p.getName()); state.retrySpots.put(p.getUniqueId(), to); }
                }
            }
            return moved == players.size() ? ActionResult.ok(t(actor, "entries.done.spread", "count", moved), "", moved)
                    : ActionResult.failed(t(actor, "entries.refused.spread-moved", "count", moved, "all", players.size()) + ": " + String.join(", ", failed));
        });
    }

    ActionResult retrySpread(Player actor, boolean confirmed) {
        EntryState state = plugin.state().of(actor.getUniqueId()).entries;
        if (state.retryNames.isEmpty()) return ActionResult.failed(t(actor, "entries.refused.spread-none"));
        if (FullMode.folia()) return ActionResult.failed(t(actor, "result.folia-off"));
        String names = String.join(", ", state.retryNames.values());
        var preview = preview(PlayerAction.SPREAD, names).text(t(actor, "entries.spread-retry") + ": " + names).build();
        return run(actor, preview, confirmed, null, () -> {
            for (var entry : Map.copyOf(state.retrySpots).entrySet()) {
                Player player = PlayerMenu.online(entry.getKey());
                Location to = entry.getValue();
                World world = to.getWorld();
                if (player == null || !player.isOnline() || !world.getWorldBorder().isInside(to)) continue;
                Block top = world.getHighestBlockAt(to.getBlockX(), to.getBlockZ());
                if (top.getY() + 1 != to.getBlockY() || !safe(top.getType().name()) || !player.teleport(to)) continue;
                state.retrySpots.remove(entry.getKey());
                state.retryNames.remove(entry.getKey());
            }
            return state.retryNames.isEmpty() ? ActionResult.ok(t(actor, "action.done")) : ActionResult.failed(String.join(", ", state.retryNames.values()));
        });
    }

    // ---- transfer

    /** The config list read into targets; broken lines are skipped (the plugin logs them once). */
    static List<Target> targets(List<String> lines, List<String> broken) {
        List<Target> out = new ArrayList<>();
        java.util.Set<String> keys = new java.util.HashSet<>();
        for (String raw : lines == null ? List.<String>of() : lines) {
            if (raw == null || raw.isBlank()) continue;
            String label = null, address = raw.trim();
            int eq = address.indexOf('=');
            if (eq >= 0) { label = LogLines.clean(address.substring(0, eq)).trim(); address = address.substring(eq + 1).trim(); }
            String host = address;
            int port = 25565;
            boolean ipv6 = address.startsWith("[");
            try {
                if (ipv6) {
                    int end = address.indexOf(']');
                    if (end < 0) throw new IllegalArgumentException();
                    host = address.substring(1, end);
                    if (!host.contains(":") || !host.matches("[0-9A-Fa-f:.]+")) throw new IllegalArgumentException();
                    java.net.InetAddress.getByName(host);
                    if (end + 1 < address.length()) {
                        if (address.charAt(end + 1) != ':') throw new IllegalArgumentException();
                        port = Integer.parseInt(address.substring(end + 2));
                    }
                } else {
                    int colon = address.indexOf(':');
                    if (colon >= 0) {
                        host = address.substring(0, colon);
                        port = Integer.parseInt(address.substring(colon + 1));
                    }
                    if (!host.matches("[A-Za-z0-9.-]{1,253}")) throw new IllegalArgumentException();
                }
                if (port < 1 || port > 65535) throw new IllegalArgumentException();
            } catch (IllegalArgumentException | java.net.UnknownHostException invalid) {
                if (broken != null) broken.add(raw);
                continue;
            }
            String key = java.util.HexFormat.of().formatHex(host.toLowerCase(Locale.ROOT).getBytes(java.nio.charset.StandardCharsets.US_ASCII)) + "-" + port;
            if (!keys.add(key)) continue;
            out.add(new Target(key, label == null || label.isEmpty() ? (ipv6 ? "[" + host + "]" : host) + ":" + port : label, host, port));
        }
        return out;
    }

    Target target(String key) {
        for (Target t : plugin.transferTargets()) if (t.key().equals(key)) return t;
        return null;
    }

    ActionPreview transferPreview(CommandSender viewer, Player t, Target to) {
        return preview(PlayerAction.TRANSFER, t.getName())
                .text(t(viewer, "entries.action.transfer", "player", t.getName(), "server", to.label(), "address", to.address()))
                .apiCall(t.getName() + ".transfer(\"" + to.host() + "\", " + to.port() + ")").command("/transfer " + to.host() + " " + to.port() + " " + t.getName())
                .commandNote(t(viewer, "entries.cmd-note.transfer")).change(Bukkit.getName(), to.address()).build();
    }

    ActionResult transfer(CommandSender actor, Player t, String key, boolean confirmed) {
        if (!t.isOnline()) return offline(actor, t.getName());
        Target to = target(key);
        if (to == null) return ActionResult.failed(t(actor, "entries.refused.transfer"));
        return run(actor, transferPreview(actor, t, to), confirmed, t.getUniqueId(), () -> {
            try { t.transfer(to.host(), to.port()); }
            catch (RuntimeException | LinkageError failed) { return ActionResult.failed(t(actor, "entries.refused.transfer-failed")); }
            return ActionResult.ok(t(actor, "action.done"), Bukkit.getName(), to.address());
        });
    }

    // ---- the open form of the player page

    ActionPreview formPreview(Player viewer, ControlState.View v, Player online) {
        EntryState e = v.entries;
        e.target(online.getUniqueId());
        PlayerAction a = PlayerAction.ofForm(v.form);
        if (a == null) return null;
        return switch (a) {
            case TP_SPOT -> { Location to = spot(viewer, e); yield to == null ? null : spotPreview(viewer, online, to); }
            case SPREAD -> spreadPreview(viewer, spreadWho(e, online), spreadCenter(viewer, e), e.spreadDistance, e.spreadRange);
            case TRANSFER -> {
                Target to = transferChoice(e);
                yield to == null ? null : transferPreview(viewer, online, to);
            }
            default -> null;
        };
    }

    /** The players of the spread form; the target alone until the admin chose more. */
    static Map<UUID, String> spreadWho(EntryState e, Player target) {
        if (e.spread.isEmpty()) e.spread.put(target.getUniqueId(), target.getName());
        return e.spread;
    }

    /** The chosen transfer target, or the first of the list. */
    Target transferChoice(EntryState e) {
        Target to = e.transfer == null ? null : target(e.transfer);
        if (to == null && !plugin.transferTargets().isEmpty()) to = plugin.transferTargets().getFirst();
        if (to != null) e.transfer = to.key();
        return to;
    }

    ActionResult runForm(Player actor, ControlState.View v, Player online, boolean confirmed) {
        EntryState e = v.entries;
        e.target(online.getUniqueId());
        PlayerAction a = PlayerAction.ofForm(v.form);
        if (a == null) return ActionResult.failed(t(actor, "player.refused.no-form"));
        return switch (a) {
            case TP_SPOT -> spot(actor, online, spot(actor, e));
            case SPREAD -> spread(actor, new java.util.LinkedHashMap<>(spreadWho(e, online)), spreadCenter(actor, e), e.spreadDistance, e.spreadRange, confirmed);
            case TRANSFER -> {
                Target to = transferChoice(e);
                yield to == null ? ActionResult.failed(t(actor, "entries.refused.transfer")) : transfer(actor, online, to.key(), confirmed);
            }
            default -> ActionResult.failed(t(actor, "player.refused.no-form"));
        };
    }
}
