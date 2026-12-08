package at.esoren.vystormcontrol;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/**
 * Every action of the menus for the home page (pure): its label key, where it lives (a World page or a player tile)
 * and the vanilla command words it is found by. Also the per-admin Recent and Favourites lists and their text form
 * (kept in Core's player data, see {@link FullMode#recent}).
 */
final class Catalog {
    enum Area { WORLD, PLAYER, SERVER }

    /**
     * @param id    catalog id, also the lang key {@code act.<id>}
     * @param area  World page or player page
     * @param page  World tab key, the {@link PlayerAction} name, or the {@link ServerPage} key
     * @param words vanilla command words (and common short forms) the search finds it by
     */
    record Entry(String id, Area area, String page, List<String> words) {
        PlayerAction action() { return area == Area.PLAYER && !page.equals("mute") ? PlayerAction.valueOf(page) : null; }
    }

    static final List<Entry> ALL = List.of(
            new Entry("world-rules", Area.WORLD, "rules", List.of("gamerule")),
            new Entry("world-time", Area.WORLD, "time", List.of("time")),
            new Entry("world-daylength", Area.WORLD, "time", List.of("daylength", "day length", "time rate", "time")),
            new Entry("world-moon", Area.WORLD, "time", List.of("moon", "phase", "moonphase", "full moon", "day", "time add")),
            new Entry("world-sleep", Area.WORLD, "time", List.of("sleep", "phantom", "phantoms", "insomnia", "playerssleepingpercentage", "players_sleeping_percentage", "bed")),
            new Entry("world-timesync", Area.WORLD, "time", List.of("sync", "same time", "all worlds", "timesync")),
            new Entry("world-weather", Area.WORLD, "weather", List.of("weather")),
            new Entry("world-weathercycle", Area.WORLD, "weather", List.of("weathercycle", "doweathercycle", "advance_weather", "thunder", "lock weather", "storm")),
            new Entry("world-weatherlength", Area.WORLD, "weather", List.of("weather length", "rain length", "thunder length", "weatherlength")),
            new Entry("world-lightning", Area.WORLD, "weather", List.of("lightning", "strike", "smite", "thunderbolt", "fire", "firetick", "dofiretick")),
            new Entry("world-difficulty", Area.WORLD, "difficulty", List.of("difficulty")),
            new Entry("world-border", Area.WORLD, "border", List.of("worldborder")),
            new Entry("world-spawn", Area.WORLD, "spawn", List.of("setworldspawn", "defaultgamemode")),
            new Entry("world-locate", Area.WORLD, "locate", List.of("locate", "locatebiome", "find")),
            new Entry("world-place", Area.WORLD, "locate", List.of("place", "structure")),
            new Entry("world-entities", Area.WORLD, "entities", List.of("kill", "killall", "clearlag", "butcher", "entities")),
            new Entry("world-log", Area.WORLD, "log", List.of("log")),
            new Entry("player-gamemode", Area.PLAYER, "GAMEMODE", List.of("gamemode", "gm")),
            new Entry("player-goto", Area.PLAYER, "GOTO", List.of("tp", "teleport")),
            new Entry("player-bring", Area.PLAYER, "BRING", List.of("tp", "teleport", "tphere")),
            new Entry("player-spectate", Area.PLAYER, "SPECTATE", List.of("spectate")),
            new Entry("player-spawnpoint", Area.PLAYER, "SPAWNPOINT", List.of("spawnpoint")),
            new Entry("player-tp-spot", Area.PLAYER, "TP_SPOT", List.of("tp", "teleport", "tppos", "coordinates")),
            new Entry("player-tp-spawn", Area.PLAYER, "TP_SPAWN", List.of("tp", "teleport", "spawn")),
            new Entry("player-spread", Area.PLAYER, "SPREAD", List.of("spreadplayers", "spread")),
            new Entry("player-transfer", Area.PLAYER, "TRANSFER", List.of("transfer", "server", "send")),
            new Entry("player-give", Area.PLAYER, "GIVE", List.of("give", "item", "i")),
            new Entry("player-effect", Area.PLAYER, "EFFECT", List.of("effect", "potion")),
            new Entry("player-enchant", Area.PLAYER, "ENCHANT", List.of("enchant")),
            new Entry("player-attribute", Area.PLAYER, "ATTRIBUTE", List.of("attribute")),
            new Entry("player-summon", Area.PLAYER, "SUMMON", List.of("summon", "spawnmob")),
            new Entry("player-xp", Area.PLAYER, "XP", List.of("xp", "experience", "level")),
            new Entry("player-recipes", Area.PLAYER, "RECIPES", List.of("recipe")),
            new Entry("player-advancements", Area.PLAYER, "ADVANCEMENTS", List.of("advancement")),
            new Entry("player-clear", Area.PLAYER, "CLEAR", List.of("clear")),
            new Entry("player-kill", Area.PLAYER, "KILL", List.of("kill")),
            new Entry("moderation-kick", Area.PLAYER, "KICK", List.of("kick")),
            new Entry("moderation-ban", Area.PLAYER, "BAN", List.of("ban", "tempban")),
            new Entry("moderation-unban", Area.PLAYER, "UNBAN", List.of("pardon", "unban")),
            new Entry("moderation-whitelist", Area.PLAYER, "WHITELIST", List.of("whitelist")),
            new Entry("moderation-mute", Area.PLAYER, "mute", List.of("mute")),
            new Entry("server-whitelist", Area.SERVER, "whitelist", List.of("whitelist")),
            new Entry("server-bans", Area.SERVER, "bans", List.of("banlist", "pardon", "pardon-ip", "ban-ip")),
            new Entry("server-saves", Area.SERVER, "saves", List.of("save-all", "save-on", "save-off", "autosave")),
            new Entry("server-datapacks", Area.SERVER, "datapacks", List.of("datapack")),
            new Entry("server-tick", Area.SERVER, "tick", List.of("tick", "freeze", "sprint")),
            new Entry("server-forceload", Area.SERVER, "forceload", List.of("forceload", "chunk")),
            new Entry("server-idle", Area.SERVER, "info", List.of("setidletimeout", "idle", "afk")),
            new Entry("server-info", Area.SERVER, "info", List.of("seed", "version", "list")),
            new Entry("server-functions", Area.SERVER, "functions", List.of("function", "schedule", "mcfunction")),
            new Entry("server-broadcast", Area.SERVER, "broadcast", List.of("title", "actionbar", "subtitle", "broadcast")));

