# SilentTweaks

A **fully silent** server-side lag-optimization mod for Minecraft **1.21.11** (Fabric).
It sends **zero chat messages** — no announcements, no command output, nothing.
Everything is driven by `config/silenttweaks.json`, generated on first boot.

## The 9 optimizations

1. **Scheduled item clearing** — dropped items older than the configured age (default 120 s)
   are removed during a periodic sweep (default every 60 s). Works alongside #6.
2. **XP orb clearing** — experience orbs older than the configured age (default 120 s) are
   removed every 2 minutes. Vanilla orbs otherwise linger for 10 minutes each.
3. **Stuck projectile clearing** — arrows/tridents stuck in the ground (they persist forever
   in vanilla) are removed every 2 minutes.
4. **Falling-block cap** — at most N falling sand/gravel/TNT entities per chunk (default 32);
   excess is removed, killing sand-machine lag spikes.
5. **Per-chunk entity soft cap** — total junk entities (items + projectiles + falling blocks)
   per chunk capped (default 60); oldest items go first.
6. **Shorter item despawn (mixin)** — dropped items despawn after 2400 ticks (120 s) instead
   of vanilla's 6000 (300 s). Infinite-materials items are exempt.
7. **Entity activation ranges (mixin)** — mobs farther than 48 blocks from every player tick
   only every 4th tick. Anything near a player, and all vehicles/passengers, tick normally.
8. **Hostile mob soft cap** — at most N monsters per chunk (default 24); only monsters far
   from players (default >40 blocks) are culled, furthest first. Nearby fights are untouched.
9. **MSPT governor** — measures real tick time; while the server is above the threshold
   (default 35 mspt) activation thins to every 8th tick and clearing ages halve automatically,
   relaxing again when the server recovers (with hysteresis).

## Usage

1. Install [Fabric Loader](https://fabricmc.net/use/) 0.20.1+ and [Fabric API](https://modrinth.com/mod/fabric-api)
   `0.141.7+1.21.11` on the server. No client install needed (pure server-side).
2. Drop `silenttweaks-1.0.0.jar` into `mods/`, start the server.
3. Tune `config/silenttweaks.json`, restart to apply. That's it — players see nothing.

## Build

```bash
./gradlew build          # → build/libs/silenttweaks-1.0.0.jar
./gradlew runServer      # smoke-run a dev server (working dir: run/)
```

Requires Java 21. Uses Mojang official mappings via Fabric Loom — no Yarn needed.
