## 0.11.0 (2026-12-27)

- New languages: Dutch, Polish, Indonesian, Japanese, Korean, Turkish, Vietnamese and Greek. All texts are translated, 16 languages in total. Players get the language of their Minecraft client automatically or pick one with `/language`. Vystorm Core 0.92.0 has the same languages for its own menus and the language selection.
- Every Control chest menu closes when the plugin is disabled or reloaded, so nobody keeps a menu that no longer reacts.
- The console warns when the config editor, the admin module or the player menu entry cannot be registered.

## 0.10.0 (2026-12-26)

- Needs Vystorm Core 0.91.0 or newer.
- YAML error handling for the difficulty profiles and worlds.yml now comes from Vystorm Core. A broken file is still left alone and named in the console with its line and column; the last working settings stay active.

## 0.9.1 (2026-12-26)

- Inventory copies (`inventory-copies`): when a player leaves, his inventory and ender chest are still copied at once, but the file is now written in the background and atomically, so a quit no longer makes the server wait for the disk. Copies still waiting are written on shutdown.
- Player page: the "Inventory" button for an offline player only checks that a copy exists instead of reading the whole file every time the page opens.

## 0.9.0 (2026-12-20)

- `/vcontrol` start page: the subtitle no longer repeats "Control" before the world and player counts, and the note under the lists is one short line ("Every change is written to the log: /vcontrol log.").
- Player page: the "opens the player picker" line under "Other player..." is gone; the same hint now shows when you hover the button. The footer button reads "Copy command", as on the World page.
- World page, Game rules: the long note comparing the menu with vanilla's Edit Game Rules screen is no longer shown on every visit (the chest menu keeps it on its book).
- Shorter captions so nothing is cut on Vystorm Screens: "Joined" instead of "First joined", "Elsewhere" instead of "Other worlds", "Idle kick", "TPS 1/5/15m", and the difficulty caps (mob health, mob damage, damage taken, XP). French, Italian, Portuguese, Russian and German get shorter words for spawn point, tick rate, whitelist and forceload too.
- World page tabs are at most 10 letters in every language, so none is cut: in German "Stufe" instead of "Schwierigkeit" and "Regeln" instead of "Spielregeln", in Portuguese "Nível" instead of "Dificuldade".
- Player difficulty page (`/vdifficulty`): the tab reads "Difficulty" instead of repeating the "Your difficulty" heading inside it. The caps on the admin page (`/vdifficulty admin`) have shorter names.
- Requires Vystorm Core 0.88.0 or newer.

## 0.8.1 (2026-12-17)

- Inside: the code is split into smaller parts by feature, the way Vystorm Core is. Commands, permissions, configs and saved data stay exactly the same.
- Requires Vystorm Core 0.88.0 or newer.

## 0.8.0 (2026-12-16)

- Runs on Folia. Player actions, menus, the dashboard and the difficulty rules work on each player's own thread there; teleports use Folia's asynchronous teleport (an open screen menu closes first, as on Paper; a refused teleport is reported in chat); day and weather lengths, time, weather, border, spawn and server actions from the menu run on the global thread (Folia answers "done" and reports a refusal in chat); forced chunks are set in their own region; mobs get their difficulty when their chunk loads. Not available on Folia (one line says so): spreading players and its retry, spectating a player, entity counts and removal for a whole world (a radius around you works), and `/vdifficulty cleanup`.
- Requires Vystorm Core 0.88.0 or newer.
- Inventory view for admins: the player page's Inventory button or `/vcontrol inventory NAME [ender]` shows a player's inventory, armour, off hand and ender chest, read only. Offline players show the copy saved when they left (switch `inventory-copies`, on). Permission `vystormcontrol.player.inventory` (op).

## 0.7.0 (2026-12-09)

New installs start with all gameplay features off. They switch on when you run the setup wizard: Vystorm Core shows admins a "Click to set it up" line when they join, or type `/vadmin setup VystormControl` (from the console `/vadmin setup VystormControl all`). Existing servers keep their current settings. Requires Vystorm Core 0.84.0 or newer.

