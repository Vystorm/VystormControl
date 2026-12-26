# Vystorm Control

Free plugin for Paper 1.20.6 to 26.x, Purpur and Spigot 26.x, Java 21 or newer. Admin menus for things that are
long commands in vanilla Minecraft. It needs [Vystorm Core](https://vystorm.net) 0.91.0 or newer with the required capabilities to start the admin menus. It also runs on Folia; there spreading players, spectating a player, whole-world entity counts and removal, and the mob cleanup are not available (they would touch many regions at once).

`/vcontrol` (also in `/vadmin` and in `/vmenu` under Admin) opens the **home page**: World, Players and Server,
a search over every action by its name and by the vanilla command word (`tp`, `ban`, `gamerule`, `forceload` ...),
your favourite actions and your last 10 actions with the same player or world.

The **player page** (Players, `/vcontrol player <name>`, or sneak and right-click a player and choose "Admin
actions") shows the player's head, game mode, op state, health, food, level, position, world, spawn point, first
join and effects, and has:

- **Game mode**: survival, creative, adventure, spectator (acts at once).
- **Move**: go to the player, bring the player here, spectate, set the player's spawn point to where you stand.
- **Items and effects**: give item (Vystorm Core's item picker with search, amount, your own inventory; more than 10
  stacks ask once more; what does not fit drops at the player's feet, like vanilla `/give`), effects (the active
  ones with remove and clear all, add one with level and duration through Core's effect picker), enchant the item in
  the player's main hand (only enchantments that fit the item, up to their normal maximum, never two that exclude each
  other; remove one), XP level, all or no recipes, all or no advancements, clear items (with the count), kill.
- In the player card: **attributes** (base value of max health, movement speed, attack damage, attack speed, armour,
  knockback resistance, scale and block reach, with default and the value with items and effects) and **summon** one
  entity at your position or at the player's (Core's entity picker; never more than one per run, and no entity
  removal).
- **Moderation**: kick with a reason; ban with a reason for 1 hour, 1 day, 7 days or forever through the server's
  own ban list (so `/pardon` and `banned-players.json` see it; vanilla `/ban` has no duration); unban; whitelist on
  or off; Mute when Vystorm Chat is installed (it opens Chat's mute page, Control has no mute of its own).
- A small form for the chosen tile with what will run and the vanilla command, and a bottom bar with the last action
  on this player, Copy as command, Cancel and Run. Kick, ban, clear and kill always ask once more, checked on the
  server.

Offline players can be banned, unbanned and whitelisted, and their inventory and ender chest can be seen; the other tiles need the player online.

**Inventory view** (`vystormcontrol.player.inventory`, op): the player page has an Inventory button, and
`/vcontrol inventory NAME [ender]` opens the same view. It is read only: nothing can be taken, moved or changed. An
online player is shown as he is now; for an offline player Control shows the copy it saved when he left (switch
`inventory-copies`, on; files in `plugins/VystormControl/data/inventories`). Players who have not left since the
switch was on have no copy yet.

Give item, adding an
effect or an enchantment and summon need Vystorm Core 0.74.0 or newer (its item and registry pickers); on an older Core
those tiles and buttons are hidden and everything else works. Op and deop are never offered.

Item, effect and enchantment names show in each admin's own language on Vystorm Screens (the game translates them);
the search of the pickers works with the English name and the id, because Control and Core ship none of the game's
texts.

The **World menu** (`/vcontrol world [world]`, or World on the home page):

- **Game rules** of every world: search, categories (Mobs, Spawning, Player, Drops, World, Chat, Other), favourites,
  recent rules, "changed only", a switch or number field per rule with its range, the default, the value in the other
  worlds, "set in all worlds", reset, and badges ("changed", "pending", "26.x only", "also set by <plugin>").
  Changes wait as pending changes and are applied together after one confirm.
- **Time** (day, noon, sunset, night, midnight, exact time, stop the clock) and **weather** (clear, rain, thunder for
  5, 10, 30 or 60 minutes).
- **World difficulty** (the vanilla value of this one world; hardcore shown read only).
- **World border**: size, over time, centre here or at a picked spot, warning and damage.
- **World spawn** (here or a picked spot) and the server's default game mode.
- **Log**: who changed what, when, in which world, with the result.

The **Server menu** (`/vcontrol server [page]`, or Server on the home page):

- **Whitelist**: on or off, enforce, the list with search, add a player through the player picker (also players who
  are offline now), remove. Switching it on while enforce is on (or enforce on while it is on) asks first and says how
  many online players would be kicked; ops are never kicked, as in vanilla.
- **Bans**: the server's ban list with search, reason, who banned and the expiry; unban; a new expiry (1 hour, 1 day,
  7 days or forever from now). IP bans are on the same page with their own permission, the address shown masked
  (`203.0.x.x`, also in the log); their unban and expiry always ask once more.
- **Saves**: save every world and the players now (`/save-all`); autosave on or off per world (vanilla's
  `/save-on` and `/save-off` switch every world at once).
- **Datapacks**: every pack with its state. On Paper and Purpur a pack is enabled or disabled after a confirm (every
  datapack reloads, as with `/datapack`); the vanilla and paper packs cannot be disabled. On Spigot the list is shown
  and each pack's command can be copied.
- **Tick** (1.20.6 and newer): freeze and unfreeze, step a number of ticks while frozen, the tick rate, sprint (asks
  first) and stop sprint or step, with the TPS.
- **Forceload**: the forced chunks of each world, add the chunk you stand in, add an area through Vystorm Core's area
  pick (at most 256 chunks, as with `/forceload`, asks first), remove one, remove all (asks first).
- **Info**: server, version, players, worlds, TPS, tick rate, whitelist, idle timeout, and the seed with its own
  permission; the **idle timeout** can be changed there (0 is off).

It also has **difficulty per player** (formerly the plugin Vystorm Difficulty): every player chooses their own
difficulty with `/vdifficulty` (also in `/vmenu` under Character), with keep inventory as a personal option. See
"Difficulty per player" below.

## What vanilla already has, and what this adds

Minecraft 26.x has its own game-rule screen for operators: Options > World Options > Edit Game Rules. It works for
op level 2 and only for the world the operator stands in. Control adds:

- other worlds (Nether, End, plugin worlds) without walking there;
- permission ranks without op (see Permissions);
- servers and clients on 1.20.6 to 1.21.x, which have no such screen;
- search, categories and favourites over all 59 rules;
- badges for rules other plugins set, and the log.

On a 26.x server with one world where every admin is op, the game-rule page is a small win. For time, weather,
border and spawn vanilla has no screen at all.

## Every action shows its command

Before a change the menu shows what will happen ("Spawn phantoms: on -> off in world_nether"), the API call and the
vanilla command that does the same (`/execute in minecraft:the_nether run gamerule spawn_phantoms false`). "Copy
command" puts the command into chat; click it to copy. The page stays open.

Game rules were renamed between 1.20.6 and 26.x (`doInsomnia` became `spawn_phantoms`, `disableRaids` became `raids`
and means the opposite, `doFireTick` became the number `fire_spread_radius_around_player`). The menu shows Vystorm's
own name of each rule in your language and, below it, the id of the running version; the command always uses the id
your server understands.

## Permissions

Every page needs its own permission **and** the vanilla one of the matching command, so the menu never allows more
than typing the command:

| Page | Own permission | Vanilla permission |
| --- | --- | --- |
| Game rules | `vystormcontrol.world.rules` | `minecraft.command.gamerule` |
| Time | `vystormcontrol.world.time` | `minecraft.command.time` (stop the clock, sleeping and phantoms: `minecraft.command.gamerule`) |
| Weather | `vystormcontrol.world.weather` | `minecraft.command.weather` (weather cycle and fire spread: `minecraft.command.gamerule`) |
| Weather: lightning | `vystormcontrol.world.lightning` | `minecraft.command.summon` |
| Difficulty | `vystormcontrol.world.difficulty` | `minecraft.command.difficulty` |
| Border | `vystormcontrol.world.border` | `minecraft.command.worldborder` |
| Spawn | `vystormcontrol.world.spawn` | `minecraft.command.setworldspawn` (default game mode: `minecraft.command.defaultgamemode`) |
| Day length | `vystormcontrol.world.daylength` | `minecraft.command.time` |
| Locate | `vystormcontrol.world.locate` | `minecraft.command.locate` |
| Place structure | `vystormcontrol.world.place` | `minecraft.command.place` |
| Entity cleanup | `vystormcontrol.world.entities` | `minecraft.command.kill` |
| Spread players | `vystormcontrol.player.spreadplayers` | `minecraft.command.spreadplayers` |
| Transfer | `vystormcontrol.player.transfer` | `minecraft.command.transfer` |
| Run function | `vystormcontrol.server.function` | `minecraft.command.function` |
| Schedule function | `vystormcontrol.server.function` | `minecraft.command.schedule` |
| Broadcast | `vystormcontrol.server.broadcast` | `minecraft.command.title` |
| Log | `vystormcontrol.log` | - |
| Player: game mode | `vystormcontrol.player.gamemode` | `minecraft.command.gamemode` |
| Player: go to, bring here | `vystormcontrol.player.teleport` | `minecraft.command.teleport` |
| Player: spectate | `vystormcontrol.player.spectate` | `minecraft.command.spectate` and `minecraft.command.gamemode` |
| Player: spawn point | `vystormcontrol.player.spawnpoint` | `minecraft.command.spawnpoint` |
| Player: give item | `vystormcontrol.player.give` | `minecraft.command.give` |
| Player: effects | `vystormcontrol.player.effect` | `minecraft.command.effect` |
| Player: enchant | `vystormcontrol.player.enchant` | `minecraft.command.enchant` |
| Player: attributes | `vystormcontrol.player.attribute` | `minecraft.command.attribute` |
| Player: summon | `vystormcontrol.player.summon` | `minecraft.command.summon` |
| Player: XP level | `vystormcontrol.player.xp` | `minecraft.command.xp` |
| Player: recipes | `vystormcontrol.player.recipe` | `minecraft.command.recipe` |
| Player: advancements | `vystormcontrol.player.advancement` | `minecraft.command.advancement` |
| Player: clear items | `vystormcontrol.player.clear` | `minecraft.command.clear` |
| Player: kill | `vystormcontrol.player.kill` | `minecraft.command.kill` |
| Kick | `vystormcontrol.moderation.kick` | `minecraft.command.kick` |
| Ban | `vystormcontrol.moderation.ban` | `minecraft.command.ban` |
| Unban | `vystormcontrol.moderation.pardon` | `minecraft.command.pardon` |
| Whitelist (player page and Server menu) | `vystormcontrol.moderation.whitelist` | `minecraft.command.whitelist` |
| Server: ban list page | `vystormcontrol.moderation.banlist` | `minecraft.command.banlist` |
| Server: change a ban's expiry | `vystormcontrol.moderation.ban` | `minecraft.command.ban` |
| Server: IP bans (see, unban, expiry) | `vystormcontrol.moderation.ip` | `minecraft.command.banlist`, `minecraft.command.pardon-ip`, `minecraft.command.ban-ip` |
| Server: save now, autosave | `vystormcontrol.server.save` | `minecraft.command.save-all`, `minecraft.command.save-on`, `minecraft.command.save-off` |
| Server: datapacks | `vystormcontrol.server.datapack` | `minecraft.command.datapack` |
| Server: tick | `vystormcontrol.server.tick` | `minecraft.command.tick` |
| Server: forceload | `vystormcontrol.server.forceload` | `minecraft.command.forceload` |
| Server: idle timeout | `vystormcontrol.server.idle` | `minecraft.command.setidletimeout` |
| Server: info card | `vystormcontrol.server.info` | - |
| Server: seed on the info card | `vystormcontrol.server.seed` | `minecraft.command.seed` |

For example, a non-op locator role needs `vystormcontrol.world.locate` and `minecraft.command.locate`. Teleporting to the result also requires both permissions in the player teleport row.

`vystormcontrol.world.*` gives all World pages, `vystormcontrol.player.*` all player actions,
`vystormcontrol.moderation.*` kick, ban, unban, whitelist, the ban list and IP bans, and `vystormcontrol.server.*` the
other Server pages; `vystormcontrol.notify` gets the grey staff note. Control shows its entry in `/vadmin` to everyone
who may use any of its pages (it keeps the node `vystormcontrol.dashboard` on them itself; do not give that node by
hand). The rule for all of them:
a permission that is set (granted or negated) decides, also for an op; one that is not set counts for ops only. So a
fresh install changes nothing for ordinary players, ops can use everything, and a moderator rank without op can get
single pages. Pages you may not use are hidden (`hide-denied: false` shows them greyed out with the missing permission).

Never in a menu: op, deop, stop, reload.

## Other Vystorm plugins

- **Vystorm Worlds**: where Worlds manages a world's time or weather lock, border, spawn, difficulty or game mode, the
  page shows "Managed by Vystorm Worlds" and opens Worlds' world page instead of changing it behind Worlds' back.
  Worlds 1.21.0 opens Control's game-rule page of a world from its own world page.
- **Vystorm Portals**: when its spawn function is on, the spawn page says that `/spawn` and new players use the
  Portals spawn.
- **Vystorm Difficulty** is now a part of Control (see below). While the old plugin is still installed, Control's
  part does not start and the difficulty page links to the old plugin's menu.
- Plugins that set game rules themselves can say so through Vystorm Core; the rule then shows "also set by <plugin>".
  Until they do, Control tells you when a rule was set back within 10 seconds after your change.

## Difficulty per player

Every player chooses a profile (vanilla, relaxed, normal, hard, brutal, or the server's own) with `/vdifficulty` or
`/vdifficulty <profile>`. Mob attributes follow the world's base profile; damage between mobs and a player, hunger,
regeneration, fall, fire and drowning damage, what a player keeps on death and XP rewards follow that player's
profile. Harder applies at once, easier only after a cooldown and not in combat. Keep inventory is a personal option
where the world allows it. On a fresh installation the vanilla base profile uses Minecraft’s death rules, and personal keep inventory is disabled. To let players opt into full retention, run `/vdifficulty world default keepinventory on full`. Selecting a profile can also grant the protection described in its preview. Use `/vdifficulty follow` to return to the world’s base profile. Ordinary players only ever see this page, never the admin menus of Control.

- `/vdifficulty`: the page. `/vdifficulty set <profile> [player]`, `keepinventory on|off [player]`,
  `notices` toggles boundary messages. `info [player]` shows death protection and the last kill payout, `simulate <profile>`. Admins: `/vdifficulty admin`, `world ...`, `profile ...`, `cleanup`, `reload`.
- Console, command blocks and players with `minecraft.command.difficulty` still reach vanilla with
  `/difficulty easy|normal|hard|peaceful`; `/minecraft:difficulty` always works.
- Permissions as before: `vystormdifficulty.use` and `vystormdifficulty.keepinventory` (default everyone),
  `vystormdifficulty.bypass-cooldown` and `vystormdifficulty.admin` (default op; a set node decides, also for an op).
- The World menu's Difficulty tab: "World difficulty (vanilla)" as before, and "Difficulty per player" that opens the
  page; holders of `vystormdifficulty.admin` also get the settings and the online players with their choice.
- Settings: the `difficulty:` section of `config.yml`; `difficulty.enabled: false` switches the whole part off
  (vanilla behaviour, `/difficulty` passes to vanilla, choices stay saved). Every switch is in `/vadmin features`.
- Data: `plugins/VystormControl/difficulty/` (`worlds.yml`, `profiles/<id>.yml`, `data/players.json`).
- Placeholders unchanged: `%vystorm_difficulty_profile%`, `..._choice%`, `..._xp%` and the others.

**Coming from Vystorm Difficulty:** remove `VystormDifficulty-*.jar` (while it is installed, Control's part does not
start and the console says so once; nothing is handled twice). On the first start without it, Control copies
`plugins/VystormDifficulty/` once: `worlds.yml`, `profiles/`, `data/` into `difficulty/`, and the old
`config.yml` values into Control's `config.yml` (a value already changed in Control is kept). The old folder is
only read, never changed or deleted; `difficulty/imported-from-VystormDifficulty.txt` records what was copied and
keeps the import from running again. Own texts in the old `lang/` folder are not copied (Control has its own).

## Spectator mode, console

In spectator mode, without the resource pack or with screens off, the same pages open as chest menus.
`/vcontrol log [filter] [page]` works in the console too, as does `/vadmin actions VystormControl`. The log is in
`plugins/VystormControl/log/<yyyy-MM>.log`, one line per action; the newest 12 months stay in this directory (`log.keep-months`). Older logs move to `log/old` and remain there indefinitely by default. Set `log.archive-months` to a positive total age to expire archived monthly logs.

## Commands

- `/vcontrol` opens the home page; `/vcontrol world [world]` the World menu with that world chosen;
  `/vcontrol player [name]` the page of an online or known player (without a name: the player picker);
  `/vcontrol server [page]` the Server menu (`whitelist`, `bans`, `saves`, `datapacks`, `tick`, `forceload`, `info`).
- `/vcontrol inventory NAME [ender]`, `/vcontrol log [filter] [page]`, `/vcontrol reload`.

There is no `/control` alias: other plugins use that name.

## What was checked

0.4.0 (look and item actions): built with tests; every page (home, World, game rules, player page with every form, Server) goes through Vystorm Core's panel check in the tests with all new Core blocks and pickers on, with only the plain screen layout, and with neither. LinkCheck against Paper 1.20.6 and Spigot 26.2: no findings. On Purpur 26.3 and Paper 1.20.6 with a stand-in admin and a stand-in player whose inventory is a real server inventory and whose effects and attributes are those of a real zombie (no game client): give (16, 900 with and without the confirm, over the limit), give, effect, enchant and summon through Core's pickers (chest route) and the form's Run, effects added, removed and cleared and read back with /data, enchantments added, refused (too high, conflicting, wrong item) and removed, attributes set and read back with /attribute (the 1.20.6 ids with generic.), entities summoned and counted with /execute if entity, a refusal without the vanilla permission, the log. One start with an older Core without the new blocks and pickers: every page opened, give and summon hidden, effects, enchant and attributes worked. Not looked at in a game client; Spigot 26.2 only by LinkCheck.

0.3.0 (Server menu): built with tests; every Server page in every state (empty and full lists, every small form,
the tick states, Paper, Spigot and no datapack list, hidden pages) goes through Vystorm Core's panel check in the
tests, with and without the new screen layout. LinkCheck against Paper 1.20.6 and Spigot 26.2. On Purpur 26.3 and
Paper 1.20.6 with a stand-in admin (no game client), every action through the action layer and the server's own
answer read afterwards: `/whitelist list` and `whitelist.json` (names written), `/banlist players` and
`/banlist ips` after unban and expiry, `/datapack list enabled` after disable and enable, `/tick query` after freeze,
step, rate and sprint, `/forceload query` after add, area, remove and remove all; refusals without the confirm, the
vanilla and paper packs refused, an area over 256 chunks refused; the full IP address in neither the page nor the log;
every page laid out by Core's screen layout and the chest menus. Not looked at in a game client; kicks by an enforced
whitelist were only tested in unit tests (no players on the test servers); Spigot 26.2 only by LinkCheck.

0.2.0 (home page and player page): built with tests, and every page in every form state is checked against Vystorm
Core's panel check in the tests. LinkCheck against Paper 1.20.6 and Spigot 26.2. On Purpur 26.3 and Paper 1.20.6 with
stand-in players (no game client): game mode, XP, spawn point, bring, clear, kick and kill through the action layer;
kick, ban, clear and kill refused without the confirm; a 7-day ban landed in `banned-players.json` with an expiry 7
days later, a ban forever and the unban, whitelist on and off seen by `/whitelist list`; the log lines; the home and
player pages laid out by Core's screen layout and the chest menus. Not looked at in a game client yet; Spigot 26.2 was
only checked by LinkCheck.

0.1.x: built with tests; LinkCheck against Paper 1.20.6 and Spigot 26.2 (no missing classes or methods). Server checks on
Paper 1.20.6, Spigot 26.2, Purpur 26.2 and Purpur 26.3 with stand-in players (no game client): every game rule of each
server set and read back, the actions of every page, refusals by permission, the log, and the hand-off with Vystorm
Worlds. The menus themselves have not been looked at in a game client yet.

Difficulty per player: its 78 tests from Vystorm Difficulty carried over plus the import and key tests. On Purpur 26.3
with stand-in players: a real `plugins/VystormDifficulty/` folder made by the old plugin was imported once (choices,
world base, a changed setting) and not again on the next start, the old folder unchanged; with the old plugin still
installed the part stayed off and damage was handled once; fall damage, mob damage and XP gave the same numbers as the
old plugin; `difficulty.enabled: false` gave vanilla numbers; a player without op opened the page but not the admin
page or the World menu. Paper 1.20.6 and Spigot 26.2: clean start and the same numbers.

## Licence

GPL-3.0, see `LICENSE`.

## Support

Questions, bug reports and update news: [Vystorm Discord](https://discord.gg/U9DK6Huv7z)
