# Null Arena — development project

This is a separate mod from Orbital TNT Cannon Survival, with its own build and mod ID. It is **not release-ready**. This is a server-side mod: vanilla clients do not install it. The cannon rod is a marked vanilla fishing rod. Build from this directory with Java 21: `./gradlew build`. The server requires Fabric Loader 0.19.5+, Fabric API 0.141.4+1.21.11, VexBot 3.2.0+mc1.21.11, Orbital+ 1.4.0+1.21.11, and Unstable Generation 1.0.7. These are not bundled.

## First experimental slice

`/null anvil rod` (operator level 2) gives a marked vanilla fishing rod. Aim at a block within 128 blocks and right-click to enqueue 45 vanilla falling anvils in three rotating rings, six spawns per tick globally. Anvils spawn 50 blocks above the target (limited by build height), fall under vanilla gravity, can hurt entities, and can alter terrain. The target area needs loaded chunks and open spawn positions; blocked/unloaded positions are skipped. It does not yet use a cast-and-reel bobber or Orbital+ rod linking. Normal fishing rods are unaffected. The cooldown is 30 seconds and queue limit four. This is not yet gameplay-tested.

Vanilla translated join/leave broadcasts are suppressed. Console logs remain intact; messages separately emitted by other mods may not be suppressed.

### Structure prototypes

- `/null anvil` builds a decorative 11×11 orbital-style anvil cannon machine 17 blocks ahead, at the executing player's feet height. It is not yet mechanically linked to the rod.
- `/null landmark spawn` builds an original compact blue 49×49 Overworld-NULL-capital-inspired town 40 blocks ahead, with two circular roads, six small houses, an approach avenue, and a central castle with four towers and a spire. This is an original interpretation, not an exact copy. It is not yet registered as a capturable landmark.
- Both commands require operator level 2; console sources use their execution position and build south. The entire build volume must be clear air, inside the border and height limits, loaded and free of entities. Blocks are placed at up to 100 per tick. If something obstructs or unloads during construction, placement stops; already placed blocks remain. A server shutdown can also leave a partial structure. These prototypes do not force-load chunks or overwrite existing blocks. Build on a flat, cleared area and back up your world.

### Totem and VexBot identity groundwork

`/null totem` gives a named, marked vanilla Totem of Undying with Curse of Vanishing. It does **not** summon guardians or implement special pop effects yet. `/null botcheck <name>` checks VexBot's public bot identity API, without changing or killing the named player. Essential VexBot API method signatures are checked at server startup.

### Guard settings (guardian spawning is not implemented yet)

`/null count <integer>` sets the desired guard count with a strict 1–150 clamp, `/null guards enabled <true|false>` toggles the feature, `/null status` displays the settings and `/null reload` reloads them. Changes are restricted to operators, saved to `config/null_arena.json` before applying, and malformed reloads leave live settings unchanged. The configuration is only groundwork; it does not spawn guards.

## Not implemented yet

VexBot/Orbital+/Unstable Generation integration beyond required metadata; Null guardians, potions, totem-pop behavior, orbital pearl, landmark persistence, landmark persistence and capture, and actual linking of the machine to the rod. Do not publish this prototype as fulfilling those requirements. Required IDs and versions were inspected from official artifacts. The actual dependency combination and public API behavior must pass dedicated-server integration testing; Unstable Generation is listed as singleplayer-only on its project page. The user selected a smaller blue Overworld capital; a licensed schematic would be needed for an exact recreation.
