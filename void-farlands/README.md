# Void Farlands — Fabric 1.21.11

One **server-only** mod: unstable Nether roof farlands, the Under-End, and invisible-player stealth. Vanilla 1.21.11 clients can join. No custom blocks, items, entities, packet types, resource pack, or client installation for this mod.

## 1.2.1 — redstone preservation, stronger PvP loot, silent gameplay

- Capital redstone/machinery blocks now retain **their original IDs and block states**:
  wires, repeaters, comparators, pistons, hoppers, dispensers/droppers, lamps, redstone
  torches/blocks/ores, rails, levers, buttons, pressure plates, doors/trapdoors and related
  components. Dungeon overlays also leave these original positions intact.
- Original containers are retained **empty**, not filled with dungeon loot or copied source
  inventories. Machinery block entities are created normally. Source entities, commands,
  inventories, scheduled ticks and portal/spawner data are still not imported; this is not
  a saved running-world simulation. Live machinery can add normal redstone/ticking load.
- The **49 dedicated dungeon chests** now favor enchanted diamond armor/weapons and include
  diamond spears, diamond axes, breeze rods, wind charges and splash combat potions.
- Each dedicated chest has one independent **2.5% (1 in 40)** chance of **one enchanted
  golden apple**, separate from its normal food, potion and gear rolls. This is a chance
  per chest, not a guaranteed quota across the city. No Netherite sets or Elytra added.
- Removed all custom chat **and action-bar announcements** for pearl return, compass use
  and reality surges. Those mechanics still work silently; compass binding still updates
  the item. Server-console diagnostics remain available. Vanilla player chat, commands,
  advancements and death messages are not globally disabled.

**Upgrade:** existing city blocks are not automatically repasted, because that would
undo mining/building and refill containers. The redstone restoration affects **new city
chunks**. Unopened dedicated chests using the loot table get the improved drops; chests
whose inventories were already generated stay unchanged. Back up before any manual
region regeneration. The location remains X=20,000, Z=300,000 in the Under-End.

## 1.2.0 — one-of-a-kind Null Capital

The supplied **Null Capital Creds: URG, UBL & UR** schematic (embedded author **Nevrend**)
now forms a single fixed landmark in the **Under-End**, centered at **X=20,000, Z=300,000**.
There is no random-spawn copy or structure pool entry: this is the only natural location.

- Full-size **1,094 × 1,098 × 384** source geometry retained, not a miniature replacement.
- Bounds: X **19,453–20,546**, Z **299,451–300,548**, Y **0–383**.
- End stone, purpur, obsidian, dark masonry, purple glazing and End lighting replace ordinary
  terrain and building materials. Ordinary stone/deepslate/ores are replaced, except redstone ores preserved in 1.2.1.
- Existing caves have dressed End-stone-brick surfaces. **49 new connected dungeon chambers**
  sit within the underground layer, linked by enclosed, lit corridors with solid floors.
- Dungeon defenders reuse the existing one-time sentinel encounters and server-wide mob cap;
  no imported spawners or entity swarms are enabled.
- Each chamber contains one finite PvP chest: golden apples, food, arrows, pearls, XP,
  Strength/Swiftness/Healing/Fire Resistance/Regeneration potions, shields and moderately
  enchanted iron/diamond gear. Enchanted golden apples are a separate 2.5% roll as of 1.2.1; no Elytra or Netherite sets.
- Surface dungeon entrance: **X=19,996, Y=130, Z=299,515**. A ladder connects it to the
  dungeon corridor level around Y=41. Example admin visit:

  ```mcfunction
  /execute in voidfarlands:under_end run tp @s 19996.5 130 299515.5
  ```

- Imported entities, inventories, signs, spawners, portals and liquids
  are stripped; original redstone machinery is preserved as of 1.2.1. Source credits are preserved in `structures/capital/ATTRIBUTION.md` and
  both distributions; the original user-supplied Litematic is included in the sources JAR.
- Under-End build height is expanded to **384** to retain the tallest original towers.
  Existing islands and arrival platforms stay at their previous heights.

### Generation and upgrade safety