- New setup with three choices: difficulty per player (profiles, mob health and damage, death rules, XP, regions, threat), keep inventory as a personal option, and day and night length. The admin menus stay available either way.

## 0.6.1 (2026-12-07)

Difficulty per player gets its own command, more confirmations and many smaller fixes. Requires Vystorm Core 0.72.0 or newer (0.74.0 or newer for the full set of item and registry pickers).

### Difficulty per player

- Players choose their profile with `/vdifficulty`, operators included. New installs leave `/difficulty` to Minecraft (`difficulty.replace-difficulty-command` now defaults to false). Existing configs keep their value; set it to false and restart to give `/difficulty` back to Minecraft.
- Preview a profile before choosing it, browse every profile in the chest menus, and go back to Character from the personal page.
- Difficulty Admin opens on the selected world and includes the server default. The list of allowed profiles can be reviewed, also when it is empty. A failed save restores the previous settings.
- Create, copy and delete profiles in Difficulty Admin; deleting asks once more. Editing a profile keeps its comments and the values you left out.
- Difficulty info shows the current death protection, a pending keep inventory and the player's last handled death. Players can see their last kill payout and mute the notices about rule changes. Forced difficulty changes appear in the action log.
- A difficulty reload keeps the working profiles after a syntax error, checks world names, retries player storage that is not available and respects partial world overrides. A new worlds file needs an owner to switch on personal keep inventory.

### Admin menus

- Game rules can be staged and checked before they apply, and number values typed in the chest menu. Both Forceload menus page and filter chunk coordinates. Revoking advancements asks once more and shows how many earned criteria go.
- Entity cleanup confirms a fixed list of targets. Traded villagers, item frames with an item and containers with items are protected from it.
- Spread checks the world border and retries refused teleports at their reserved spots. Transfer accepts IPv6 addresses in brackets. Locate searches a smaller area first, reports search errors and offers checked landing spots near the result and on the surface.
- Moderators can end spectating and go back to where they were, confirm and undo clearing recipes, and pause a world's autosave for five minutes.
- Worlds that follow another world's clock send time changes and night skips to that world. A failed settings write keeps the saved clock and weather choices.
- Positive duration buttons give infinite effects a finite duration. The sleep and fire switches remember their previous values while the server runs. IP ban rows show a stable reference.
- New setting `log.archive-months` (default 0: archived monthly logs are kept for good).

## 0.5.0 (2026-12-01)

Day length per world, longer or shorter weather and effects, and the missing admin menu entries. Needs Vystorm Core 0.74.0 or newer.

- **Fixed:** on Vystorm Screens every World and Server tab except the first one stayed empty (Time, Weather, Border, Bans, Saves ...); all tabs now show their page.
- **Fixed:** the Weather page said "Thunder" while the sky was clear.

### Durations (lane A of 0.5.0)

- **Day length per world.** World menu > Time has a new "Day length" card: set the day and the night separately
  (1 to 120 minutes each, quick choices 5/10/20/30/60 or a number), "Vanilla speed" goes back to 10 + 10 minutes.
  While a world has its own length Control runs its clock itself (the game rule advance_time stays off and is marked
  as claimed by Vystorm Control), on Paper 1.20.6, Spigot 26.x and Paper/Purpur 26.x alike. "Stop the clock" still
  stops it and starting it again continues at the chosen speed; `/gamerule advance_time true` counts as "start".
  Sleeping still skips the night like vanilla (players_sleeping_percentage, rain stops). The lengths are saved per
  world in data/day-length.yml; when Control is disabled or the new config switch `day-length` is off, every world
  gets vanilla speed back. Worlds whose clock Vystorm Worlds (time lock) or Vystorm Insomnia (sleep acceleration)
  drives show that plugin and refuse the change. Own permission `vystormcontrol.world.daylength` (plus
  `minecraft.command.time`).
