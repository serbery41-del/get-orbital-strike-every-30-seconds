# Homebase for Fabric 1.21.11 (server side)

Bot armies, cannons, NULL items, kits and maps as a Fabric mod. Everything runs on the server, so vanilla clients can join.

**It does not yet have everything the [Paper plugin](../homebase/README.md) has.** If you need those features on
Fabric, run the Paper plugin through Cardboard instead of this mod (see
[the plugin README](../homebase/README.md#the-full-plugin-on-fabric-experimental)). Still missing here: the nine SMP modes,
duels, bosses, World Edit, staff tools, the settings panel, the Unstable Trader, bot shields/gapples/walk/stay and
loading extracted worlds without a restart. These are not Fabric limits; they are not ported yet.

## Install
1. Fabric Loader 0.18.1 or newer on a Minecraft 1.21.11 server, Java 21.
2. Put Fabric API and `Homebase-1.7.0-Fabric-1.21.11.jar` in `mods/`.
3. Don't run the Paper plugin on the same server; pick one.

## Use (operators only)
* `/hb` opens a chest menu: Armies, Maps, Cannons and Null items.
* `/hb kit` lists the 161 bundled kits; `/hb kit <name>` gives you one (**it replaces your inventory**).
* `/hb army <null|clown|kingdom|spears|archers|maces|slayers|mixed> [size]`
* `/hb war <army> <army> <size each>` and `/hb dismiss`
* `/hb give <nuke|stab|wither|arrows|pearl|dogs|mob|arrowrain|enderpearl|wind|anvil|sulfur|minecart|horn|totem>`
* `/hb maps` and `/hb maps load <name>`

Map packs (zips, `.schem`, `.litematic`) go in `config/homebase/maps/`. Schematics are pasted with their corner where
you stand. **Pasting is destructive and has no undo.** A world inside a zip is unpacked to `hbmap_<name>`; set
`level-name` to it in `server.properties` and restart to play it.

## Clown army, Null and silent cannons
* Clown bots attack any player or bot on their own unless it is invisible or wears redstone Flow/Silence trim on all
  four armour pieces (the `clownsoldier` kit). Their owner is safe, and whoever attacks them is fought anyway.
* Null wear the `nullsolider` kit and are solid black (no resource pack needed).
* Each clown army has a leader wearing the `clown` kit. Clowns trap targets with cobwebs, then pour lava into them.
* The `minecart` cannon drops TNT minecarts on your target. It breaks blocks.
* `anvil` and `sulfur` cannons add no sounds, particles or messages. Sulfur cubes don't exist in 1.21.11, so the cube
  is a lookalike (yellow glass with TNT inside). Vanilla hurt sounds on whoever is hit still happen.

## Limits
* At most 500 bots; bot thinking is capped at 6 ms per tick.
* Bots are vanilla mannequins. They are not in the tab list and don't count as players. NULL here are Homebase's own
  bots; this edition does not use VexBot.
* Only blocks are restored from schematics (no chest contents or sign text).

## Build
`./gradlew build` here. The pure-Java code and schematics are shared with `../homebase`.
