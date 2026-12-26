"""Scenery dressing pass: trees, bushes, lamp posts and ground flowers.

Scatters deterministic low-poly nature around a build on its terrain
region, respecting keep-out rectangles (house footprints, paths).
Trees use the ellipsoid `sphere` primitive for canopies; everything is
seeded, and every planted block stands on the terrain surface cell.
"""

from __future__ import annotations

import random
from typing import Dict, Iterable, List, Sequence, Tuple

from ..core.grid import Region, bs
from ..geometry.primitives import sphere

Rect = Tuple[int, int, int, int]  # (x0, z0, x1, z1) inclusive

FLOWERS = ("poppy", "dandelion", "oxeye_daisy", "cornflower")


def _in_rect(x: int, z: int, rect: Rect, pad: int = 0) -> bool:
    return rect[0] - pad <= x <= rect[2] + pad and rect[1] - pad <= z <= rect[3] + pad


def oak_tree(region: Region, x: int, y: int, z: int, rng: random.Random,
             trunk_h: int = 4) -> int:
    """`y` is the ground-surface block's y (tree grows from y+1)."""
    n = 0
    for yy in range(y + 1, y + 1 + trunk_h):
        region.set(x, yy, z, bs("oak_log", axis="y"))
        n += 1
    top = y + trunk_h
    n += sphere(region, x, top + 1, z, 2, 2, 2,
                bs("oak_leaves", persistent="true", distance="7"))
    n += sphere(region, x + rng.choice((-1, 1)), top + 2, z, 1, 1, 1,
                bs("oak_leaves", persistent="true", distance="7"))
    return n


def spruce_tree(region: Region, x: int, y: int, z: int, rng: random.Random,
                trunk_h: int = 7) -> int:
    """Layered conifer: shrinking leaf discs up a tall trunk."""
    n = 0
    for yy in range(y + 1, y + 1 + trunk_h - 1):
        region.set(x, yy, z, bs("spruce_log", axis="y"))
        n += 1
    leaves = bs("spruce_leaves", persistent="true", distance="7")
    for level in range(trunk_h - 2):
        yy = y + 3 + level
        r = max(0, 2 - level // 3)
        for dx in range(-r, r + 1):
            for dz in range(-r, r + 1):
                if abs(dx) == r and abs(dz) == r and rng.random() < 0.6:
                    continue  # ragged corners
                if dx == 0 and dz == 0 and level < trunk_h - 3:
                    continue  # trunk shows through lower layers
                region.set(x + dx, yy, z + dz, leaves)
                n += 1
    region.set(x, y + trunk_h + 1, z, leaves)
    return n + 1


def bush(region: Region, x: int, y: int, z: int, rng: random.Random) -> int:
    leaves = bs("oak_leaves", persistent="true", distance="7")
    n = sphere(region, x, y + 1, z, 1, 1, 1, leaves)
    if rng.random() < 0.5:
        region.set(x, y + 2, z, rng.choice(FLOWERS))
        n += 1
    return n


def lamp_post(region: Region, x: int, y: int, z: int,
              lamp: str = "lantern") -> int:
    """Fence post + lantern standing on ground surface block `y`."""
    region.set(x, y + 1, z, "oak_fence")
    region.set(x, y + 2, z, bs(lamp, hanging="false"))
    return 2


def scatter_scenery(region: Region, seed: int = 0, *,
                    bounds: Rect, ground_y: int,
                    keep_out: Iterable[Rect] = (),
                    trees: int = 3, bushes: int = 5, lamps: int = 0,
                    flowers: int = 10, lamp_material: str = "lantern",
                    tree_kind: str = "mixed") -> Dict[str, int]:
    """Scatter trees/bushes/lamps/flowers on flat terrain at `ground_y`.

    `bounds` is the (x0, z0, x1, z1) planting area; `keep_out` rects
    (with 1-cell padding) are never planted on. Objects stand on the
    surface block at ground_y, i.e. their first block is ground_y+1.
    """
    rng = random.Random(seed * 7919 + 13)
    x0, z0, x1, z1 = bounds
    rects = list(keep_out)
    planted: List[Tuple[int, int]] = []

    def free(x: int, z: int, min_gap: int = 0) -> bool:
        if not (x0 <= x <= x1 and z0 <= z <= z1):
            return False
        if any(_in_rect(x, z, r, pad=1) for r in rects):
            return False
        return all(abs(x - px) + abs(z - pz) > min_gap for px, pz in planted)

    def spot(min_gap: int = 0, tries: int = 60):
        for _ in range(tries):
            x = rng.randint(x0, x1)
            z = rng.randint(z0, z1)
            if free(x, z, min_gap):
                planted.append((x, z))
                return x, z
        return None

    stats = {"trees": 0, "bushes": 0, "lamps": 0, "flowers": 0, "blocks": 0}
    for _ in range(trees):
        got = spot(min_gap=4)
        if got is None:
            continue
        x, z = got
        kind = tree_kind
        if kind == "mixed":
            kind = rng.choice(("oak", "spruce"))
        if kind == "spruce":
            stats["blocks"] += spruce_tree(region, x, ground_y, z, rng,
                                           trunk_h=rng.randint(6, 8))
        else:
            stats["blocks"] += oak_tree(region, x, ground_y, z, rng,
                                        trunk_h=rng.randint(4, 5))
        stats["trees"] += 1
    for _ in range(bushes):
        got = spot(min_gap=2)
        if got is None:
            continue
        x, z = got
        stats["blocks"] += bush(region, x, ground_y, z, rng)
        stats["bushes"] += 1
    for _ in range(lamps):
        got = spot(min_gap=3)
        if got is None:
            continue
        x, z = got
        stats["blocks"] += lamp_post(region, x, ground_y, z, lamp_material)
        stats["lamps"] += 1
    for _ in range(flowers):
        got = spot(min_gap=0)
        if got is None:
            continue
        x, z = got
        mat = rng.choice(FLOWERS + ("short_grass", "short_grass"))
        region.set(x, ground_y + 1, z, mat)
        stats["blocks"] += 1
        stats["flowers"] += 1
    return stats
