# Homebase 1.7.0 (Paper 1.21.11+)

An all-in-one SMP plugin you run with one command: `/homebase`. Every feature has an on/off switch and a settings page in a native Minecraft dialog panel. The panel is a dark rounded menu with a purple accent and item pictures: a sidebar with Home, Combat, Items, World, Players, Staff, Plugins (SMP modes), Kits and Bosses, a search box, and one row per feature with its picture, name and description.

* **177 features, all built.** 1.1 finished the 44 that said Coming soon in 1.0 (knockback, 1.8 PvP, shield tuning, recipe editor, custom crafts, anvil cap, dupe patches, item pictures, loot tables, 12 world tools, 9 player tools, 4 anti-cheat checks, events, KOTH, reports, IP bans, block rollback, Discord bridge, log export and 3 bosses) and added 10 new ones: Kits, Respawn kit, Bot kits, VexBot bots, Duels, Mob heads, Trash, Portable crafting, Death coordinates and Bounties.
* **Kits:** 161 kits imported from KIts.zip (Spoke, Clown, Null, Wemmbu, Law, Mafia, PvP...) plus kits you save in game. Admins get a Kits area in the panel (preview, give, wear, give to everyone, spawn a bot wearing it). Players use `/kits`.
* **VexBot bots:** install [VexBot](https://modrinth.com/plugin/vexbot) by Vortexal2 next to Homebase and `/bot`, armies and Totem of Null guards become VexBot bots. VexBot is All Rights Reserved and **not bundled**; Homebase only runs its documented commands. Without it, Homebase's own bots are used.
* **9 stackable SMP modes:** Strength, Bliss, Unstable, Glitch, Infuse, Lifesteal, Ranked, Trim and Level. One resolver combines them:
  * damage boosts are capped
  * when several modes give the same potion effect, the strongest wins and levels never add up
  * one mode owns the base heart count
  * a snowball guard blocks kill rewards for farming
  * seasonal rotation is available
* **Bots:** practice bots come in stacked, archer, mace, spear, Slayer and Clown archetypes, each at easy, normal or hard. Hard bots strafe, crit, chase pearls and raise a shield when you swing. Armies are sized to the server's free resources. A Totem of Null brings 50 Null (VexBot's own Null when VexBot is installed) that guard you; the Null Horn (Dream goat horn) calls them and the Orbital Pearl Cannon sends them. Other bots hold position until `/bot follow`. There is also the Trader. `/bot army 20 clown` raises a Clown army (ClownSoldier kit, Silence-trimmed netherite, a gold-trimmed commander); NULL bots get random NULL names. `/bot` is on by default, and `/bot follow`, `walk` and `stay` also order unowned bots near you.
* **Cannons:** one-use rods besides nuke, stab and dogs: orbital pearl (drops your team and bots on the target), wither, mob, arrow, orbital arrow, ender pearl and wind charge. `/homebase unstable cannons` gives one of each and a Null Horn. Rods have one durability and no cooldown. The nuke fires from high above like a TNT cannon and its rings open as they fall.
* **Maps:** `/homebase worlds go <farlands|shattered|null|warfront|kingdom|skylands>` (turn on World › Broken worlds first).
* **World Edit:** wooden-axe wand, `//set //replace //copy //paste //undo`, spheres, cylinders and pyramids (solid or hollow), plus brushes. All edits share at most **30 ms per tick**.
* **Schematics:** `.litematic` files can be loaded and pasted. Null Capital is bundled (348×333×348, 1,735,752 blocks). Sign text and chest contents are not restored.
* **Local only:** settings live in `config.yml` and player data in `data.yml`. There are no licence checks and no player-slot caps. Homebase makes no network calls unless you turn on Discord bridge (your webhook) or /skin Mojang lookups.

Admins need `homebase.admin`; players only get `/kit rules` (server rules, the active modes and the ban list). Staff tools need `homebase.staff`; `homebase.exempt` bypasses item bans.

