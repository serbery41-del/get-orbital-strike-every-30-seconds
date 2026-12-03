# Orbital TNT Cannon Survival

A **server-only** Fabric mod for Minecraft 1.21.11. Vanilla 1.21.11 clients can join without installing the mod or Fabric API. Install Fabric Loader 0.18.1 or newer, Fabric API 0.141.4+1.21.11 or newer, and this mod's jar in the server's `mods` folder. Requires Java 21.

## Build

With JDK 21 and internet access to the Gradle, Fabric and Minecraft dependency repositories:

```sh
./gradlew build
```

The installable jar is `build/libs/orbital-tnt-cannon-survival-1.0.0.jar` (not the `-sources.jar`). On Windows use `gradlew.bat build`.

## Behavior

Every 600 server ticks (30 seconds at 20 TPS), the cannon locks the position and dimension of each online non-creative, non-spectator player. It warns that player on the action bar and plays piston and dispenser sounds at the locked position. **60 ticks after lock-on**, the payload is spawned; TNT then needs roughly another second to fall 50 blocks. Thus the requested warning text says “3s TO IMPACT”, but 3 seconds actually means time to payload release, not actual impact. At low TPS all times take longer in real seconds.

Stab launches 18 TNT at the locked X/Z, with fuses staggered by one tick; nuke launches 24 TNT in three velocity rings with the same fuse. The initial fuse estimates unobstructed flight using vanilla gravity and drag and adjusts for the build-height cap. All TNT is ordinary vanilla TNT: roofs, terrain, fluids, height limits, chunk unloading, lag, and explosions pushing other TNT can cause early/late impacts or scatter. In particular, a deep, straight shaft and simultaneous surface detonations cannot be guaranteed with vanilla TNT physics. TNT explosions follow the server's game rules and protection mods. This mod can cause extensive permanent terrain damage; back up your world first.

The countdown HUD shows time until the next **lock-on**, not impact; it is suppressed for a player's 3-second warning. All players can see the countdown, even when they are not eligible targets. Lock-on snapshots the mode, coordinates and dimension, so movement, logout, dimension or game-mode changes after lock-on do not retarget or cancel a pending strike. No chunks are force-loaded. Strikes are scheduled even with no players present (there will simply be no targets).

## Commands

All commands require operator permission level 2 and work from the server console:

- `/orbitalcannon toggle` — pause/resume, resetting the interval. Pausing cancels pending warnings but does not remove TNT already spawned.
- `/orbitalcannon interval <seconds>` — set the lock-on interval (minimum 5); resets the countdown but does not cancel existing pending strikes.
- `/orbitalcannon mode stab` or `/orbitalcannon mode nuke` — choose the mode for future lock-ons.
- `/orbitalcannon hud` — toggle the global countdown HUD; warnings always display.

Settings and pending strikes are in memory only and reset to enabled, 30 seconds, stab, and HUD on when the server restarts. Tick-based scheduling does not persist across restarts.

## Design references

This mod is inspired by the **stab** and **nuke** shot concepts of player-built orbital cannons, not a recreation of their redstone machinery. [Orbital+](https://www.curseforge.com/minecraft/mc-mods/orbital) describes rod- and command-triggered systems based on cubicmetre's Mk.2; [orbital-strike+](https://modrinth.com/mod/orbital-strike+) describes a sky-to-bedrock stab and expanding TNT-ring nuke. This project instead uses automatic per-player targeting and deliberately small 18/24-TNT vanilla payloads. It does not provide their rods, other weapons, giant blast radii, or guaranteed bedrock-piercing effects.
