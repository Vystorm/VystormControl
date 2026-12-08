package at.esoren.vystormcontrol;

import java.util.List;
import java.util.Locale;

/**
 * The actions of the player page with their own node and the vanilla node(s) of the matching command. A tile is shown
 * only with all of them (the family rule of {@code missing}: a node that is set decides, also for an op; one that is
 * not set counts for ops only). op/deop is never an action. Give, effects, enchant and summon use Core's item and
 * registry pickers (0.74.0); on an older Core the tiles that need them are hidden.
 */
enum PlayerAction {
    GAMEMODE("player.gamemode", null, false, true, "vystormcontrol.player.gamemode", "minecraft.command.gamemode"),
    GOTO("player.goto", null, false, true, "vystormcontrol.player.teleport", "minecraft.command.teleport"),
    BRING("player.bring", null, false, true, "vystormcontrol.player.teleport", "minecraft.command.teleport"),
    /** The admin's own game mode becomes spectator first, so it needs the game-mode node as well. */
    SPECTATE("player.spectate", null, false, true, "vystormcontrol.player.spectate", "minecraft.command.spectate", "minecraft.command.gamemode"),
    SPAWNPOINT("player.spawnpoint", "spawn", false, true, "vystormcontrol.player.spawnpoint", "minecraft.command.spawnpoint"),
    /** 0.5.0: to a typed or picked spot in any world. */
    TP_SPOT("player.tp-spot", "spot", false, true, "vystormcontrol.player.teleport", "minecraft.command.teleport"),
    /** 0.5.0: to the spawn of the world the player is in (acts at once). */
    TP_SPAWN("player.tp-spawn", null, false, true, "vystormcontrol.player.teleport", "minecraft.command.teleport"),
    /** 0.5.0: several players around a centre (vanilla /spreadplayers, which has no API); always asks. */
    SPREAD("player.spread", "spread", true, true, "vystormcontrol.player.spreadplayers", "minecraft.command.spreadplayers"),
    /** 0.5.0: to another server of the config list transfer.targets (vanilla transfer packet); always asks. */
    TRANSFER("player.transfer", "transfer", true, true, "vystormcontrol.player.transfer", "minecraft.command.transfer"),
    /** Core's item picker (0.74.0, capability item-picker); more than 10 stacks ask once more. */
    GIVE("player.give", "give", false, true, "vystormcontrol.player.give", "minecraft.command.give"),
    /** Active effects with remove and clear; adding needs Core's registry picker. */
    EFFECT("player.effect", "effects", false, true, "vystormcontrol.player.effect", "minecraft.command.effect"),
    /** The item in the target's main hand: its enchantments with remove; adding needs Core's registry picker. */
    ENCHANT("player.enchant", "enchant", false, true, "vystormcontrol.player.enchant", "minecraft.command.enchant"),
    XP("player.xp", "xp", false, true, "vystormcontrol.player.xp", "minecraft.command.xp"),
    /** Base values of the common attributes. */
    ATTRIBUTE("player.attribute", "attributes", false, true, "vystormcontrol.player.attribute", "minecraft.command.attribute"),
    /** One entity at the admin's or the target's position (Core's registry picker); never a mass action. */
    SUMMON("player.summon", "summon", false, true, "vystormcontrol.player.summon", "minecraft.command.summon"),
    RECIPES("player.recipes", "recipes", false, true, "vystormcontrol.player.recipe", "minecraft.command.recipe"),
    ADVANCEMENTS("player.advancements", "advancements", false, true, "vystormcontrol.player.advancement", "minecraft.command.advancement"),
    CLEAR("player.clear", "clear", true, true, "vystormcontrol.player.clear", "minecraft.command.clear"),
    KILL("player.kill", "kill", true, true, "vystormcontrol.player.kill", "minecraft.command.kill"),
    KICK("moderation.kick", "kick", true, true, "vystormcontrol.moderation.kick", "minecraft.command.kick"),
    BAN("moderation.ban", "ban", true, false, "vystormcontrol.moderation.ban", "minecraft.command.ban"),
    UNBAN("moderation.unban", null, false, false, "vystormcontrol.moderation.pardon", "minecraft.command.pardon"),
    WHITELIST("moderation.whitelist", null, false, false, "vystormcontrol.moderation.whitelist", "minecraft.command.whitelist");

    /** Action id in the log (and in the action preview). */
    final String id;
    /** The small form this tile opens, or null when it acts at once. */
    final String form;
    /** Always asks once more (checked by Core's runner on the server, not only in the screen). */
    final boolean danger;
    /** Needs the target online. */
    final boolean online;
    final List<String> nodes;

    PlayerAction(String id, String form, boolean danger, boolean online, String... nodes) {
        this.id = id;
        this.form = form;
        this.danger = danger;
        this.online = online;
        this.nodes = List.of(nodes);
    }

    String key() { return name().toLowerCase(Locale.ROOT); }

    /** The actions of 0.4.0 keep their texts under {@code items.} (form title, Run label). */
    boolean items() { return this == GIVE || this == EFFECT || this == ENCHANT || this == ATTRIBUTE || this == SUMMON; }

    /** The actions of 0.5.0 keep their texts under {@code entries.} and their forms in {@link MoveForms}. */
    boolean entries() { return this == TP_SPOT || this == TP_SPAWN || this == SPREAD || this == TRANSFER; }

    /** Lang key prefix of this action's form texts. */
    String texts() { return items() ? "items." : entries() ? "entries." : "player."; }

    /** The action whose form this is, or null. */
    static PlayerAction ofForm(String form) {
        if (form == null) return null;
        for (PlayerAction a : values()) if (form.equals(a.form)) return a;
        return null;
    }

    static final String GROUP_PLAYER = "vystormcontrol.player.*", GROUP_MODERATION = "vystormcontrol.moderation.*";
}
