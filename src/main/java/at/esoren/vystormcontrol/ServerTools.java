package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.actions.ActionPreview;
import Vystorm.vystorm_core.actions.ActionResult;
import Vystorm.vystorm_core.actions.DispatchResult;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * The action layer of the Server pages Functions and Broadcast, 0.5.0.
 *
 * <p>Functions: the datapack functions of the server, read from the server's own function list (by reflection, the
 * same on Paper, Purpur and Spigot 26.x, which all run with Mojang's names) or, where that fails, from the
 * {@code data/<namespace>/function(s)/} folders of the world's datapacks. Running and scheduling go through vanilla's
 * {@code /function} and {@code /schedule} by Core's vanilla dispatch and always ask once more. Broadcast: a title,
 * subtitle or action bar line to all players (asks) or the players of one world, plain text only, through Core's
 * platform layer (Paper and Spigot). Server thread.
 */
final class ServerTools {
    static final int MAX_TEXT = 100, MAX_DELAY = 86_400;
    static final List<String> KINDS = List.of("title", "subtitle", "actionbar"), TARGETS = List.of("all", "world");

    private final FullMode plugin;

    /** The function list (a seam for tests); kept for 30 seconds. */
    static volatile Supplier<List<String>> source = ServerTools::read;
    private static volatile List<String> cached;
    private static volatile long cachedAt;

    ServerTools(FullMode plugin) { this.plugin = plugin; }

    private String t(CommandSender viewer, String key, Object... args) { return plugin.lang().plain(viewer, key, args); }

    private ActionPreview.Builder preview(ServerAction a) {
        ActionPreview.Builder b = ActionPreview.builder(a.id).confirm(a.danger);
        for (String n : a.nodes) b.permission(n);
        if (plugin.staffNote()) b.notify(Section.NOTIFY);
        return b;
    }

    private ActionResult run(CommandSender actor, ActionPreview p, boolean confirmed, String target, Supplier<ActionResult> action) {
        ActionResult r = plugin.core().admin().actions().run(plugin.owner(), actor, p, confirmed, action);
        if (r.isOk() && actor instanceof Player admin) plugin.used(admin, Catalog.ofAction(p.id()), target, target);
        return r;
    }

    /** Vanilla's answer to a dispatched line: in chat and as the page's notice; a refusal of Core in chat. */
    static void report(FullMode plugin, Player admin, DispatchResult r) {
        if (admin == null || !admin.isOnline()) return;
        String text;
        if (r.refusal() != null && !r.refusal().isBlank()) text = r.refusal();
        else if (r.captured() && !r.lines().isEmpty()) text = String.join(" ", r.lines());
        else text = plugin.lang().plain(admin, r.ran() ? (r.captured() ? "entries.answer-none" : "entries.sent-chat") : "entries.refused.dispatch");
        text = LogLines.clean(text);
        if (text.length() > 240) text = text.substring(0, 240) + "...";
        ControlState.View v = plugin.state().peek(admin.getUniqueId());
        if (v != null && r.captured()) {
            try {
                var panels = plugin.core().gui().panels().of(plugin.owner());
                String id = plugin.core().gui().screens().of(plugin.owner()).session(admin).map(s -> s.spec().id()).orElse("");
                String panel = id.equals("panel:" + panels.id(WorldMenu.PANEL)) && "locate".equals(v.page) ? WorldMenu.PANEL
                        : id.equals("panel:" + panels.id(ServerMenu.PANEL)) && "functions".equals(v.serverPage) ? ServerMenu.PANEL : null;
                if (panel != null) {
                    v.notice = text;
                    panels.refresh(admin, panel);
                    return;
                }
            } catch (RuntimeException | LinkageError unavailable) { /* chat fallback */ }
        }
        if (r.captured() || (r.refusal() != null && !r.refusal().isBlank())) admin.sendMessage(text);
    }

    // ---- functions

    /** Every function id of the server, sorted (cached for 30 s). */
    static List<String> functions() {
        long now = System.currentTimeMillis();
        List<String> c = cached;
        if (c != null && now - cachedAt < 30_000) return c;
        try { c = List.copyOf(source.get()); } catch (RuntimeException | LinkageError failed) { c = List.of(); }
        cached = c;
        cachedAt = now;
        return c;
    }

