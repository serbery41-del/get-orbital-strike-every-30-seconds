# Homebase 1.0.0 (Paper 1.21.11+)

An all-in-one SMP plugin you run with one command: `/homebase`. Every feature has an on/off switch and a settings page in a native Minecraft dialog panel. The panel has a sidebar with Home, Combat, Items, World, Players, Staff, Plugins (SMP modes) and a locked Bosses section.

* **161 entries:** 158 modules plus 3 locked bosses. **117 work today.** The other 44 say **Coming soon** in the panel and can't be switched on.
* **9 stackable SMP modes:** Strength, Bliss, Unstable, Glitch, Infuse, Lifesteal, Ranked, Trim and Level. One resolver combines them:
  * damage boosts are capped
  * when several modes give the same potion effect, the strongest wins and levels never add up
  * one mode owns the base heart count
  * a snowball guard blocks kill rewards for farming
  * seasonal rotation is available
* **Bots:** practice bots come in stacked, archer, mace, spear and Slayer archetypes, each at easy, normal or hard. Hard bots strafe, crit, chase pearls and raise a shield when you swing. Armies are sized to the server's free resources. There are also the Unstable Null and Trader.
* **World Edit:** wooden-axe wand, `//set //replace //copy //paste //undo`, spheres, cylinders and pyramids (solid or hollow), plus brushes. All edits share at most **30 ms per tick**.
* **Schematics:** `.litematic` files can be loaded and pasted. Null Capital is bundled (348×333×348, 1,735,752 blocks). Sign text and chest contents are not restored.
* **Local only:** settings live in `config.yml` and player data in `data.yml`. There are no licence checks, no network calls and no player-slot caps.

Admins need `homebase.admin`; players only get `/kit rules` (server rules, the active modes and the ban list). Staff tools need `homebase.staff`; `homebase.exempt` bypasses item bans.

## Install
1. Use Paper 1.21.11 or newer (or a Paper fork) on Java 21.
2. Put `Homebase-1.0.0.jar` in `plugins/` and start the server.
3. In game, run `/homebase` as an op. Turn features on in the panel. Then run `/homebase selftest` once.

## Rollback
* Every settings save first snapshots the config to `plugins/Homebase/backups/config/`. `/homebase rollback` lists the snapshots and `/homebase rollback <#>` restores one.
* `/homebase backup` zips your worlds (needs Staff › Backups to be on).
* To remove the plugin, stop the server and delete the jar. Homebase changes nothing in vanilla data except the world edits you made yourself.

## Commands (main ones)
* `/homebase` — panel. Subcommands: `status`, `selftest [quick]`, `toggle`, `set`, `reload`, `rollback`, `give`, `lag`, `backup`, `grief`, `worlds`, `unstable`, `glitch`, `ranked`, `hearts`
* `/bot spawn|army|walk|follow|stay|list|remove|trader`
* `//wand //pos1 //pos2 //set //replace //copy //paste //undo //sphere //hsphere //cyl //hcyl //pyramid //hpyramid //brush` and `/schem list|load|paste`
* Players: `/kit rules`, `/home`, `/sethome`, `/tpa`, `/rtp`, `/spawn`, `/back`, `/trust`, `/nick`, `/withdraw` (Lifesteal)
* Staff: `/hban /hmute /hkick /hwarn /history /vanish /staffmode /freeze /invsee /endersee /sc /clearchat /bc`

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