    static final int RECENT = 10, FAVOURITES = 12;

    private Catalog() {}

    static Entry byId(String id) {
        for (Entry e : ALL) if (e.id().equals(id)) return e;
        return null;
    }

    /** The catalog entry an action of the log belongs to (World actions by their id, player actions by theirs), or null. */
    static Entry ofAction(String actionId) {
        String id = switch (actionId == null ? "" : actionId) {
            case WorldActions.RULE -> "world-rules";
            case WorldActions.TIME, WorldActions.CLOCK -> "world-time";
            case WorldActions.WEATHER, DurationActions.WEATHER_TIME -> "world-weather";
            case SkyActions.DAY, SkyActions.MOON, SkyActions.STEP -> "world-moon";
            case SkyActions.ALL_TIME, SkyActions.SYNC -> "world-timesync";
            case SkyActions.THUNDER, SkyActions.LOCK -> "world-weathercycle";
            case SkyActions.LENGTHS -> "world-weatherlength";
            case SkyActions.LIGHTNING -> "world-lightning";
            case DurationActions.DAY_LENGTH -> "world-daylength";
            case WorldActions.DIFFICULTY -> "world-difficulty";
            case WorldActions.BORDER_SIZE, WorldActions.BORDER_CENTER, WorldActions.BORDER_WARNING, WorldActions.BORDER_DAMAGE -> "world-border";
            case WorldActions.SPAWN, WorldActions.DEFAULT_GAME_MODE -> "world-spawn";
            case WorldTools.LOCATE, WorldTools.LOCATE_TP -> "world-locate";
            case WorldTools.PLACE -> "world-place";
            case WorldTools.ENTITIES -> "world-entities";
            default -> {
                for (PlayerAction a : PlayerAction.values()) if (a.id.equals(actionId)) yield a.id.replace('.', '-');
                ServerAction s = ServerAction.byId(actionId);
                yield s == null ? null : serverEntry(s);
            }
        };
        return id == null ? null : byId(id);
    }

