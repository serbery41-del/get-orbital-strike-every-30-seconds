"""Interior helpers: floor division, doorway carving and prop stamping."""

from __future__ import annotations

import random
from typing import List, Tuple

from ..core.grid import Region, bs
from ..core.blockstates import DIRS
from ..geometry.primitives import rot_facing, rot_offset

Pos = Tuple[int, int, int]


def floor_division(region: Region, x: int, y: int, z: int, sx: int, sz: int, material) -> int:
    """Lay a solid floor layer sx by sz at height y."""
    return region.fill_box(x, y, z, x + sx - 1, y, z + sz - 1, material)


def carve_doorway(region: Region, x: int, y: int, z: int, width: int = 2, height: int = 3,
                  facing: str = "south") -> List[Pos]:
    """Clear a width x height opening. For south/north facings the opening
    runs along X from (x, z); for east/west along Z from (x, z)."""
    cleared: List[Pos] = []
    for i in range(width):
        for dy in range(height):
            if facing in ("south", "north"):
                p = (x + i, y + dy, z)
            else:
                p = (x, y + dy, z + i)
            if region.get(*p) is not None:
                # keep door-frame worthy cells only if they are solid blocks
                region.remove(*p)
                cleared.append(p)
    return cleared


def stamp_prop(region: Region, kind: str, x: int, y: int, z: int, rot: int = 0,
               seed: int = 0) -> List[Pos]:
    """Stamp a small furniture prop anchored at (x, y, z) sitting on y.

    Kinds: table, bookshelf, barrel, chest, bed, crafting_table, furnace,
    crate_stack, lantern_post, anvil_table.
    """
    rng = random.Random(seed * 59 + 23)
    placed: List[Pos] = []

    def put(dx: int, dy: int, dz: int, mat) -> None:
        rx, rz = rot_offset(dx, dz, rot)
        p = (x + rx, y + dy, z + rz)
        region.set(*p, mat)
        placed.append(p)

    facing = rot_facing("south", rot)
    if kind == "table":
        for dx in (0, 1):
            put(dx, 0, 0, bs("spruce_log", axis="y"))
            put(dx, 1, 0, bs("spruce_slab", type="bottom"))
        put(0, 2, 0, bs("lantern", hanging="false")) if rng.random() < 0.5 else None
    elif kind == "bookshelf":
        put(0, 0, 0, bs("bookshelf", facing=facing))
        put(0, 1, 0, bs("bookshelf", facing=facing))
    elif kind == "barrel":
        put(0, 0, 0, bs("barrel", facing=facing))
    elif kind == "chest":
        put(0, 0, 0, bs("chest", facing=facing))
    elif kind == "crafting_table":
        put(0, 0, 0, bs("crafting_table"))
    elif kind == "furnace":
        put(0, 0, 0, bs("furnace", facing=facing))
    elif kind == "bed":
        dx, dz = DIRS[facing]
        region.set(x, y, z, bs("red_bed", facing=facing, part="foot"))
        placed.append((x, y, z))
        region.set(x + dx, y, z + dz, bs("red_bed", facing=facing, part="head"))
        placed.append((x + dx, y, z + dz))
    elif kind == "crate_stack":
        levels = rng.randint(2, 3)
        for lvl in range(levels):
            put(0, lvl, 0, bs("spruce_planks"))
        put(1, 0, 0, bs("oak_planks"))
    elif kind == "lantern_post":
        sides = rot_offset(0, 1, rot)
        put(0, 0, 0, bs("oak_fence"))
        put(0, 1, 0, bs("lantern", hanging="false"))
        put(sides[0], 0, sides[1], bs("cobblestone_wall"))
    elif kind == "anvil_table":
        put(0, 0, 0, bs("smooth_stone_slab", type="bottom"))
        put(0, 1, 0, bs("anvil", facing=facing))
    else:
        raise ValueError(f"unknown prop {kind!r}")
    return placed
