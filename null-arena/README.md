# Null Arena — development project

This is a separate mod from Orbital TNT Cannon Survival, with its own build and mod ID. It is **not release-ready**. This is a server-side mod: vanilla clients do not install it. The cannon rod is a marked vanilla fishing rod. Build from this directory with Java 21: `./gradlew build`. The server requires Fabric Loader 0.19.5+, Fabric API 0.141.4+1.21.11, VexBot 3.2.0+mc1.21.11, Orbital+ 1.4.0+1.21.11, and Unstable Generation 1.0.7. These are not bundled.

## First experimental slice

`/null anvil rod` (operator level 2) gives a marked vanilla fishing rod. Aim at a block within 128 blocks and right-click to enqueue 45 vanilla falling anvils in three rotating rings, six spawns per tick globally. Anvils spawn 50 blocks above the target (limited by build height), fall under vanilla gravity, can hurt entities, and can alter terrain. The target area needs loaded chunks and open spawn positions; blocked/unloaded positions are skipped. It does not yet use a cast-and-reel bobber or Orbital+ rod linking. Normal fishing rods are unaffected. The cooldown is 30 seconds and queue limit four. This is not yet gameplay-tested.

Vanilla translated join/leave broadcasts are suppressed. Console logs remain intact; messages separately emitted by other mods may not be suppressed.

### Structure prototypes

- `/null anvil` builds a decorative 11×11 orbital-style anvil cannon machine 17 blocks ahead, at the executing player's feet height. It is not yet mechanically linked to the rod.
- `/null landmark spawn` is **destructive**: it places the user-supplied full above-ground NULL Capital capture, recolored in blue. It replaces or clears **every block** in a 348×226×348 volume beginning near the executor's height, with its center roughly 200 blocks ahead (chunk-aligned). Existing builds, containers and their contents in that volume are permanently deleted. It loads/generates chunks one at a time and runs over many ticks; it can take a long time and cause lag. If the server pauses when empty, construction pauses until a player returns; set `pause-when-empty-seconds=-1` in server.properties if it must continue without players. It refuses an out-of-border or out-of-height volume and stops if a player enters the active chunk. Other entities are not removed and may be harmed. Back up the world first. `/null landmark cancel` stops future work but **does not undo** changes; shutdown leaves a partial build. The schematic's entities, block-entity data (including inventories and sign text), and command blocks are not copied. The capture was made in Minecraft 26.2; block IDs and states are checked against 1.21.11, and a full build completed in a disposable server test; it has not yet been visually inspected in-game. It is not capturable yet.
- Both commands require operator level 2; console sources use their execution position and build south. The anvil machine still requires an empty loaded volume and never overwrites existing blocks.

### Totem and VexBot identity groundwork

`/null totem` gives a named, marked vanilla Totem of Undying with Curse of Vanishing. It does **not** summon guardians or implement special pop effects yet. `/null botcheck <name>` checks VexBot's public bot identity API, without changing or killing the named player. Essential VexBot API method signatures are checked at server startup.

### Guard settings (guardian spawning is not implemented yet)

`/null count <integer>` sets the desired guard count with a strict 1–150 clamp, `/null guards enabled <true|false>` toggles the feature, `/null status` displays the settings and `/null reload` reloads them. Changes are restricted to operators, saved to `config/null_arena.json` before applying, and malformed reloads leave live settings unchanged. The configuration is only groundwork; it does not spawn guards.

## Not implemented yet

VexBot/Orbital+/Unstable Generation integration beyond required metadata; Null guardians, potions, totem-pop behavior, orbital pearl, landmark persistence, landmark persistence and capture, and actual linking of the machine to the rod. Do not publish this prototype as fulfilling those requirements. Required IDs and versions were inspected from official artifacts. The actual dependency combination and public API behavior must pass dedicated-server integration testing; Unstable Generation is listed as singleplayer-only on its project page. The included capital comes from a user-supplied schematic; confirm permission before redistributing it outside this project.