- **Weather remaining time.** World menu > Weather shows how long the current weather lasts and offers -30, -5, +5 and
  +30 minutes and "set remaining to" in seconds; 0 ends the weather now, as when its time runs out.
- **Effect durations.** On the player page's Effects form every active effect has +1 min, +5 min, -1 min and
  "infinite"; level, particles and icon stay; shortening to 0 removes it. Chest menu: right click +1 min,
  shift-right +5 min, shift-left -1 min, Q infinite (left click removes as before).
- Chest menus for all three, seven languages, each change is logged and appears in Recent; "Day length" is found in
  the home search (daylength, time rate).
- **New menu entries** (each with its own permission plus the vanilla command's permission, a log line, Recent and Favourites, found by the home search under its vanilla command word, and a chest version):
  - Player page, Move: **To a spot...** teleports the player to typed coordinates `x y z` in any world, to your own position, to a world's spawn or to a spot you pick with Core's world pick; **To world spawn** sends the player to the spawn of the world they are in (`vystormcontrol.player.teleport`).
  - Player page, Move: **Spread...** spreads the player and any other online players you choose (Core's player picker with several choices) around your position or a picked spot, a set distance apart within a range, on safe ground like vanilla `/spreadplayers`; always asks once more. Not in worlds with a ceiling such as the Nether (`vystormcontrol.player.spreadplayers`).
  - Player page, Moderation: **Transfer...** sends the player to another server with vanilla's transfer (Minecraft 1.20.5+ clients; the other server needs `accepts-transfers=true`). Only servers listed in the new `transfer.targets` of `config.yml` can be chosen; the tile is hidden while the list is empty; always asks once more (`vystormcontrol.player.transfer`).
  - World menu, new page **Locate**: structures and biomes of the server with search; "Find nearest" searches from where you stand like vanilla `/locate` (structures within 100 chunks, biomes within 6,400 blocks) and shows the spot, the distance and how long it took; "Teleport me there" (`vystormcontrol.world.locate`, teleport with `vystormcontrol.player.teleport`).
  - World menu, Locate page: **Place this structure** places the chosen structure at your position or at a picked spot through vanilla `/place structure`; always asks once more and cannot be undone (`vystormcontrol.world.place`).
  - World menu, new page **Entities**: the loaded entities of the world by type with counts, within 16, 32, 64 or 128 blocks of you or in the whole world (loaded chunks); switch on the types to remove and remove them after a confirm that names the exact count. Players are never removed; named, tamed, leashed and ridden mobs, the ender dragon and the wither only when you switch that on (`vystormcontrol.world.entities`).
  - Server menu, new page **Functions** (only on servers whose datapacks have functions): the functions with search; run one now or schedule it in a number of seconds through vanilla `/function` and `/schedule`; always asks once more (`vystormcontrol.server.function`).
  - Server menu, new page **Broadcast**: a title, subtitle or action bar line (plain text, up to 100 characters) to all players (asks once more) or to the players of your world (`vystormcontrol.server.broadcast`).
- Place and Functions run vanilla's commands through Core's vanilla dispatch (your vanilla permissions are checked first): on Paper and Purpur vanilla's answer shows on the page, on Spigot it goes to your chat.
- Texts of the new entries in all seven languages.

### Time and Weather pages complete

- **Day and moon** (World menu > Time): the day number and the moon phase of the world; "set day" keeps the time of
  day; pick one of the eight moon phases (the clock moves forward to the next day with that moon, at most 7 days);
  -6 h, -1 h, +1 h and +6 h.
- **Sleep and phantoms** (Time page): how many players must sleep to skip the night (0 to 100 %), a switch "Sleeping
  skips the night" (off sets 101 % as vanilla does) and phantoms on or off (`spawn_phantoms`, on 1.20.6 `doInsomnia`).
  Where Vystorm Insomnia runs sleeping, or another plugin has claimed the rule, the card says so.
- **All worlds** (Time page): "Time to all" gives every other normal world the day and time of this one, "Day length to
  all" its day length, and the switch "Keep worlds in step with <world>" makes Control copy this world's time to every
  other normal world each tick (saved in data/time-sync.yml). The Nether and the End have no clock; worlds whose time
  Vystorm Worlds locks and worlds with their own day length are left out and named on the page.
- **Weather cycle** (World menu > Weather): "Weather changes" on or off (`advance_weather`, on 1.20.6
  `doWeatherCycle`); "Lock" sets clear, rain or thunder and switches the cycle off in one click; thunder on its own
  with its own remaining time and -5 / +5 minutes.
- **Weather lengths** (Weather page): your own shortest and longest minutes for clear weather (time until rain), rain
  and thunder, per world, with vanilla's ranges shown beside them. When the game starts a new weather by itself, it
  lasts a random time in your range; `/weather` with a duration and the menu's own buttons are left alone. "Vanilla
  lengths" goes back. Saved in data/weather-lengths.yml.
- **Lightning and fire** (Weather page): strike lightning at your position or at a spot you pick, with damage and fire
  or only the flash and the sound; "Fire spread" switches fire spreading and fire from lightning on or off
  (`doFireTick` on 1.20.6, `fire_spread_radius_around_player` on 26.x, where vanilla only lights fires within that
  radius of a player). New permission `vystormcontrol.world.lightning` (plus `minecraft.command.summon`).
- The Time and Weather pages show their cards in two columns; a column scrolls with the mouse wheel when its cards do
  not fit. The chest menu has its own Time and Weather chests with every new control. All changes are logged, appear
  in Recent and are found by the home search (moon, sleep, phantom, lightning, thunder, weathercycle ...); texts in
  all seven languages.

## 0.4.0 (2026-11-29)

First release. Admin menus for things that are long commands in vanilla Minecraft, and difficulty per player. Needs Vystorm Core 0.74.0 or newer.

- **Home page**: `/vcontrol` (also in `/vadmin` and in `/vmenu` under Admin) opens World, Players and Server, a search over every action by its name and by the vanilla command word (type `tp`, `ban`, `gamerule` or `forceload`), your favourite actions (click the star in the search) and your last 10 actions with the same player or world, kept in your player data.
- **World menu** (`/vcontrol world [world]`): game rules of every world with search, categories, favourites, recent rules, pending changes applied after one confirm, defaults, the values in the other worlds and "set in all worlds"; time and the clock, weather with a duration, the vanilla world difficulty, the world border (typed size from 1 to 59,999,968, over time, centre here or at a picked spot, warning, damage), the world spawn and the default game mode; a log page. Works on Paper 1.20.6 (old rule names such as `doInsomnia`) and on 26.x (new names such as `spawn_phantoms`); renamed and inverted rules are shown with Vystorm's own names in seven languages.
- **Player page**: Players opens Vystorm Core's player picker (online, nearby, recent and search, also offline players), `/vcontrol player <name>` opens a page directly, and staff get "Admin actions" when they sneak and right-click a player. On the left the player's real skin as the face, game mode, op or not, health, food, level, position, world, spawn point, first joined and effects. On the right:
  - Game mode: four tiles, acts at once.
  - Move: go to the player, bring the player here, spectate, set the player's spawn point to where you stand.
  - Items and effects: give item through Core's item picker (search by English name or id, item groups, Recent, Favourites, your own inventory for named or enchanted items; up to a full inventory, more than 10 stacks ask once more, what does not fit drops at the player's feet like vanilla `/give`); effects (the active ones with level and time left, Remove, Clear all, Add effect with level and duration through Core's effect picker); enchant the item in the player's main hand (only enchantments that fit the item, up to their normal maximum, never one that excludes an enchantment already on it; remove one); XP level, all or no recipes, all or no advancements, clear items (shows how many) and kill.
  - In the player card: attributes (base value of max health, movement speed, attack damage, attack speed, armour, knockback resistance, scale and block reach, with the default and the value with items and effects; set a new base value) and summon one entity at your position or at the player's (Core's entity picker; never more than one per run, no entity removal).
  - Moderation: kick with a reason, ban with a reason for 1 hour, 1 day, 7 days or forever through the server's own ban list (so `/pardon`, `/banlist` and `banned-players.json` see it; vanilla `/ban` has no duration and the copied command says so), unban, whitelist on or off, and Mute when Vystorm Chat is installed (it opens Chat's mute page).
  - Offline players can be banned, unbanned and whitelisted; the rest is hidden until they are online.
