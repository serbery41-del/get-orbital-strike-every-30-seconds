"""Foliage pass: hanging vines under overhangs, moss carpets on ledges
and organic leaf clusters hugging walls. All seeded."""

from __future__ import annotations

import random
from typing import Dict

from ..core.blockstates import is_full_cube
from ..core.grid import Region, bs
from ..core.palette import short

_MOSSABLE = (
    "stone", "cobblestone", "deepslate", "bricks", "andesite", "diorite",
    "granite", "tuff", "sandstone", "blackstone",
)


def hanging_vines(region: Region, seed: int = 0, density: float = 0.3, max_len: int = 3) -> int:
    """Weeping vines dripping from undersides (corbels, ceilings, eaves)."""
    rng = random.Random(seed * 41 + 11)
    bb = region.bbox()
    if bb is None:
        return 0
    min_y = bb[0][1]
    undersides = []
    for (x, y, z) in sorted(region.blocks.keys()):
        if y <= min_y:
            continue  # never hang below the region's lowest layer
        if region.get(x, y - 1, z) is None:
            undersides.append((x, y, z))
    placed = 0
    for (x, y, z) in undersides:
        if rng.random() > density:
            continue
        length = 1 + rng.randrange(max_len)
        for k in range(1, length + 1):
            cell = (x, y - k, z)
            if y - k < min_y or region.get(*cell) is not None:
                break
            region.set(*cell, bs("weeping_vines", age=str(min(k - 1, 3))))
            placed += 1
    return placed


def moss_carpets(region: Region, seed: int = 0, density: float = 0.22) -> int:
    """Moss carpet on exposed stone-ish tops."""
    rng = random.Random(seed * 43 + 7)
    placed = 0
    for (x, y, z), state in region.surface_cells():
        s = short(state.name)
        if not any(token in s for token in _MOSSABLE):
            continue
        if rng.random() > density:
            continue
        if region.get(x, y + 1, z) is None:
            region.set(x, y + 1, z, bs("moss_carpet"))
            placed += 1
    return placed


def leaf_clusters(region: Region, seed: int = 0, count: int = 24,
                  material: str = "oak_leaves") -> int:
    """Small organic blobs of leaves creeping along low wall faces."""
    bb = region.bbox()
    if bb is None:
        return 0
    (x0, y0, z0), (x1, y1, z1) = bb
    rng = random.Random(seed * 47 + 3)
    solids = sorted(region.blocks.keys())
    placed = 0
    attempts = 0
    while placed < count and attempts < count * 10:
        attempts += 1
        bx, by, bz = solids[rng.randrange(len(solids))]
        if by > y0 + (y1 - y0) * 0.55:
            continue
        dx, dz = rng.choice(((1, 0), (-1, 0), (0, 1), (0, -1)))
        cx, cy, cz = bx + dx, by + rng.choice((0, 0, 1)), bz + dz
        if region.get(cx, cy, cz) is not None:
            continue
        blob = [(cx, cy, cz)]
        for ox, oy, oz in ((1, 0, 0), (-1, 0, 0), (0, 1, 0), (0, 0, 1), (0, 0, -1)):
            if rng.random() < 0.55:
                blob.append((cx + ox, cy + oy, cz + oz))
        for pos in blob:
            if region.get(*pos) is None and (x0 - 1 <= pos[0] <= x1 + 1 and z0 - 1 <= pos[2] <= z1 + 1):
                region.set(*pos, bs(material, persistent="true"))
                placed += 1
    return placed


def apply_foliage(region: Region, seed: int = 0, vine_density: float = 0.3,
                  carpet_density: float = 0.22, leaf_count: int = 24) -> Dict[str, int]:
    return {
        "vines": hanging_vines(region, seed, vine_density),
        "carpets": moss_carpets(region, seed, carpet_density),
        "leaves": leaf_clusters(region, seed, leaf_count),
    }
