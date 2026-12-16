package at.esoren.vystormcontrol;

import Vystorm.vystorm_core.commands.Arg;
import Vystorm.vystorm_core.commands.CommandSpec;
import java.util.List;
import java.util.Locale;
import org.bukkit.Bukkit;
import org.bukkit.World;

/**
 * {@code /vcontrol}: opens the home page ({@code /vcontrol world [world]} the World page of that world,
 * {@code /vcontrol player [name]} the page of a player, {@code /vcontrol server [page]} the Server menu),
 * {@code /vcontrol log [filter...] [page]} reads the log (also from the console), {@code /vcontrol reload}.
 * No bare {@code /control}: other plugins use that label. There is no command tree for the actions themselves: every
 * action has its vanilla command, which "copy as command" shows.
 */
final class ControlCommands {
    private ControlCommands() {}

    static CommandSpec spec(FullMode p) {
        return CommandSpec.command("vcontrol").lang("commands.vcontrol")
                .executes(ctx -> p.openHome(ctx.sender()))
                .sub("world", s -> s.arg(Arg.word("world").optional().suggests((ctx, prefix) -> worlds(prefix)))
                        .executes(ctx -> p.openMenu(ctx.sender(), ctx.input("world"))))
                .sub("player", s -> s.arg(Arg.word("player").optional().suggests((ctx, prefix) -> players(prefix)))
                        .executes(ctx -> p.openPlayer(ctx.sender(), ctx.input("player"))))
                .sub("server", s -> s.arg(Arg.word("page").optional().suggests((ctx, prefix) -> pages(prefix)))
                        .executes(ctx -> p.openServer(ctx.sender(), ctx.input("page"))))
                .sub("inventory", s -> s.arg(Arg.word("player").suggests((ctx, prefix) -> players(prefix)))
                        .arg(Arg.word("which").optional().suggests(List.of("inventory", "ender")))
                        .executes(ctx -> p.openInventory(ctx.sender(), ctx.input("player"), ctx.input("which"))))
                .sub("log", s -> s.arg(Arg.greedy("filter").optional())
                        .executes(ctx -> p.showLog(ctx.sender(), ctx.input("filter"))))
                .sub("reload", s -> s.executes(ctx -> p.reload(ctx.sender())))
                .build();
    }

    static List<String> players(String prefix) {
        String pre = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        return Bukkit.getOnlinePlayers().stream().map(org.bukkit.entity.Player::getName).filter(n -> n.toLowerCase(Locale.ROOT).startsWith(pre)).sorted().toList();
    }

    static List<String> pages(String prefix) {
        String pre = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        return java.util.Arrays.stream(ServerPage.values()).map(ServerPage::key).filter(k -> k.startsWith(pre)).toList();
    }

    static List<String> worlds(String prefix) {
        String pre = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        return Bukkit.getWorlds().stream().map(World::getName).filter(n -> n.toLowerCase(Locale.ROOT).startsWith(pre)).toList();
    }
}