Set `"capitalEnabled": false` in `config/voidfarlands.json` to disable future capital
chunk generation. It defaults to true. No client mod, Litematica or WorldEdit is required.

The capital is **native chunk worldgen**, not an enormous live `/paste`: only the current
chunk's compressed slice is decoded on its normal worldgen worker. No full schematic is
loaded into Java memory, no other chunks are force-loaded, and no server-tick mega-paste
runs. Lighting and saving follow normal Minecraft chunk generation. This is still a very
large, detailed landmark: generating/exploring the entire city costs more CPU, disk and
lighting work than sparse ruins. Do not force-load all 4,900 chunks at once.

**New chunks only.** Existing terrain/player builds are never overwritten. If these
coordinates were already explored, back up the world and use a fresh test world or
carefully regenerate only the intended unoccupied region with your normal admin tools.
Ordinary chunk saves prevent regeneration after restart: mined blocks and emptied chests
stay changed. `/place feature` deliberately cannot paste or refill this landmark.
There is no automatic loot replenishment or resurrection of destroyed sections.
The fixed location is Under-End only; other dimensions are untouched.

## 1.1.0 exploration update

- **Pearl return:** in `voidfarlands:under_end`, throw a normal ender pearl into empty void. When the owned projectile falls below Y=0, it is consumed/intercepted and you return to the **normal End obsidian platform at X=100, Y=49, Z=0**. The floor is rebuilt at Y=48 and three blocks of headroom are cleared. Destination chunks load asynchronously. Throwing onto a block still behaves like an ordinary pearl; other dimensions are unchanged. No client mod needed.
- **Broader, restrained loot:** eight themed tables with **83 common possible items per table**, plus separately weighted iron tools, food, books, occasional gems and rare gear. Pearls have low weight and stacks of only 1–2. One rare roll per chest, overwhelmingly empty: no Elytra, bulk diamond stacks or full Netherite sets. Each structure family now references its own table. Unopened old chests use compatibility aliases; opened inventories are untouched.
- **18 geometry variants:** intact, fractured and arcane layouts for each of six families, plus native random rotation in the Under-End. Different roof/wing collapses, columns, side entrances and shrine aisles—not only color swaps. All Under-End families share one mutually exclusive placement grid instead of four overlapping grids.
- **Defenders:** discovered naturally generated ruins spawn 2 vanilla sentinels on player approach (within 64 blocks). Shulkers defend Under-End ruins; skeletons/blazes defend completed Nether roof ruins. Persistent per-structure markers prevent respawning loot farms. Peaceful difficulty is respected. At most one new encounter per tick and **32 tagged defenders loaded server-wide** by default. No perpetual spawners. Discovery only inspects loaded chunks; manual `/place template` builds are not automatically registered as encounters.
- **Extra feature — Void Compass / cartographer caches:** rare cartographer supply bundles include maps/compasses. Right-click any compass in the Under-End to bind it to the nearest **already discovered, loaded** ruin within 512 blocks. It never forces unexplored terrain generation.
- **Extra feature — Reality Surges:** one in four encounters adds a third Rift Sentinel. Defeat the group with at least one player-attributed kill to reveal a small bonus chest. Surge rewards are deliberately modest. Announcements are removed in 1.2.1. Rewards require the encounter to stay loaded; unfinished surge tracking does not survive a restart, but killed guards do not respawn.

New config defaults (existing config files automatically inherit missing fields):

```json
{
  "pearlReturnEnabled": true,
  "defendersEnabled": true,
  "ruinCompassEnabled": true,
  "realitySurgesEnabled": true,
  "defendersPerStructure": 2,
  "maxLoadedDefenders": 32,
  "realitySurgeChance": 4
}
```

All spaced void-hit behavior and 1.0.1 lag fixes remain. Replace the old JAR, restart, and explore new chunks for the new layouts. Old naturally generated Under-End structures can receive defenders on first discovery; old roof structures without completed-template metadata are not retrofitted. The game remains server-only and vanilla-client compatible.

## 1.0.2 architecture and void pacing update