## New (unreleased)
* **Null overhaul (Paper & native Fabric):**
  * Totem of Null spawns **50 Null** by default (was 15).
  * Null attack any player or non-Null bot **except** their leader, anyone carrying a Totem of Null, and other Null.
  * If their leader goes over **100 blocks** away (or leaves the world / logs out), Null wander around doing random stuff (walking, jumping, sneaking, swinging) and attack any player without a Totem of Null who approaches.
  * Null throw splash **Instant Health II** and **Turtle Master** potions to support their leader in range (with shared squad cooldowns so all 50 don't spam at once).
* **6 new features (177 total):**
  * **Blood moon** (`blood_moon`, `/homebase bloodmoon [minutes|stop]`): stronger, faster monsters that drop extra loot and XP.
  * **Last stand** (`last_stand`): brief Speed and Resistance burst at low health with a cooldown.
  * **Grappling hook** (`grappling_hook`, `/homebase give grappling_hook`): fishing rod that pulls you forward with optional fall-damage immunity.
  * **Auto smelt** (`auto_smelt`): mined ores drop smelted ingots/scraps with bonus XP (respecting Fortune & Silk Touch).
  * **Supply drops** (`supply_drops`, `/homebase supplydrop`): periodic or manual loot crates with broadcast coordinates and flare particles.
  * **Player warps** (`player_warps`, `/pwarp set|del|list|<name>`): public player-owned warps with a per-player cap and cooldown.

## New in 1.7.0
* **Mirror bots:** `/bot watch` spawns a safe sparring copy that records how you fight; `/bot confirm` releases it with your kit and style (`/bot cancel`, `/bot style`, `/bot rematch`, `/bot record`).
* **Null watch:** `/homebase null watch` puts five Null in observation mode; `/homebase null stop` turns them into a guarding squad fighting in your style.
* **Training dummy, saved styles & squad orders:** `/bot dummy [remove]`, `/bot save|load|styles|forget <name>`, `/bot formation <circle|line|wall|wedge|off>`, and `/bot attack [player]`.
* **Guard & shield fixes** in bot combat.
* **Cardboard compatibility fixes:** particles, Adventure tab list names, location line-of-sight, titled inventories, broadcasts, offline lookups, Unstable Trader chest shop, blast resistance, shield clearing, invulnerability ticks, temporary entities, sun-proof zombie bosses, and fire spread, ice melt and enderman grief events.

## New in 1.6.0
* **Orbital TNT Minecart Cannon.**
* **Null** are solid black, using a vanilla texture (no resource pack).
* **Clown armies** have a leader in the `clown` kit, and clowns use cobwebs and lava.
* The plugin also runs on Fabric through Cardboard (below).

## The full plugin on Fabric (experimental)
This is a compatibility layer, not a Fabric port: [Cardboard](https://modrinth.com/mod/cardboard) runs Bukkit plugins
on Fabric, and the **Homebase Cardboard fixes** mod fills the gaps Homebase hits.

1. Minecraft 1.21.11, Fabric Loader 0.18.6, Java 21.
2. In `mods/`: Fabric API, Cardboard `1.21.11-18`, iCommon `108` and `Homebase-1.7.0-Cardboard-fixes-1.21.11.jar`.
3. In `plugins/`: the Paper jar, `Homebase-1.7.0.jar`. Do not also install the native Homebase Fabric mod.

Fixed by Homebase Cardboard fixes:
* Particles, Adventure tab list names (nicknames, mode suffixes, AFK tag), location line-of-sight checks, titled chest/menu
  inventories, offline-player lookups, broadcasts, blast resistance lookups, shield-cancel/invulnerability/temporary-entity
  methods, sun-proof zombie bosses, the Unstable Trader (chest shop on Cardboard), and block events for fire burn/spread,
  ice melting and enderman griefing.

Known limits on Cardboard:
* **Custom worlds don't work:** `/homebase worlds` (the six broken worlds) and loading a world from a map zip need Paper.
  Schematics still paste.
* Some events are filled in only for the cases Homebase meets: creature spawn and projectile launch arrive one tick late,
  chunk load fires only for new chunks, explosion priming only for wither skulls, entity interaction only for farmland,
  knockback only for normal mob knockback, and redstone updates only for chests.
* Custom recipe syncing (`updateRecipes`) and `setPlayerProfile` skins aren't bridged on Cardboard.
* The anvil menu is emulated.
* Only the versions above are tested, and only by the self-test with no players. Try it on a copy of your world first.
  VexBot on Cardboard is untested.

## New in 1.5.0
* **Clown army:** attacks any player or bot on its own unless it is invisible or wears redstone Flow/Silence trim on all four armour pieces (the `clownsoldier` kit). The owner is safe; whoever attacks the clowns is fought anyway. Clown bots are always Homebase bots, never VexBot bots.
* **Null** wear the `nullsolider` kit.
* **Orbital Anvil Cannon** (49 falling anvils, none left behind) and **Sulfur Cube Cannon** (nine bouncing TNT-filled lookalike cubes). Neither adds sounds, particles or messages; vanilla hurt sounds on whoever is hit still happen. Get them with `/homebase unstable cannons`.

## New in 1.4.0
* **Armies tab:** Null, Clown, Nether Kingdom, Spear Legion, Archer Guard, Mace Brigade, Slayer Squad and Grand Army. `/bot army 50 clown`, `/bot war null clown 100`.
* **Maps tab:** `/homebase maps` and `/homebase maps load <name>`. Built in: `war_arena`, `null_fort`, `clown_circus`, `null_capital`, `blue_null_capital`. Put your own zips, `.schem` or `.litematic` files in `plugins/Homebase/maps/`; worlds inside a zip are unpacked and loaded.
* **Bots:** up to 500, targets found through a grid, friendly fire inside an army is off, stuck arrows are removed. Idle bots with no player nearby now find their enemies (before, about 9 in 10 never did).
* Pasting a map is destructive and can't be fully undone for the big capitals. Back up first.

## Fabric edition
`Homebase-<version>-Fabric-1.21.11.jar` is a server-side mod (players need no mod). See [homebase-fabric](../homebase-fabric/README.md). It has the armies, maps and cannons, not the 171 SMP features.

## Install
1. Use Paper 1.21.11 or newer (or a Paper fork) on Java 21.
2. Put `Homebase-1.7.0.jar` in `plugins/` (optionally VexBot too) and start the server.
3. In game, run `/homebase` as an op. Turn features on in the panel. Then run `/homebase selftest` once.

## Rollback
* Every settings save first snapshots the config to `plugins/Homebase/backups/config/`. `/homebase rollback` lists the snapshots and `/homebase rollback <#>` restores one.
* `/homebase backup` zips your worlds (needs Staff › Backups to be on).
* To remove the plugin, stop the server and delete the jar. Homebase changes nothing in vanilla data except the world edits you made yourself.

## Commands (main ones)
* `/homebase` — panel. Subcommands: `status`, `selftest [quick]`, `toggle`, `set`, `reload`, `rollback`, `give`, `lag`, `backup`, `grief`, `worlds`, `unstable`, `glitch`, `ranked`, `hearts`, `recipe`, `undo`, `event`, `koth`, `reports`, `export`, `chunkloader`, `vexbot`, `null watch|stop`, `witherking`, `warden`, `nulltitan`
* `/bot spawn|army|war|walk|follow|stay|list|remove|trader`
* Mirror bots & drills: `/bot watch|confirm|cancel`, `/bot style|rematch|record`, `/bot save|load|styles|forget`, `/bot dummy [remove]`, `/bot formation <circle|line|wall|wedge|off>`, `/bot attack [player]`, and `/homebase null watch|stop` (five Null learn how you fight and then guard you)
* `//wand //pos1 //pos2 //set //replace //copy //paste //undo //sphere //hsphere //cyl //hcyl //pyramid //hpyramid //brush` and `/schem list|load|paste`
* Players: `/kit rules`, `/kits`, `/duel`, `/teams`, `/shop`, `/pv`, `/bounty`, `/report`, `/event`, `/afk`, `/sit`, `/trash`, `/skin`, `/home`, `/sethome`, `/tpa`, `/rtp`, `/spawn`, `/back`, `/trust`, `/nick`, `/withdraw` (Lifesteal)
* Staff: `/hipban /hunipban /hban /hmute /hkick /hwarn /history /vanish /staffmode /freeze /invsee /endersee /sc /clearchat /bc`

## What is verified
CI does three things:
1. Compiles against `paper-api 1.21.11-R0.1-SNAPSHOT` and runs unit tests: registry counts, stacking maths, parsers, shapes, patterns, the litematic reader and the real Null Capital file.
2. Boots a real Paper 1.21.11 server twice and runs `/homebase selftest`. The self-test:
   * switches every implemented feature on and off
   * builds every panel dialog
   * checks bans
   * runs a World Edit sphere and undo, and checks the 30 ms cap
   * parses Null Capital
   * spawns and ticks all five bot archetypes
3. Stacks all nine modes and restarts the server.

Not tested by CI: clicking the dialogs in a real client, and real players fighting.

SMP mode mechanics marked "original Homebase design" in the source are our own designs, inspired by public SMP series. They are not copies.
