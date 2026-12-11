# Structure asset provenance — Void Farlands 1.1.0

These are adaptations of actual online NBT structure schematics, not a claim that
our earlier procedural structures came from a community builder.

Original project: **Repurposed Structures** by **TelepathicGrunt and contributors**.
Source: https://github.com/TelepathicGrunt/RepurposedStructures
Pinned Minecraft 1.21.11 source commit: `be6d0d07a7d4ba0799522b3f8148749e14dd5cf9`.
Original license: **LGPL-3.0-only**. Full LGPL-3.0 and GPL-3.0 texts accompany the
original NBT templates in `upstream/`. Individual file URLs and SHA-256 hashes
are recorded in `upstream/manifest.json`.

## Adaptations (2026)

Version 1.1.0 adds fractured and arcane geometry variants to every family: coherent
upper-wing/roof collapse, new columns, shrine aisles and alternate entrances.
All derivatives retain the upstream LGPL-3.0 asset license.

- `outposts/end/watchtower.nbt` → dark Nether roof watchtower/monolith with a
  layered foundation, blackstone/basalt palette, broken crown and new loot.
- `temples/nether_basalt.nbt` → roof shrine/spire with an obelisk, no redstone
  traps, no spawners and no flowing lava.
- `pyramids/end_body.nbt` + `ancient_cities/end/structures/large_pillar_1.nbt`
  → four-column void sanctuary on a tapered floating island, new approach/loot.
- `ancient_cities/end/walls/intact_horizontal_wall_bridge.nbt` → two-span
  suspended bridge with a central fracture, cleaned markers and no fire.
- `ancient_cities/end/structures/large_pillar_1.nbt` → four-column monument
  around a floating, banded obelisk, with a new island base and offering chest.
- `strongholds/end/library_big.nbt` → archive vault with tall framed windows,
  a tiered purpur roof, bookshelves, new entrance and reward chest.

All entities, original block-entity data, jigsaw markers, banners, traps and
external loot references are removed. Only vanilla block states remain;
container NBT is recreated with this mod's own loot tables. No RS code, textures,
custom processors or runtime dependency is included.

The adapted NBT assets and adaptation generator (`scripts/generate_structures.py`)
are distributed under **LGPL-3.0-only**. Unmodified upstream source NBTs, the full
reproducible generator and license notices are provided in this repository and
in `META-INF/voidfarlands-structures`/the corresponding source release. They may
be replaced through an ordinary Minecraft datapack without changing Java code.
The mod's original Java code remains MIT-licensed; the asset license is separate.

No endorsement by the upstream authors is implied.
