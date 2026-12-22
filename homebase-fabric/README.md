# Homebase for Fabric 1.21.11 (server side)

Bot armies, cannons, NULL items, kits, maps, and core SMP/utility features as a native Fabric mod. Everything runs on the server, so vanilla clients can join.

If you need the full 177-feature plugin (all nine SMP modes, World Edit, bosses, staff moderation, mirror bots, Unstable Trader, dialog panel), run the Paper plugin through Cardboard instead — see [the plugin README](../homebase/README.md#the-full-plugin-on-fabric-experimental).

## Install
1. Fabric Loader 0.18.1 or newer on a Minecraft 1.21.11 server, Java 21.
2. Put Fabric API and `Homebase-1.7.0-Fabric-1.21.11.jar` in `mods/`.
3. Don't run the Paper plugin on the same server; pick one.

## Use
**Operators:**
* `/hb` opens a chest menu: Armies, Maps, Cannons & Null items, and **SMP & Tools**.
* `/hb kit` lists the 161 bundled kits; `/hb kit <name>` gives you one (**it replaces your inventory**).
* `/hb army <null|clown|kingdom|spears|archers|maces|slayers|mixed> [size]`
* `/hb war <army> <army> <size each>` and `/hb dismiss`
* **Bot orders & training:** `/hb follow`, `/hb stay`, `/hb walk [distance]`, `/hb formation <circle|line|wall|wedge|off>`, `/hb attack <player>`, `/hb dummy [remove]`
* **Events & toggles:** `/hb bloodmoon [minutes|stop]`, `/hb supplydrop`, `/hb feature [id] [on|off]` (`blood_moon`, `last_stand`, `auto_smelt`, `supply_drops`, `homes`, `player_warps`)
* **Admin utilities:** `/setspawn`, `/heal`, `/feed`, `/fly`
* `/hb give <nuke|stab|wither|arrows|pearl|dogs|mob|arrowrain|enderpearl|wind|anvil|sulfur|minecart|horn|totem>`
* `/hb maps` and `/hb maps load <name>`

**Players:**
* `/sethome [name]`, `/home [name]`, `/delhome <name>`, `/homes`, `/spawn`
* `/pwarp set <name>`, `/pwarp del <name>`, `/pwarp list`, `/pwarp <name>`
* `/afk`, `/trash`

Map packs (zips, `.schem`, `.litematic`) go in `config/homebase/maps/`. Schematics are pasted with their corner where you stand. **Pasting is destructive and has no undo.** A world inside a zip is unpacked to `hbmap_<name>`; set `level-name` to it in `server.properties` and restart to play it.

## Ported features & behavior
* **Bot shields & gapples:** `STACKED`, `CLOWN`, and hard `MACE`/`SPEAR` bots block frontal hits (axes disable shields for 5s); `STACKED` and `CLOWN` bots eat golden apples when low.
* **Totem of Null & Null AI:** spawns **50 Null** by default; Null spare their leader, anyone carrying a Totem of Null, and other Null; wander and do random actions when their leader is >100 blocks away (attacking approaching players without a Totem of Null); throw splash **Instant Health II** and **Turtle Master** potions to support their leader.
* **Clown army:** attacks anyone except invisible players or players wearing redstone Flow/Silence trim on all four armor pieces (`clownsoldier` kit). Leader wears the `clown` kit; clowns use cobwebs and lava.
* **Blood moon, Last stand, Auto smelt, Supply drops, Homes, Player warps** persisted in `config/homebase/state.properties`.
* **Silent cannons:** `anvil` and `sulfur` cannons add no sounds, particles or messages; `minecart` cannon drops TNT minecarts and breaks blocks.

## Limits
* At most 500 bots; bot thinking is capped at 6 ms per tick.
* Bots are vanilla mannequins. They are not in the tab list and don't count as players. NULL here are Homebase's own bots; this edition does not use VexBot.
* Still Paper/Cardboard-only: the nine SMP modes, duels, bosses, World Edit, staff moderation/anti-cheat, mirror bot learning, Unstable Trader, and live world loading without restart.
* Only blocks are restored from schematics (no chest contents or sign text).

## Build
`./gradlew build` here. The pure-Java code and schematics are shared with `../homebase`.
