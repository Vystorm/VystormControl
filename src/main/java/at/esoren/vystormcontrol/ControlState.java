package at.esoren.vystormcontrol;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Menu state per admin (pure; server thread): chosen world and page, search, category, "changed only", the selected
 * rule, pending rule changes per world, weather duration, the border fields, a notice line, favourites and recent rules.
 * Favourites are saved by the plugin ({@code data/favourites.yml}); the rest lives until the admin leaves.
 */
final class ControlState {
    static final int RECENT = 10;

    static final class View {
        String world, page = "rules", search = "", category = "all", selected, notice;
        boolean changedOnly;
        int weatherSeconds = 600;
        /** Weather page: lightning with damage and fire (strikeLightning) or only the flash (0.5.0). */
        boolean lightningDamage = true;
        double borderSize = -1;
        /** Chest confirm: the action that asked, and until when a second click confirms it. */
        String confirmToken;
        long confirmUntil;

        /** True when this click confirms the same token within its time; otherwise arms the token for 10 s. */
        boolean confirm(String token, long now) {
            if (token.equals(confirmToken) && now <= confirmUntil) { confirmToken = null; return true; }
            confirmToken = token;
            confirmUntil = now + 10_000;
            return false;
        }
        long borderSeconds;
        /** Home page: the action search. */
        String homeSearch = "";
        /** Player page: the target, the open form (see {@link PlayerAction#form}) and its fields. */
        org.bukkit.Location spectateOrigin;
        org.bukkit.GameMode spectateMode;
        UUID recipeTarget;
        Set<org.bukkit.NamespacedKey> recipeUndo = Set.of();
        UUID target;
        String targetName, form, kickReason = "", banReason = "", banDuration = "1d", grant = "all";
        int xpLevels = -1;
        /**
         * Player page, 0.4.0 forms: what Core's item or registry picker chose (an id, its English name and translation
         * key) and the values with it; attributes: the chosen attribute and the typed base value; summon: where.
         */
        Pick give, effect, enchant, summon;
        org.bukkit.inventory.ItemStack giveItem;
        int giveAmount = 1, effectLevel = 1, effectSeconds = 30, enchantLevel = 1;
        String attribute = "max_health", summonAt = "me";
        double attributeValue = Double.NaN;

        /** A choice of Core's picker as plain values (Control keeps no Core 0.74.0 type in its state). */
        record Pick(String id, String name, String key) {}
        /** An action chosen on the home page before the player picker: its form opens on the player page. */
        String nextForm;
        /** The player picker chose someone (its return opens that page). */
        boolean picked;
        /**
         * Server menu: the page, its search, the open form ({@code expiry}, {@code ip-expiry}, {@code tick-step},
         * {@code tick-rate}, {@code tick-sprint}, {@code idle}) with the row it is about, and the form fields.
         */
        String serverPage = "whitelist", serverSearch = "", serverForm, formKey, expiry = "1d", forceWorld;
        String forceFilter = "";
        int forcePage, forcePages;
        List<int[]> chunkPage(List<int[]> chunks, int size) {
            String filter = forceFilter.trim().replaceAll("[,\\s]+", " ");
            List<int[]> matches = chunks.stream().filter(c -> (c[0] + " " + c[1]).contains(filter)).toList();
            forcePages = Math.max(1, (matches.size() + size - 1) / size);
            forcePage = Math.clamp(forcePage, 0, forcePages - 1);
            int start = forcePage * size;
            return matches.subList(start, Math.min(start + size, matches.size()));
        }

        int tickSteps = 20, sprintTicks = 1200, idleMinutes = -1;
        double tickRate = 20;
        /** The whitelist's "add" picker chose someone (its return reopens the page). */
        boolean serverPicked;

        /** Opens a Server menu form (or closes it when it is already open for the same row). */
        void serverForm(String form, String key) {
            boolean same = form != null && form.equals(serverForm) && java.util.Objects.equals(key, formKey);
            serverForm = same ? null : form;
            formKey = same ? null : key;
        }
        /** The 0.5.0 entries (teleport to a spot, spread, transfer, Locate, Entities, Functions, Broadcast). */
        final EntryState entries = new EntryState();
        final Map<String, Map<String, Object>> pending = new LinkedHashMap<>();
        final Set<String> favourites = new LinkedHashSet<>();
        final List<String> recent = new ArrayList<>();

        Map<String, Object> pending(String w) { return pending.computeIfAbsent(w, k -> new LinkedHashMap<>()); }

        /** Shows another player: the form and its typed fields belong to the old one and are dropped. */
        void target(UUID id, String name) {
            if (id != null && !id.equals(target)) {
                form = null; kickReason = ""; banReason = ""; banDuration = "1d"; grant = "all"; xpLevels = -1;
                give = null; giveItem = null; giveAmount = 1; effect = null; enchant = null; summon = null; summonAt = "me"; attributeValue = Double.NaN;
            }
            target = id;
            targetName = name;
        }

        /** Remembers a rule change: pending when it differs from the value now, dropped when it is back at the value now. */
        void stage(String w, String rule, Object now, Object value) {
            Map<String, Object> p = pending(w);
            if (value == null || value.equals(now)) p.remove(rule); else p.put(rule, value);
            selected = rule;
        }

        void used(String rule) {
            recent.remove(rule);
            recent.addFirst(rule);
            while (recent.size() > RECENT) recent.removeLast();
        }

        boolean toggleFavourite(String rule) {
            if (favourites.remove(rule)) return false;
            favourites.add(rule);
            return true;
        }
    }

    private final Map<UUID, View> views = new ConcurrentHashMap<>();
    private volatile Map<UUID, List<String>> saved = Map.of();

    /** Saved favourites; a view starts with them. */
    void favourites(Map<UUID, List<String>> favourites) { saved = favourites; }

    View of(UUID id) {
        return views.computeIfAbsent(id, k -> {
            View v = new View();
            v.favourites.addAll(saved.getOrDefault(k, List.of()));
            return v;
        });
    }

    /** The view if the admin has one (does not create one). */
    View peek(UUID id) { return views.get(id); }

    void forget(UUID id) { views.remove(id); }
}
