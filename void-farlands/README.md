# Void Farlands — Fabric 1.21.11

One **server-only** mod: unstable Nether roof farlands, the Under-End, and invisible-player stealth. Vanilla 1.21.11 clients can join. No custom blocks, items, entities, packet types, resource pack, or client installation for this mod.

## Install

- Minecraft **1.21.11**, Java **21**, Fabric Loader **0.18.1+** (tested with 0.19.5).
- Install Fabric API **0.139.4+1.21.11** and `void-farlands-1.0.0+1.21.11.jar` in the **server's** `mods/` folder.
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

The “600 blocks below” relationship is **conceptual**, not two physically stacked dimensions. Minecraft dimensions have independent coordinate systems; as requested, transition triggers at **End Y < 0**, not Y=-600. A falling, non-spectator player receives 4 health points of genuine void damage on each of **two consecutive server ticks**, then travels to a safe 9x9 obsidian/end-stone platform at Under-End Y=180. Low-health players can die from those hits. Fall distance and velocity are reset; a short void-only damage cooldown (default 60 ticks) prevents follow-up void hits without granting combat invulnerability. Creative mode retains its normal damage immunity.

No automatic return loop: use ordinary server teleport commands to return (e.g. `/execute in minecraft:the_end run tp <player> 0 70 0`). `underEndEnabled` disables the transition; it does not remove the dimension.

## Invisible-player stealth

While invisible, a player is unlisted from the vanilla Tab list; removal/expiry restores their entry. Profile, skin, entity tracking and signed chat remain intact. This is **not** a vanish/security plugin: player counts, `/list`, chat, armor, particles or other mods may reveal presence. `hideInvisibleFromTab` toggles it.

With optional Simple Voice Chat, invisible speakers' incoming Opus audio is decoded, pitch-shifted server-side (default ratio **0.72**) and re-encoded before normal SVC routing. Duration is preserved; group, whisper, mute and proximity routing remain SVC's responsibility. Normal voice returns when invisibility ends. Tune `invisibleVoicePitch` (0.5–1.0) or `invisibleVoiceEnabled`. Audio is not recorded. Uses per-speaker codec/DSP state, a thread-safe UUID snapshot, and closes native codecs on disconnect/stream end/server shutdown.

## Build and tests

```
cd void-farlands
./gradlew build
```

Loom 1.14 remaps official Mojang mappings for 1.21.11 (Mojmap `ServerPlayer.teleportTo` = Yarn `ServerPlayerEntity.teleportTo`). `scripts/generate_structures.py` runs before resource processing: a dependency-free deterministic NBT writer produces six real multi-block templates using only vanilla palettes. Gson is supplied by Minecraft. Formations is not needed or redistributed.

Tests include strict gate combinations and +/-distance boundaries, constant-duration DSP frequency validation, and a disposable Fabric server with vanilla protocol clients testing actual login, Tab visibility, gated positive/negative roof placement, custom loot, Jigsaw/template placement and two-tick damaged dimension travel, followed by a restart with optional SVC installed. This does not claim a human microphone/listening test.

Source and mod code licensed MIT; Minecraft, Fabric API and SVC retain their respective licenses.