    /** Tests and server checks: forget the cache. */
    static void forget() { cached = null; }

    static void watchReload(FullMode plugin) {
        forget();
        try {
            Class<? extends org.bukkit.event.Event> type = Class.forName("io.papermc.paper.event.server.ServerResourcesReloadedEvent").asSubclass(org.bukkit.event.Event.class);
            plugin.core().priority().stages().handle(plugin.owner(), type, Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage.OBSERVE, event -> forget());
        } catch (ClassNotFoundException | LinkageError unavailable) { /* Spigot exposes no datapack toggle */ }
    }

    static boolean any() { return !functions().isEmpty(); }

    /** Lang key of a broadcast kind. */
    static String kindKey(String kind) { return "entries.broadcast.kind-" + kind; }

    /** The functions whose id contains the search. */
    static List<String> functions(String search) {
        String q = search == null ? "" : search.trim().toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String f : functions()) if (q.isEmpty() || f.contains(q)) out.add(f);
        return out;
    }

    /** A function id as vanilla takes it: namespace:path of lower-case letters, digits and _-./ only. */
    static boolean valid(String id) { return id != null && id.matches("[a-z0-9_.-]{1,64}:[a-z0-9_./-]{1,200}"); }

    private static List<String> read() {
        TreeSet<String> out = new TreeSet<>();
        try {
            Object server = Bukkit.getServer().getClass().getMethod("getServer").invoke(Bukkit.getServer());
            Object functions = server.getClass().getMethod("getFunctions").invoke(server);
            Object names = functions.getClass().getMethod("getFunctionNames").invoke(functions);
            if (names instanceof Iterable<?> it) {
                for (Object n : it) if (valid(String.valueOf(n))) out.add(String.valueOf(n));
                return new ArrayList<>(out);
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError notThere) { /* the folders below */ }
        if (out.isEmpty()) {
            try {
                World main = Bukkit.getWorlds().getFirst();
                var enabled = Datapacks.detect().list().stream().filter(Datapacks.Pack::enabled)
                        .map(Datapacks.Pack::id).collect(java.util.stream.Collectors.toSet());
                scan(new File(main.getWorldFolder(), "datapacks").toPath(), out, enabled);
            } catch (RuntimeException | LinkageError none) { /* nothing */ }
        }
        return new ArrayList<>(out);
    }

    /** Functions in the datapack folders and zips: data/<ns>/function(s)/<path>.mcfunction. */
    static void scan(Path datapacks, TreeSet<String> out, java.util.Set<String> enabled) {
        if (!Files.isDirectory(datapacks)) return;
        try (Stream<Path> packs = Files.list(datapacks)) {
            for (Path pack : packs.toList()) {
                if (!enabled.contains("file/" + pack.getFileName())) continue;
                try {
                if (Files.isDirectory(pack)) {
                    Path data = pack.resolve("data");
                    if (!Files.isDirectory(data)) continue;
                    try (Stream<Path> files = Files.walk(data, 12)) {
                        for (Path f : files.filter(p -> p.toString().endsWith(".mcfunction")).toList()) add(data.relativize(f).toString().replace('\\', '/'), out);
                    }
                } else if (pack.toString().endsWith(".zip")) {
                    try (ZipFile zip = new ZipFile(pack.toFile())) {
                        for (ZipEntry e : java.util.Collections.list(zip.entries()))
                            if (e.getName().startsWith("data/") && e.getName().endsWith(".mcfunction")) add(e.getName().substring(5), out);
                    }
                }
                } catch (IOException | RuntimeException failure) {
                    java.util.logging.Logger.getLogger("VystormControl").warning("Cannot read datapack " + pack.getFileName() + ": " + failure);
                }
            }
        } catch (IOException | RuntimeException unreadable) { /* what was found */ }
    }

    /** "ns/function/a/b.mcfunction" (1.21+) or "ns/functions/a/b.mcfunction" (1.20.6) -> "ns:a/b". */
    static void add(String relative, TreeSet<String> out) {
        String[] parts = relative.split("/", 3);
        if (parts.length < 3 || !(parts[1].equals("function") || parts[1].equals("functions"))) return;
        String id = parts[0] + ":" + parts[2].substring(0, parts[2].length() - ".mcfunction".length());
        if (valid(id)) out.add(id);
    }

    ActionPreview functionPreview(CommandSender viewer, String id, boolean schedule, int seconds) {
        ServerAction a = schedule ? ServerAction.FUNCTION_SCHEDULE : ServerAction.FUNCTION_RUN;
        return preview(a).target(id)
                .text(schedule ? t(viewer, "entries.action.schedule", "function", id, "seconds", seconds) : t(viewer, "entries.action.function", "function", id))
                .apiCall(t(viewer, "entries.functions.api"))
                .command(schedule ? "/schedule function " + id + " " + seconds + "s" : "/function " + id).build();
    }

    ActionResult function(Player actor, String id, boolean schedule, int seconds, boolean confirmed) {
        if (!valid(id) || !functions().contains(id)) return ActionResult.failed(t(actor, "entries.refused.function", "function", id == null ? "-" : id));
        if (schedule && (seconds < 1 || seconds > MAX_DELAY)) return ActionResult.failed(t(actor, "entries.refused.delay", "max", MAX_DELAY));
        ActionPreview p = functionPreview(actor, id, schedule, seconds);
        return run(actor, p, confirmed, id, () -> plugin.worldTools().dispatch(actor, p.command()));
    }

    // ---- broadcast

    /** The receivers: everyone online, or the players of the admin's world. */
    static List<Player> receivers(Player admin, String to) {
        List<Player> out = new ArrayList<>();
        for (Player p : List.copyOf(Bukkit.getOnlinePlayers())) if (!"world".equals(to) || p.getWorld().equals(admin.getWorld())) out.add(p);
        return out;
    }

    /** JSON text for the copied command. */
    static String json(String text) {
        StringBuilder b = new StringBuilder("{\"text\":\"");
        for (char c : text.toCharArray()) {
            if (c == '"' || c == '\\') b.append('\\');
            b.append(c);
        }
        return b.append("\"}").toString();
    }

    ActionPreview broadcastPreview(Player viewer, String kind, String to, String text) {
        int n = receivers(viewer, to).size();
        boolean all = !"world".equals(to);
        String shown = text.length() > 40 ? text.substring(0, 40) + "..." : text;
        String cmdKind = "actionbar".equals(kind) ? "actionbar" : "subtitle".equals(kind) ? "subtitle" : "title";
        return preview(ServerAction.BROADCAST).confirm(all).target(all ? "@a" : viewer.getWorld().getName())
                .text(t(viewer, "entries.action.broadcast", "kind", t(viewer, "entries.broadcast.kind-" + cmdKind), "count", n,
                        "to", all ? t(viewer, "entries.broadcast.to-all") : t(viewer, "entries.broadcast.to-world-name", "world", viewer.getWorld().getName()), "text", shown))
                .apiCall("subtitle".equals(kind) || "title".equals(kind) ? "showTitle(player, Title) for " + n : "sendActionBar(player, text) for " + n)
                .command("/title @a " + cmdKind + " " + json(text))
                .commandNote("subtitle".equals(kind) ? t(viewer, "entries.cmd-note.subtitle") : all ? "" : t(viewer, "entries.cmd-note.world"))
                .change("", n).build();
    }

    ActionResult broadcast(Player actor, String kind, String to, String typed, boolean confirmed) {
        String text = typed == null ? "" : LogLines.clean(typed).trim();
        if (text.isEmpty()) return ActionResult.failed(t(actor, "entries.refused.text"));
        if (text.length() > MAX_TEXT) text = text.substring(0, MAX_TEXT);
        if (!KINDS.contains(kind) || !TARGETS.contains(to)) return ActionResult.failed("?");
        String line = text;
        return run(actor, broadcastPreview(actor, kind, to, line), confirmed, "", () -> {
            var platform = plugin.core().compat().platform();
            Component c = Component.text(line);
            int sent = 0;
            for (Player p : receivers(actor, to)) {
                if (kind.equals("actionbar")) platform.sendActionBar(p, c);
                else platform.showTitle(p, Title.title(kind.equals("title") ? c : Component.empty(), kind.equals("subtitle") ? c : Component.empty(),
                        Title.Times.times(Duration.ofMillis(500), Duration.ofMillis(3500), Duration.ofMillis(1000))));
                sent++;
            }
            return ActionResult.ok(t(actor, "entries.done.broadcast", "count", sent), "", sent);
        });
    }
}
