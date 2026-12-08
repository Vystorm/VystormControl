package at.esoren.vystormcontrol.difficulty;

import Vystorm.vystorm_core.commands.Arg;
import Vystorm.vystorm_core.commands.CommandSpec;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.bukkit.entity.Player;

/** Personal profiles under /vdifficulty, with optional legacy /difficulty routing. */
final class DifficultyCommands {
    private DifficultyCommands() {}

    private static List<String> ids(DifficultyPart p) { return p == null || p.profiles == null ? List.of() : p.profiles.ids(); }

    private static List<String> starting(List<String> all, String prefix) {
        String pre = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        return all.stream().filter(s -> s.toLowerCase(Locale.ROOT).startsWith(pre)).toList();
    }

    static CommandSpec spec(DifficultyPart p, String label, String... aliases) {
        return CommandSpec.command(label).aliases(aliases).lang(PartLang.key("commands.difficulty"))
                .arg(Arg.greedy("args").optional().suggests((ctx, prefix) -> {
                    List<String> out = new ArrayList<>(ids(p));
                    if (label.equals("difficulty") && (!(ctx.sender() instanceof Player) || ctx.sender().hasPermission(DifficultyPart.VANILLA_PERMISSION)))
                        for (String v : DifficultyPart.VANILLA_NAMES) if (!out.contains(v)) out.add(v);
                    return starting(out, prefix);
                }))
                .executes(ctx -> { if (label.equals("vdifficulty")) p.personalRoot(ctx.sender(), ctx.input("args")); else p.root(ctx.sender(), ctx.input("args")); })
                .sub("set", s -> s.permission(DifficultyPart.USE).arg(Arg.word("profile").suggests((ctx, prefix) -> starting(ids(p), prefix)))
                        .arg(Arg.playerName("player").optional())
                        .executes(ctx -> p.set(ctx.sender(), ctx.get("profile"), ctx.input("player"))))
                .sub("notices", s -> s.playerOnly().permission(DifficultyPart.USE).executes(ctx -> p.mute(ctx.player())))
                .sub("follow", s -> s.playerOnly().permission(DifficultyPart.USE).executes(ctx -> p.followWorld(ctx.player())))
                .sub("keepinventory", s -> s.permission(DifficultyPart.KEEP).arg(Arg.bool("state")).arg(Arg.playerName("player").optional())
                        .executes(ctx -> p.keep(ctx.sender(), ctx.<Boolean>get("state"), ctx.input("player"))))
                .sub("info", s -> s.arg(Arg.playerName("player").optional()).executes(ctx -> p.info(ctx.sender(), ctx.input("player"))))
                .sub("menu", s -> s.playerOnly().permission(DifficultyPart.USE).executes(ctx -> p.menu(ctx.player())))
                .sub("simulate", s -> s.arg(Arg.word("profile").suggests((ctx, prefix) -> starting(ids(p), prefix)))
                        .executes(ctx -> p.simulate(ctx.sender(), ctx.get("profile"))))
                .sub("admin", s -> s.playerOnly().permission(DifficultyPart.ADMIN).executes(ctx -> p.admin(ctx.player())))
                .sub("world", s -> s.permission(DifficultyPart.ADMIN).arg(Arg.word("world").suggests((ctx, prefix) -> {
                            return starting(p == null ? List.of(WorldSettings.DEFAULT) : p.worldNames(), prefix);
                        }))
                        .arg(Arg.word("action").optional().suggests(List.of("info", "base", "allow", "deny", "keepinventory")))
                        .arg(Arg.word("value").optional().suggests((ctx, prefix) -> {
                            List<String> choices = new ArrayList<>();
                            switch (String.valueOf(ctx.input("action")).toLowerCase(Locale.ROOT)) {
                                case "keepinventory" -> choices.addAll(List.of("on", "off"));
                                case "allow", "deny" -> { choices.add("all"); choices.addAll(ids(p)); }
                                case "base" -> choices.addAll(ids(p));
                            }
                            return starting(choices, prefix);
                        }))
                        .arg(Arg.word("mode").optional().suggests((ctx, prefix) -> "keepinventory".equalsIgnoreCase(ctx.input("action"))
                                ? starting(List.of("full", "hotbar-armour", "percent"), prefix) : List.of()))
                        .arg(Arg.greedy("percent").optional().suggests((ctx, prefix) -> "keepinventory".equalsIgnoreCase(ctx.input("action"))
                                ? starting(List.of("0", "25", "50", "75", "100"), prefix) : List.of()))
                        .executes(ctx -> p.worldCommand(ctx.sender(), ctx.get("world"), ctx.input("action"), java.util.stream.Stream.of(ctx.input("value"), ctx.input("mode"), ctx.input("percent")).filter(java.util.Objects::nonNull).collect(java.util.stream.Collectors.joining(" ")))))
                .sub("profile", s -> s.permission(DifficultyPart.ADMIN)
                        .sub("list", c -> c.executes(ctx -> p.profileList(ctx.sender())))
                        .sub("show", c -> c.arg(Arg.word("profile").suggests((ctx, prefix) -> starting(ids(p), prefix))).executes(ctx -> p.profileShow(ctx.sender(), ctx.get("profile"))))
                        .sub("create", c -> c.arg(Arg.word("id")).arg(Arg.word("from").optional().suggests((ctx, prefix) -> starting(ids(p), prefix)))
                                .executes(ctx -> p.profileCreate(ctx.sender(), ctx.get("id"), ctx.input("from"))))
                        .sub("copy", c -> c.arg(Arg.word("from").suggests((ctx, prefix) -> starting(ids(p), prefix))).arg(Arg.word("id"))
                                .executes(ctx -> p.profileCreate(ctx.sender(), ctx.get("id"), ctx.get("from"))))
                        .sub("delete", c -> c.arg(Arg.word("profile").suggests((ctx, prefix) -> starting(ids(p), prefix))).arg(Arg.word("confirm-id").optional().suggests((ctx, prefix) -> starting(List.of(ctx.input("profile")), prefix)))
                                .executes(ctx -> p.requestDelete(ctx.sender(), ctx.get("profile"), ctx.input("confirm-id"), () -> {})))
                        .sub("set", c -> c.arg(Arg.word("profile").suggests((ctx, prefix) -> starting(ids(p), prefix)))
                                .arg(Arg.word("key").suggests((ctx, prefix) -> starting(java.util.stream.Stream.concat(java.util.stream.Stream.of("name", "order", "level", "icon"), java.util.Arrays.stream(Setting.values()).map(x -> x.key)).toList(), prefix)))
                                .arg(Arg.word("value").suggests((ctx, prefix) -> {
                                    Setting setting = Setting.byKey(ctx.input("key"));
                                    if (setting == null) return List.of();
                                    return starting(setting.flag ? List.of("true", "false") : List.of(Double.toString(setting.min), Double.toString(setting.max)), prefix);
                                }))
                                .executes(ctx -> p.profileSet(ctx.sender(), ctx.get("profile"), ctx.get("key"), ctx.get("value")))))
                .sub("cleanup", s -> s.permission(DifficultyPart.ADMIN).executes(ctx -> p.cleanup(ctx.sender())))
                .sub("reload", s -> s.permission(DifficultyPart.ADMIN).executes(ctx -> p.reload(ctx.sender())))
                .build();
    }
}
