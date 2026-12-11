# Null Capital — user-supplied build

- Source file: `original.litematic` (Litematic v7, Minecraft data version 4671).
- Embedded author: **Nevrend**.
- Embedded title: **Null Capital Creds: URG, UBL & UR**.
- User-provided source: https://drive.google.com/file/d/1sM2n7ulwpK5qLb3w7zFqiL43hm-vFDGu/view
- Preserve the title's credits to **URG, UBL & UR** alongside the embedded author.

The user supplied this file specifically for incorporation and End-themed adaptation.
No separate upstream license was supplied. This build is **not** relicensed under the
MIT license of the original mod code or the LGPL license of Repurposed Structures.
No claim of original authorship or blanket reuse permission is made for the build.
The original supplied file is included in the source distribution, not the runtime JAR.

Adaptations: End/purpur/obsidian palette; stone/ore removal; dressed cave surfaces;
49 connected dungeon chambers; lit corridors and a surface ladder entrance; finite
PvP loot chests. As of 1.2.1 original redstone/machinery IDs and authored states
are preserved, including where dungeon overlays would intersect them. Machinery
block entities and empty original containers are created; original inventories,
scheduled ticks and entities are not copied. Original signs, commands, spawners,
portals and liquids are not imported. Geometry is retained at full size.

Reproduce offline with Python 3 + NumPy:

    python scripts/convert_capital.py structures/capital/original.litematic

Runtime resources are individually gzipped, world-chunk-aligned 16×384×16 streams
of big-endian unsigned 16-bit palette indices (Y, Z, X ordering). `65535` means
outside the source footprint / do not write. All streams, palette, source SHA-256,
per-chunk SHA-256, block counts and dungeon locations are in the resource manifest.
