# Orbital TNT Cannon Survival

A **server-only** Fabric mod for Minecraft 1.21.11. Vanilla 1.21.11 clients can join without installing the mod or Fabric API. Install Fabric Loader 0.18.1 or newer, Fabric API 0.141.4+1.21.11 or newer, and this mod's jar in the server's `mods` folder. Requires Java 21.

## Build

With JDK 21 and internet access to the Gradle, Fabric and Minecraft dependency repositories:

```sh
./gradlew build
```

The installable jar is `build/libs/orbital-tnt-cannon-survival-1.2.1.jar` (not the `-sources.jar`). On Windows use `gradlew.bat build`.

## Behavior

Every 600 server ticks (30 seconds at 20 TPS), the cannon locks the position and dimension of each online non-creative, non-spectator player. It warns that player on the action bar and plays piston and dispenser sounds at the locked position. **60 ticks after lock-on**, payload spawning begins; TNT then needs roughly two more seconds to fall 50 blocks in clear air, making the drop visible. Thus the requested warning text says “3s TO IMPACT”, but 3 seconds actually means time to payload release, not actual impact. At low TPS all times take longer in real seconds.

Difficulty controls the payload for both modes. Medium is the default. Counts are multiplied from the previous difficulty settings:

| Difficulty | Stab TNT | Nuke TNT | Blue wither skulls |
| --- | ---: | ---: | ---: |
| Easy (3×) | 36 | 48 | 48 |
| Medium (5×) | 90 | 120 | 120 |
| Hard (12×) | 360 | 480 | 240 |

Stab arranges TNT in a compact vertical stack with two blocks between spawn centers; near the build ceiling the stack widens as needed. Fuses are distributed over an 11–29 tick stagger window and adjusted for each spawn height. Nuke spreads its TNT across a wider golden-angle disk, with about two blocks or more between spawn centers and outward velocities. Both modes launch downward at one block per tick initially, so players can see the TNT fall. Both modes now spawn TNT at separate positions rather than stacking every entity in one point; stab is no longer an exact single-block column.

Wither mode rains ownerless, charged **blue wither skulls** in a spaced disk from the same altitude. They fly downward and explode on collision rather than using TNT fuses; missed loaded skulls tracked by the mod are discarded after 200 server ticks, even while paused. Skulls can damage entities and break terrain, including some blocks resistant to TNT. Actual damage depends on collision, vanilla game rules, and protection mods; this is not a literal redstone cannon or a guarantee that every block will break.

Payloads are spawned gradually, with a global limit of 12 entities per tick shared fairly across targets. This reduces spawn spikes and spreads the blast over time, but explosions and block drops can still cause significant lag. Queued volleys can take longer with multiple players. More payload means more explosions, not individually stronger TNT. **These large payloads can cause severe lag or crashes, especially with multiple players; counts are per player, per strike. Back up your world first.** Roofs, terrain, fluids, build-height limits, unloaded chunks, and explosions pushing TNT can change impacts. A deep, straight shaft and simultaneous detonations are not guaranteed with vanilla physics.

The countdown HUD shows time until the next **lock-on**, not impact; it is suppressed for a player's 3-second warning. All players can see the countdown, even when they are not eligible targets. Lock-on snapshots the mode, difficulty, coordinates and dimension, so movement, logout, dimension or game-mode changes after lock-on do not retarget or cancel a pending strike. No chunks are force-loaded. Strikes are scheduled even with no players present (there will simply be no targets).

## Commands

All commands require operator permission level 2 and work from the server console:

- `/orbitalcannon status` — show whether the cannon is enabled, its mode, difficulty, and countdown.
- `/orbitalcannon fire` — immediately lock on to eligible online players (the cannon must be enabled). The normal warning still applies.
- `/orbitalcannon toggle` — pause/resume, resetting the interval. Pausing cancels pending warnings and queued payloads but does not remove entities already spawned.
- `/orbitalcannon interval <seconds>` — set the lock-on interval (minimum 5); resets the countdown but does not cancel existing pending strikes.
- `/orbitalcannon mode stab`, `/orbitalcannon mode nuke`, or `/orbitalcannon mode wither` — choose the mode for future lock-ons.
- `/orbitalcannon difficulty <easy|medium|hard>` — set the difficulty for future lock-ons.
- `/orbitalcannon hud` — toggle the global countdown HUD; warnings always display.

Settings and pending strikes are in memory only and reset to enabled, 30 seconds, stab, medium difficulty, and HUD on when the server restarts. Tick-based scheduling does not persist across restarts.

## Design references

This mod is inspired by the **stab** and **nuke** shot concepts of player-built orbital cannons, not a recreation of their redstone machinery. [Orbital+](https://www.curseforge.com/minecraft/mc-mods/orbital) describes rod- and command-triggered systems based on cubicmetre's Mk.2; [orbital-strike+](https://modrinth.com/mod/orbital-strike+) describes a sky-to-bedrock stab and expanding TNT-ring nuke. This project instead uses automatic per-player targeting and 36–480 TNT or 48–240 blue skull vanilla payloads. It does not provide their rods, other weapons, giant blast radii, or guaranteed bedrock-piercing effects.

The [Unstable Universe wiki](https://unstable-universe-mc.fandom.com/wiki/Orbital_Wither_Cannon) describes Spoke’s wither cannon launching blue wither skulls; this mod is a server-side, automatic-player-targeting interpretation, not a reproduction of its scripted or redstone mechanics.

## Troubleshooting

Use `/orbitalcannon status` to check that the cannon is enabled, and `/orbitalcannon fire` for an immediate lock-on test. Only online players in Survival or Adventure are targeted. The server log reports the number of payload entities successfully spawned. Sky obstructions, unloaded chunks, spawn protections and explosion game rules can affect what you see and where projectiles hit.

[Orbital+](https://modrinth.com/mod/orbital-plus) describes a performance mode that minimizes explosion drops, and [Orbital Wither Cannons](https://www.planetminecraft.com/mod/orbital-wither-cannons/) describes batching skull spawns across ticks. This mod uses its own bounded spawn queue; it does not suppress block drops or modify global game rules.