- **Server menu** (`/vcontrol server [page]`):
  - Whitelist: switch it on or off and enforce it, the list with search, Add player (also players who are offline now), Remove. Switching it on while enforce is on asks first and tells you how many online players would be kicked; ops are never kicked.
  - Bans: the server's ban list with search, reason, who banned and until when; Unban; a new expiry of 1 hour, 1 day, 7 days or forever. IP bans are on the same page with their own permission; addresses are always shown as `203.0.x.x`, also in the log, and their unban or expiry always asks once more.
  - Saves: save every world and the players now, and autosave on or off per world.
  - Datapacks: one line per pack with its state; on Paper and Purpur enable or disable after a confirm (every datapack reloads, as with `/datapack`). The vanilla and paper packs cannot be disabled. On Spigot you see the list and can copy each pack's command.
  - Tick: freeze, unfreeze, step a number of ticks while frozen, the tick rate, sprint (asks first), stop, with the TPS.
  - Forceload: the forced chunks per world, add the chunk you stand in, add an area with Core's area pick (up to 256 chunks, asks first), remove one, remove all (asks first).
  - Info: server, version, players, worlds, TPS, tick rate, whitelist, idle timeout, and the seed with its own permission; the idle timeout can be changed there.
- **Every action** shows what will run and the vanilla command for your server's version (or why there is none), can be copied as a command, is checked again on the server and goes into the log with the value before and after. Kick, ban, clear items and kill always ask once more, and the server refuses them without that second answer. Op, deop, stop and reload are never offered.
- **Log**: every change and every refusal is written to `plugins/VystormControl/log/<yyyy-MM>.log`; `/vcontrol log [filter]` and `/vadmin actions VystormControl` show it, also in the console. Staff with `vystormcontrol.notify` get vanilla's grey note.
- **Permissions**: every page and action has its own permission (default op) and also needs the vanilla command's permission: `vystormcontrol.world.*`, `vystormcontrol.player.*`, `vystormcontrol.moderation.*`, `vystormcontrol.server.*`, `vystormcontrol.log`, `vystormcontrol.notify`. A set permission decides, also for an op; an unset one counts for ops only. Tiles and pages you may not use are hidden.
- **Vystorm Worlds**: time and weather locks, borders, spawns, difficulties and game modes that Worlds manages are shown as "Managed by Vystorm Worlds" and open Worlds' page; Worlds 1.21.0 opens Control's game-rule page of a world (`vystormcontrol:gamerules`).
- **Difficulty per player** (formerly the unreleased plugin Vystorm Difficulty): every player chooses their own difficulty with `/difficulty` (also in `/vmenu` under Character), with keep inventory as a personal option; presets, values, rules, commands, permissions and placeholders as there. Settings in the `difficulty:` section of `config.yml` (`difficulty.enabled` switches it off), data in `plugins/VystormControl/difficulty/`. A `plugins/VystormDifficulty/` folder is copied once on the first start (the old folder is left as it is); while the old plugin is still installed the part does not start. The World menu's Difficulty tab opens it and shows admins the online players' choices.
- Chest menus for every page (spectators, players without the resource pack, screens off); actions that ask once more need a second click within 10 seconds there.
- Texts in seven languages. Names of items, effects, enchantments, entities and attributes are shown in each admin's own language on Vystorm Screens by the game itself; neither Control nor Core ships any of the game's texts, so the pickers search by English name and id.
