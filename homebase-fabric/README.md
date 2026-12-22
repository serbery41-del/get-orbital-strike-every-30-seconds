# Homebase for Fabric 1.21.11 (server side)

Bot armies, cannons, NULL items and maps as a Fabric mod. Everything runs on the server, so vanilla clients can join.
It is a smaller edition than the [Paper plugin](../homebase/README.md): it does not include the SMP modes, staff tools,
World Edit, kits or the other plugin features.

## Install
1. Fabric Loader 0.18.1 or newer on a Minecraft 1.21.11 server, Java 21.
2. Put Fabric API and `Homebase-1.4.0-Fabric-1.21.11.jar` in `mods/`.
3. Don't run the Paper plugin on the same server; pick one.

## Use (operators only)
* `/hb` opens a chest menu: Armies, Maps, Cannons and Null items.
* `/hb army <null|clown|kingdom|spears|archers|maces|slayers|mixed> [size]`
* `/hb war <army> <army> <size each>` and `/hb dismiss`
* `/hb give <nuke|stab|wither|arrows|pearl|horn|totem>`
* `/hb maps` and `/hb maps load <name>`

Map packs (zips, `.schem`, `.litematic`) go in `config/homebase/maps/`. Schematics are pasted with their corner where
you stand. **Pasting is destructive and has no undo.** A world inside a zip is unpacked to `hbmap_<name>`; set
`level-name` to it in `server.properties` and restart to play it.

## Limits
* At most 500 bots; bot thinking is capped at 6 ms per tick.
* Bots are vanilla mannequins. They are not in the tab list and don't count as players. NULL here are Homebase's own
  bots; this edition does not use VexBot.
* Only blocks are restored from schematics (no chest contents or sign text).

## Build
`./gradlew build` here. The pure-Java code and schematics are shared with `../homebase`.