    /** The catalog entry of a Server menu action. */
    static String serverEntry(ServerAction a) {
        return switch (a) {
            case WHITELIST_SWITCH, WHITELIST_ENFORCE, WHITELIST_ADD, WHITELIST_REMOVE -> "server-whitelist";
            case BAN_PARDON, BAN_EXPIRY, IP_PARDON, IP_EXPIRY -> "server-bans";
            case SAVE_ALL, AUTOSAVE_ON, AUTOSAVE_OFF -> "server-saves";
            case DATAPACK -> "server-datapacks";
            case TICK_FREEZE, TICK_STEP, TICK_RATE, TICK_SPRINT -> "server-tick";
            case FORCELOAD_ADD, FORCELOAD_AREA, FORCELOAD_REMOVE, FORCELOAD_CLEAR -> "server-forceload";
            case IDLE -> "server-idle";
            case FUNCTION_RUN, FUNCTION_SCHEDULE -> "server-functions";
            case BROADCAST -> "server-broadcast";
        };
    }

    /**
     * Entries whose label (viewer's language or English), id or command word contains the query; a word that starts
     * with it ranks first. An empty query gives nothing (the page shows Favourites and Recent then).
     */
    static List<Entry> search(String query, List<Entry> from, Function<Entry, String> label, Function<Entry, String> english) {
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        if (q.startsWith("/")) q = q.substring(1);
        if (q.isEmpty()) return List.of();
        List<Entry> first = new ArrayList<>(), rest = new ArrayList<>();
        for (Entry e : from) {
            boolean word = false, any = false;
            for (String w : e.words()) { if (w.startsWith(q)) word = true; if (w.contains(q)) any = true; }
            String l = lower(label.apply(e)), en = lower(english.apply(e));
            if (l.startsWith(q) || en.startsWith(q)) word = true;
            if (l.contains(q) || en.contains(q) || e.id().contains(q)) any = true;
            if (word) first.add(e); else if (any) rest.add(e);
        }
        first.addAll(rest);
        return first;
    }

    private static String lower(String s) { return s == null ? "" : s.toLowerCase(Locale.ROOT); }

    // ---- Recent and Favourites

    /**
     * One use of an action: the catalog id and its target (world name, or the player's UUID with the name shown).
     * Favourites keep only the id (target empty).
     */
    record Used(String id, String target, String name) {
        Used {
            target = target == null ? "" : target;
            name = name == null ? "" : name;
        }
    }

    /** Puts {@code used} first, drops an older use of the same action and target, keeps at most {@code max}. */
    static List<Used> push(List<Used> list, Used used, int max) {
        List<Used> out = new ArrayList<>();
        out.add(used);
        for (Used u : list) if (out.size() < max && !(u.id().equals(used.id()) && u.target().equals(used.target()))) out.add(u);
        return out;
    }

    /** Adds the id when missing, removes it when there; at most {@link #FAVOURITES}. */
    static List<Used> toggle(List<Used> favourites, String id) {
        List<Used> out = new ArrayList<>();
        boolean had = false;
        for (Used u : favourites) { if (u.id().equals(id)) had = true; else out.add(u); }
        if (!had && out.size() < FAVOURITES) out.add(new Used(id, "", ""));
        return out;
    }

    static boolean has(List<Used> list, String id) {
        for (Used u : list) if (u.id().equals(id)) return true;
        return false;
    }

    /** One line per use, three tab-separated fields; tabs and line breaks in names are dropped. */
    static String encode(List<Used> list) {
        StringBuilder b = new StringBuilder();
        for (Used u : list) {
            if (!b.isEmpty()) b.append('\n');
            b.append(clean(u.id())).append('\t').append(clean(u.target())).append('\t').append(clean(u.name()));
        }
        return b.toString();
    }

    /** Reads {@link #encode}; unknown action ids and broken lines are skipped. */
    static List<Used> decode(String text, int max) {
        List<Used> out = new ArrayList<>();
        if (text == null || text.isEmpty()) return out;
        for (String line : text.split("\n")) {
            String[] f = line.split("\t", -1);
            if (f.length != 3 || byId(f[0]) == null || out.size() >= max) continue;
            out.add(new Used(f[0], f[1], f[2]));
        }
        return out;
    }

    private static String clean(String s) {
        StringBuilder out = new StringBuilder(s.length());
        for (char c : s.toCharArray()) if (c != '\t' && c != '\n' && c != '\r' && !LogLines.unsafe(c)) out.append(c);
        return out.length() > 64 ? out.substring(0, 64) : out.toString();
    }
}