- Replaced all six old procedural builds with **adaptations of real online Repurposed Structures NBT schematics**, pinned to its Minecraft 1.21.11 source. Four-column pyramid sanctuary, framed-window archive vault, two-span ruined bridge, basalt shrine/obelisk, balcony watchtower and suspended pillar monument. Sources, SHA-256 hashes, modifications and LGPL-3.0 asset notices are in [`structures/ATTRIBUTION.md`](structures/ATTRIBUTION.md).
- These are vanilla-only adaptations: no upstream mod needed. Removed spawners, entities, redstone traps, flowing lava, jigsaw markers and external loot references. Source schematics and licenses are included with the JAR; generator source is provided with the source JAR.
- **Two void hits are now 20 ticks (about one second at 20 TPS) apart**, not on consecutive ticks. During the interval the fall is held below the End and additional vanilla void hits are suppressed. Other damage is not disabled. After the second hit, transfer occurs once the asynchronous destination is ready.
- Configure `"voidDamageIntervalTicks": 20` in `config/voidfarlands.json`; use `40` for about two seconds or `60` for three. Range: 2–200 ticks. Old configs use the new default automatically.
- All 1.0.1 lag fixes remain. Nether roof structures still fit within a single chunk and build in budgeted layers.

![Actual template previews, simplified block models](previews/architecture-overview.png)

Replace the old JAR and restart. Existing structures are **not rebuilt**; explore new chunks or use `/place template voidfarlands:<name>` to see the new designs. The previews render actual final NBT block positions; they are not in-game screenshots and use simplified block models.

## 1.0.1 performance update

Replace the old mod JAR (do not keep both) and restart. Existing saves and config files are supported; missing settings use the new defaults. Back up the world first.

- Roof towers are placed one horizontal layer at a time, with a default limit of **2 layers (at most 450 template cells) per tick** and a **2 ms soft scheduling budget**. An individual world operation may exceed that budget; this is not a hard MSPT guarantee.
- Only successful structure candidates enter a capped queue (**256** by default). Queued work stores coordinates rather than retaining chunk objects. Unloaded chunks are never synchronously regenerated for decorations. Queue overflow/unloading/disabling skips unfinished decoration rather than blocking the server; existing placed blocks remain.
- Under-End destination chunks are requested asynchronously. After the two damage ticks, players are briefly held safely below the End with further void damage suppressed until arrival chunks are ready. No blocking future waits; at most one platform is prepared per tick, and unchanged platform/air blocks are skipped.
- Anomaly particles reduced from 36 to 12 per pulse; checks are staggered by player, every 10 seconds instead of every 5.
- Audio crossfade uses an interpolated lookup table instead of per-sample trigonometry. Voice codecs are reused between utterances and cleaned up after inactivity; failures back off instead of retrying native codec setup every packet.
- Invisibility snapshots are published only when changed; avoid Tab-packet rewriting when nobody in a packet is invisible. Diagnostic hit logging is off by default.

Optional settings in `config/voidfarlands.json` (old configs need not be deleted):

```json
{
  "roofLayersPerTick": 2,
  "roofBudgetMillis": 2.0,
  "maxPendingRoofStructures": 256
}
```

For slower servers use `roofLayersPerTick: 1`, `roofBudgetMillis: 1.0`; `anomaliesEnabled: false` also reduces effects. These settings cannot eliminate the cost of Minecraft generating brand-new terrain, other mods, or network/client lag. No measured overall TPS improvement is claimed without a profile of your server.

## Install

- Minecraft **1.21.11**, Java **21**, Fabric Loader **0.18.1+** (tested with 0.19.5).
- Install Fabric API **0.139.4+1.21.11** and `void-farlands-1.2.1+1.21.11.jar` in the **server's** `mods/` folder.
- Optional: Simple Voice Chat for Fabric 1.21.11 on the server enables the deeper-voice integration. Speaking/listening players must install Simple Voice Chat on their clients, as usual. Vanilla players can still join, but do not have voice chat. This mod does not bundle SVC or require it to start. Set SVC `force_voice_chat=false` to keep vanilla access.
- Back up your world first. Restart after installation/config changes. Keep the mod/datapack installed while players are in the custom dimension.

## Nether roof farlands

First launch creates `config/voidfarlands.json`. These **three** conditions must all hold:

