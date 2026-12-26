"""Lighting pass: greedily place lanterns (hanging from ceilings with
chains where needed, or on fence posts) with a minimum Manhattan spacing,
never in the headroom cell directly over a walkway floor."""

from __future__ import annotations

import random
from typing import List, Tuple

from ..core.blockstates import is_chain, is_full_cube, is_lantern
from ..core.grid import Region, bs
from ..core.palette import short
from ..core.validator import LIGHT_MATERIALS

Pos = Tuple[int, int, int]


def _dist(a: Pos, b: Pos) -> int:
    return abs(a[0] - b[0]) + abs(a[1] - b[1]) + abs(a[2] - b[2])


def place_lighting(region: Region, seed: int = 0, spacing: int = 6,
                   light_material: str = "lantern",
                   post_probability: float = 0.35) -> List[Pos]:
    """Place lights; returns their positions. Existing lights count for spacing."""
    rng = random.Random(seed * 53 + 19)
    bb = region.bbox()
    if bb is None:
        return []
    lights: List[Pos] = [p for p, st in region.blocks.items()
                         if short(st.name) in LIGHT_MATERIALS]

    hanging: List[Tuple[Pos, int]] = []  # (cell, chain_gap)
    (x0, y0, z0), (x1, y1, z1) = bb
    for x in range(x0, x1 + 1):
        for z in range(z0, z1 + 1):
            top = region.top_y(x, z)
            if top is None:
                continue
            # cells with air above the surface: lantern can hang at top+2..top+4 under a ceiling
            for y in range(top + 2, top + 5):
                if region.get(x, y, z) is not None:
                    continue
                above = region.get(x, y + 1, z)
                above2 = region.get(x, y + 2, z)
                if above is not None and (is_full_cube(above) or is_chain(above)):
                    hanging.append(((x, y, z), 0))
                    break
                if above is None and above2 is not None and is_full_cube(above2):
                    hanging.append(((x, y, z), 1))
                    break

    posts: List[Pos] = []
    for (x, y, z), _st in region.surface_cells():
        if y <= y0:
            continue  # lowest-layer tops (e.g. foundation flare) would bury the post
        if is_full_cube(region.get(x, y, z)):
            posts.append((x, y + 2, z))  # lantern cell above fence at y+1

    candidates: List[Tuple[Pos, int]] = [(p, 0) for p in hanging]
    rng.shuffle(candidates)
    rng.shuffle(candidates)
    placed: List[Pos] = []

    def far_enough(p: Pos) -> bool:
        return all(_dist(p, q) >= spacing for q in lights + placed)

    for p, gap in candidates:
        if not far_enough(p):
            continue
        x, y, z = p
        if gap == 1:
            region.set(x, y + 1, z, bs("chain", axis="y"))
        region.set(x, y, z, bs(light_material, hanging="true"))
        placed.append(p)

    post_candidates = [p for p in posts if rng.random() < post_probability]
    rng.shuffle(post_candidates)
    for p in post_candidates:
        x, y, z = p
        if region.get(x, y - 1, z) is not None or region.get(x, y, z) is not None:
            continue
        if not far_enough(p):
            continue
        region.set(x, y - 1, z, bs("oak_fence"))
        region.set(x, y, z, bs(light_material, hanging="false"))
        placed.append(p)
    return placed
