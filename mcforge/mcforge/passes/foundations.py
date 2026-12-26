"""Foundation pass: drop exterior columns to a target Y with a slight
flare so structures never float over uneven ground."""

from __future__ import annotations

import random
from typing import Optional

from ..core.grid import BS, Region


def foundation_drop(region: Region, target_y: int, material=None, flare: bool = True,
                    seed: int = 0) -> int:
    """Extend every exterior column down to target_y.

    A column is exterior when any horizontal neighbour column is empty.
    With flare=True a one-block ring is also added at the deepest level
    around newly-extended columns (seeded, deterministic).
    Returns blocks added.
    """
    rng = random.Random(seed * 57 + 3)
    cols = region.columns()  # (x,z) -> sorted ys
    if not cols:
        return 0

    def col_material(x: int, z: int, default):
        if material is not None:
            return material
        ys = cols.get((x, z))
        if ys:
            st = region.get(x, ys[0], z)
            if st is not None:
                return st
        return default

    added = 0
    new_cols = []  # (x, z, mat) extended this pass, for flare
    for (x, z), ys in list(cols.items()):
        base = ys[0]
        if base <= target_y:
            continue
        exterior = any((x + dx, z + dz) not in cols
                       for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1)))
        if not exterior:
            continue
        mat = col_material(x, z, "stone")
        for y in range(target_y, base):
            region.set(x, y, z, mat)
            added += 1
        new_cols.append((x, z, mat))
        cols[(x, z)] = list(range(target_y, base)) + ys

    if flare and new_cols:
        ring_cells = set()
        for (x, z, mat) in new_cols:
            for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1)):
                nx, nz = x + dx, z + dz
                nys = cols.get((nx, nz))
                if nys and nys[0] <= target_y + 1:
                    continue
                if (nx, nz) in ring_cells:
                    continue
                ring_cells.add((nx, nz))
                if rng.random() < 0.85:
                    region.set(nx, target_y, nz, mat)
                    added += 1
                    cols[(nx, nz)] = [target_y]
    return added
