package at.esoren.vystormcontrol.difficulty;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.TreeSet;

/**
 * Which inventory slots a player keeps on death. Slot numbers are those of the player inventory: 0-8 hotbar, 9-35
 * main, 36-39 armour, 40 off hand. Pure: the event handler maps the inventory to {@link Slot}s and applies the plan.
 */
final class DeathLoss {
    static final int OFF_HAND = 40;

    /** One non-empty slot; {@code candidate} = its item is still in the event's drops (no other plugin claimed it). */
    record Slot(int index, boolean candidate) {}

    record Rules(boolean hotbar, boolean armour, int percent, int xpPercent) {
        static final Rules NONE = new Rules(false, false, 0, 0), ALL = new Rules(true, true, 100, 100);

        Rules {
            percent = Math.max(0, Math.min(100, percent));
            xpPercent = Math.max(0, Math.min(100, xpPercent));
        }

        static Rules of(Profile p) {
            return new Rules(p.flag(Setting.KEEP_HOTBAR), p.flag(Setting.KEEP_ARMOUR), (int) Math.round(p.get(Setting.KEEP_PERCENT)),
                    (int) Math.round(p.get(Setting.XP_KEEP_PERCENT)));
        }

        /** Each part kept when either rule keeps it. */
        Rules or(Rules other) {
            return new Rules(hotbar || other.hotbar, armour || other.armour, Math.max(percent, other.percent), Math.max(xpPercent, other.xpPercent));
        }

        boolean keepsNothing() { return !hotbar && !armour && percent == 0 && xpPercent == 0; }

        boolean keepsAll() { return hotbar && armour && percent >= 100; }
    }

    enum KeepMode { FULL, HOTBAR_ARMOUR, PERCENT;
        static KeepMode parse(String text) {
            if (text == null) return FULL;
            return switch (text.trim().toLowerCase(Locale.ROOT).replace('_', '-')) {
                case "hotbar-armour", "hotbar-armor", "hotbar" -> HOTBAR_ARMOUR;
                case "percent" -> PERCENT;
                default -> FULL;
            };
        }
        String id() { return name().toLowerCase(Locale.ROOT).replace('_', '-'); }

        /** What the player's keep-inventory option keeps in this mode. */
        Rules rules(int percent) {
            return switch (this) {
                case FULL -> Rules.ALL;
                case HOTBAR_ARMOUR -> new Rules(true, true, 0, 0);
                case PERCENT -> new Rules(false, false, percent, percent);
            };
        }
    }

    /** Kept: stay in the inventory, leave the drops. Lost: leave the inventory (lost candidates stay in the drops). */
    record Plan(TreeSet<Integer> kept, TreeSet<Integer> lost) {
        boolean keepsAny() { return !kept.isEmpty(); }
    }

    private DeathLoss() {}

    static boolean hotbar(int index) { return index >= 0 && index <= 8 || index == OFF_HAND; }

    static boolean armour(int index) { return index >= 36 && index <= 39; }

    static Plan plan(List<Slot> slots, Rules rules, long seed) {
        TreeSet<Integer> kept = new TreeSet<>(), lost = new TreeSet<>();
        List<Integer> others = new ArrayList<>();
        for (Slot slot : slots) {
            if (!slot.candidate()) { lost.add(slot.index()); continue; }
            if (rules.hotbar() && hotbar(slot.index()) || rules.armour() && armour(slot.index())) kept.add(slot.index());
            else others.add(slot.index());
        }
        int keep = (int) Math.round(others.size() * rules.percent() / 100.0);
        Collections.sort(others);
        Collections.shuffle(others, new Random(seed));
        for (int i = 0; i < others.size(); i++) (i < keep ? kept : lost).add(others.get(i));
        return new Plan(kept, lost);
    }

    /** The seed of a death: fixed for a player and a death count, so a test can predict it. */
    static long seed(java.util.UUID player, int deaths) { return player.getMostSignificantBits() ^ player.getLeastSignificantBits() ^ (31L * deaths); }
}
