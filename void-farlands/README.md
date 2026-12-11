# Void Farlands — Fabric 1.21.11

One **server-only** mod: unstable Nether roof farlands, the Under-End, and invisible-player stealth. Vanilla 1.21.11 clients can join. No custom blocks, items, entities, packet types, resource pack, or client installation for this mod.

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
- Install Fabric API **0.139.4+1.21.11** and `void-farlands-1.0.2+1.21.11.jar` in the **server's** `mods/` folder.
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

No automatic return loop: use ordinary server teleport commands to return (e.g. `/execute in minecraft:the_end run tp <player> 0 70 0`). `underEndEnabled` disables the transition; it does not remove the dimension.

## Invisible-player stealth

While invisible, a player is unlisted from the vanilla Tab list; removal/expiry restores their entry. Profile, skin, entity tracking and signed chat remain intact. This is **not** a vanish/security plugin: player counts, `/list`, chat, armor, particles or other mods may reveal presence. `hideInvisibleFromTab` toggles it.

With optional Simple Voice Chat, invisible speakers' incoming Opus audio is decoded, pitch-shifted server-side (default ratio **0.72**) and re-encoded before normal SVC routing. Duration is preserved; group, whisper, mute and proximity routing remain SVC's responsibility. Normal voice returns when invisibility ends. Tune `invisibleVoicePitch` (0.5–1.0) or `invisibleVoiceEnabled`. Audio is not recorded. Uses per-speaker codec/DSP state, a thread-safe UUID snapshot, and closes native codecs on disconnect/stream end/server shutdown.

## Build and tests

```
cd void-farlands
./gradlew build
```

Loom 1.14 remaps official Mojang mappings for 1.21.11 (Mojmap `ServerPlayer.teleportTo` = Yarn `ServerPlayerEntity.teleportTo`). `scripts/generate_structures.py` runs before resource processing: a dependency-free deterministic NBT writer produces six real multi-block templates using only vanilla palettes, adapted from the pinned online NBT sources. Gson is supplied by Minecraft. Formations is not needed or redistributed.

Tests include strict gate combinations and +/-distance boundaries, constant-duration DSP frequency validation, and a disposable Fabric server with vanilla protocol clients testing actual login, Tab visibility, gated positive/negative roof placement, custom loot, Jigsaw/template placement and spaced-hit damaged dimension travel, followed by a restart with optional SVC installed. This does not claim a human microphone/listening test.

Original Java code is MIT; adapted structure assets and the adaptation generator are LGPL-3.0-only, with upstream source/credits included. Minecraft, Fabric API and SVC retain their respective licenses.
