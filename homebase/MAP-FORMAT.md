# Schema 1 map packages

Small, supported packages are separate from the **required, unparsed** `all maps in one.zip`. Do not rename arbitrary ZIPs to the required filename to bypass the prerequisite. No large external archive is included in the examples.

```text
void-citadel.zip
  map.yml
  structures/citadel.schem
  defenders.yml        # optional
  loot.yml             # optional
  README.txt           # optional
```

ZIP limits: 16 MiB compressed, 32 entries, 32 MiB per expanded entry, 64 MiB expanded total, maximum 250:1 compression ratio after 1 MiB. No path traversal, absolute/drive paths, backslashes, links, special files, encrypted entries, duplicate files or unknown files. Entries are read to bounded memory; no package files are extracted into server paths. Source ZIPs are retained.

Manifest (all listed identity/coordinate fields required):

```yaml
schema: 1
id: void-citadel
name: Void Citadel
author: Your Name
version: '1.0.0'
description: A defended End court.
category: Encounter
minecraft-versions: ['1.21.11']
structure: structures/citadel.schem
dimensions: [17, 9, 17]
rotations: [0, 90, 180, 270]
mirroring: false
dimension: ANY                  # NORMAL / NETHER / THE_END / ANY
entry: [8, 1, 2]
spectator: [8, 7, 8]
recommended-players: 2
difficulty: normal
reset-cooldown-seconds: 30
```

Origin is always the structure's **minimum corner [0,0,0]**; bounds are the entire `[0..width-1, 0..height-1, 0..length-1]` box including air. Position vectors contain exactly three integers. Entry/spectator/defenders must be inside bounds. Positive 90° maps `(x,y,z)` to `(-z,y,x)`, so rotated placement may extend west/north of its origin. Rotation also applies to Paper BlockData properties. Mirroring is rejected, not silently ignored. Suggested height/custom subregions are not part of schema 1. The GUI origin is selected by the administrator; spectator/entry coordinates are stored/transformed metadata, not an automatic teleport feature.

## Schematic subset

Gzip-compressed Sponge **v3**, vanilla palette states, zero Offset, positive DataVersion <= 4671 (1.21.11). Width/Height/Length must match manifest. Maximum configured dimensions 128 per axis and 100,000 voxels, whichever is lower. Dense integer palette, varint Blocks.Data exactly matching volume. Input NBT has byte/tag/array/depth limits. Entities and BlockEntities must be absent or empty. Block-entity materials are conservatively rejected at installation even with empty NBT. This includes chests, signs and containers. Malformed data or unsupported versions are rejected. No WorldEdit dependency or general-purpose world-save ZIP support.

## Defenders

```yaml
defenders:
  - type: melee                 # melee / archer / heavy / captain
    position: [5, 1, 8]
    difficulty: normal          # easy / normal / hard
    health: 20                  # 1..200
    detection: 16               # 2..48 blocks
    leash: 24                   # 2..64, also constrained by encounter bounds
    attack-cooldown-ticks: 20    # 12..100, AI applies a fair lower bound
    weapon: IRON_SWORD
    armor: IRON_CHESTPLATE      # chest slot, not a full armor list
    wave: 1                     # consecutive waves 1..8; no gaps
```

Max 32 defenders. Archetypes mace/shield are rejected until actually implemented. Spawn clearance and solid floor checked before activation. Manual administrator activation only in v0.1. A defender's home position is its patrol/return point; no custom waypoint routes or per-guard respawn before reset. Eligible Survival players in the region participate; spectators, creative players, recognized vanished metadata and explicit exempt permissions are excluded. Other vanish/alliance plugins need integration; no universal compatibility promise.

## Completion rewards

```yaml
rewards:
  - material: EMERALD
    min: 2
    max: 5
    weight: 8
  - material: DIAMOND
    min: 1
    max: 2
    weight: 2
```

One weighted entry per eligible participant on completed encounter; quantities 1..64, max 32 entries, weight 1..1000. No command rewards, arbitrary NBT, enchantment definitions, placed loot containers or custom item components in schema 1. Native captured kits are a different, administrator-owned feature.

## Installed state and rollback

Each UUID instance has its own immutable package copy and SHA-256 fingerprint, metadata, complete accepted baseline, and current operation journal. Removal of an ordinary source package does not erase the installed copy. Never manually edit these files on a running server. The original world region must not contain block entities; the tool refuses rather than losing data. See README for conservative rollback rules, ERROR recovery, shutdown behavior and limits.
