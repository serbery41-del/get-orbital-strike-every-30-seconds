# Null Arena — development project

This is a separate mod from Orbital TNT Cannon Survival, with its own build and mod ID. It is **not release-ready**. Both clients and server need this mod because it registers a custom item. Build from this directory with Java 21: `./gradlew build`.

## First experimental slice

`/null anvil rod` (operator level 2) gives a special fishing-rod-looking item. Aim at a block within 128 blocks and right-click to enqueue 45 vanilla falling anvils in three rotating rings, six spawns per tick globally. Anvils spawn 50 blocks above the target (limited by build height), fall under vanilla gravity, can hurt entities, and can alter terrain. The target area needs loaded chunks and open spawn positions; blocked/unloaded positions are skipped. It does not yet use a cast-and-reel bobber or Orbital+ rod linking. Normal fishing rods are unaffected. The cooldown is 30 seconds and queue limit four. This is not yet gameplay-tested.

Vanilla translated join/leave broadcasts are suppressed. Console logs remain intact; messages separately emitted by other mods may not be suppressed.

## Not implemented yet

VexBot/Orbital+/Unstable Generation dependency metadata and compatibility checks; Null guardians, potions, totem-pop behavior, orbital pearl, persistence, capital structure and landmark capture. Do not publish this prototype as fulfilling those requirements. Exact external mod IDs, licenses, and supported APIs must be verified before wiring hard dependencies. Unstable Generation is listed as singleplayer-only and dedicated-server compatibility must be verified. The user must decide whether the Overworld or End capital is intended and provide a licensed schematic if an exact recreation is wanted.