```json
{
  "requireUnstableGeneration": true,
  "unstableGenerationEnabled": true
}
```

```
/gamerule voidfarlands:unstable_generation true
```

New Nether chunks at `|X| >= 12,500,000` **or** `|Z| >= 12,500,000` may receive fractured obsidian/blackstone/crying-obsidian spires, monoliths and rare loot, strictly at Y=128 and above. Long integer coordinate checks and seeded chunk placement avoid float precision bugs. The gamerule defaults to **false**: no Nether additions until explicitly enabled. Both config flags are mandatory, not a bypass switch. This is a self-contained unstable-generation mode; an unrelated mod with that name is not required or detected.

Existing chunks are not retroactively decorated. Disabling the config/rule stops new additions and anomalies; already-created blocks/chests remain. Normal Nether terrain and all blocks below the roof are unchanged. Near far-roof players, occasional levitation/darkness, portal particles and collision-checked short teleports create reality anomalies. `anomaliesEnabled` can disable these. `structureChance` (default 9) is the per-new-chunk denominator.

## Under-End

`voidfarlands:under_end` is a real datapack dimension with a dark purple-black End sky, custom biome, vanilla End island noise terrain, and four native Jigsaw structure sets: void sanctums, ruined bridges, suspended monoliths, loot vaults. Separate NBT templates also support `/place template voidfarlands:<name>`. Rare vaults contain enchanted spears, books (including Lunge/Mending), diamonds, pearls and Netherite upgrade templates.

The “600 blocks below” relationship is **conceptual**, not two physically stacked dimensions. Minecraft dimensions have independent coordinate systems; as requested, transition triggers at **End Y < 0**, not Y=-600. A falling, non-spectator player receives 4 health points of genuine void damage on each of **two hits spaced 20 server ticks apart**, then (once destination chunks are ready) travels to a safe 9x9 obsidian/end-stone platform at Under-End Y=180. Low-health players can die from those hits. Fall distance and velocity are reset; a short void-only damage cooldown (default 60 ticks) prevents follow-up void hits without granting combat invulnerability. Creative mode retains its normal damage immunity.

To return, throw a pearl into the Under-End void; administrators can also use ordinary teleport commands. `underEndEnabled` disables the transition; it does not remove the dimension.

## Invisible-player stealth

While invisible, a player is unlisted from the vanilla Tab list; removal/expiry restores their entry. Profile, skin, entity tracking and signed chat remain intact. This is **not** a vanish/security plugin: player counts, `/list`, chat, armor, particles or other mods may reveal presence. `hideInvisibleFromTab` toggles it.

With optional Simple Voice Chat, invisible speakers' incoming Opus audio is decoded, pitch-shifted server-side (default ratio **0.72**) and re-encoded before normal SVC routing. Duration is preserved; group, whisper, mute and proximity routing remain SVC's responsibility. Normal voice returns when invisibility ends. Tune `invisibleVoicePitch` (0.5–1.0) or `invisibleVoiceEnabled`. Audio is not recorded. Uses per-speaker codec/DSP state, a thread-safe UUID snapshot, and closes native codecs on disconnect/stream end/server shutdown.

## Build and tests

```
cd void-farlands
./gradlew build
```

Loom 1.14 remaps official Mojang mappings for 1.21.11 (Mojmap `ServerPlayer.teleportTo` = Yarn `ServerPlayerEntity.teleportTo`). `scripts/generate_structures.py` runs before resource processing: a dependency-free deterministic NBT writer produces eighteen real multi-block templates using only vanilla palettes, adapted from the pinned online NBT sources. Gson is supplied by Minecraft. Formations is not needed or redistributed.

Tests include strict gate combinations and +/-distance boundaries, constant-duration DSP frequency validation, and a disposable Fabric server with vanilla protocol clients testing actual login, Tab visibility, gated positive/negative roof placement, custom loot, Jigsaw/template placement and spaced-hit damaged dimension travel, followed by a restart with optional SVC installed. This does not claim a human microphone/listening test.

Original Java code is MIT; adapted structure assets and the adaptation generator are LGPL-3.0-only, with upstream source/credits included. Minecraft, Fabric API and SVC retain their respective licenses.
