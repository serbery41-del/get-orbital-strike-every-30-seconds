"""Ruin passes: directional collapse erosion of upper works and plausible
rubble scatter below the damage."""

from __future__ import annotations

import math
import random
from typing import Dict, Iterable, List, Optional, Sequence, Set, Tuple

from ..core.grid import Region, bs
from ..core.palette import MaterialFamily

DEFAULT_RUBBLE = ("cobblestone", "cracked_stone_bricks", "stone_bricks", "mossy_cobblestone")


def ruin_erosion(region: Region, seed: int = 0, keep_below: float = 0.45,
                 direction: Tuple[int, int] = (1, 0), strength: float = 1.0) -> Dict:
    """Bite blocks out of the upper structure, biased toward `direction`.

    Blocks below keep_below of the region height are load-bearing and never
    removed. Removal probability grows with height and with projection onto
    the collapse direction. Returns removal stats incl. damaged columns.
    """
    bb = region.bbox()
    if bb is None:
        return {"removed": 0, "columns": set()}
    (x0, y0, z0), (x1, y1, z1) = bb
    height = max(1, y1 - y0)
    thresh_y = y0 + keep_below * height
    dxn, dzn = direction
    mag = math.hypot(dxn, dzn) or 1.0
    dxn, dzn = dxn / mag, dzn / mag
    diag = math.hypot(x1 - x0, z1 - z0) or 1.0
    rng = random.Random(seed * 131 + 17)
    doomed: List[Tuple[int, int, int]] = []
    for (x, y, z) in list(region.blocks.keys()):
        if y <= thresh_y:
            continue
        proj = ((x - x0) * dxn + (z - z0) * dzn) / diag  # 0..~1 along collapse dir
        hfrac = (y - thresh_y) / max(1e-6, (y1 - thresh_y))
        p = strength * hfrac * (0.25 + 0.85 * proj) * 0.9
        if rng.random() < p:
            doomed.append((x, y, z))
    for pos in doomed:
        region.remove(*pos)
    columns = {(x, z) for (x, _, z) in doomed}
    return {"removed": len(doomed), "columns": columns}


def scatter_rubble(region: Region, seed: int = 0, count: int = 40,
                   materials: Optional[Sequence[str]] = None,
                   near_columns: Optional[Iterable[Tuple[int, int]]] = None,
                   spread: int = 3, family: Optional[MaterialFamily] = None) -> int:
    """Drop debris on surfaces, clustered near damaged columns when given."""
    bb = region.bbox()
    if bb is None:
        return 0
    (x0, y0, z0), (x1, y1, z1) = bb
    rng = random.Random(seed * 977 + 5)
    if family is not None:
        mats: List[str] = [family.rubble, family.cracked, family.mossy, family.base]
    else:
        mats = list(materials or DEFAULT_RUBBLE)
    anchors: List[Tuple[int, int]] = list(near_columns) if near_columns else []
    placed = 0
    attempts = 0
    while placed < count and attempts < count * 12:
        attempts += 1
        if anchors and rng.random() < 0.75:
            ax, az = anchors[rng.randrange(len(anchors))]
            x = ax + rng.randint(-spread, spread)
            z = az + rng.randint(-spread, spread)
        else:
            x = rng.randint(x0, x1)
            z = rng.randint(z0, z1)
        top = region.top_y(x, z)
        if top is None:
            # debris can still land on the region floor edge cases: skip
            continue
        stack = 1 + (1 if rng.random() < 0.35 else 0)
        y = top + 1
        ok = True
        for _ in range(stack):
            if region.get(x, y, z) is not None:
                ok = False
                break
            y += 1
        if not ok:
            continue
        y = top + 1
        for _ in range(stack):
            roll = rng.random()
            mat = mats[rng.randrange(len(mats))]
            if roll < 0.18:
                # lying slab / stair debris for silhouette variety
                kind = rng.choice(("slab", "stair"))
                if kind == "slab" and mat in ("cobblestone", "stone_bricks"):
                    mat_g = "cobblestone_slab" if mat == "cobblestone" else "stone_brick_slab"
                    region.set(x, y, z, bs(mat_g, type="bottom"))
                elif kind == "stair" and mat == "stone_bricks":
                    region.set(x, y, z, bs("stone_brick_stairs", facing=rng.choice(("north", "south", "east", "west")), half="bottom", shape="straight"))
                else:
                    region.set(x, y, z, mat)
            else:
                region.set(x, y, z, mat)
            y += 1
            placed += 1
    return placed
