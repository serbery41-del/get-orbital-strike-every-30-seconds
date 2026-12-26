"""Weathering pass: 3D numpy value noise + height/edge gradients swap
weathered variants in (mossy near the ground, cracked at exposed edges)."""

from __future__ import annotations

import random
from typing import Dict

import numpy as np

from ..core.grid import Region
from ..core.palette import short

MOSS_MAP = {
    "stone_bricks": "mossy_stone_bricks",
    "stone_brick_wall": "mossy_stone_brick_wall",
    "stone_brick_slab": "mossy_stone_brick_slab",
    "stone_brick_stairs": "mossy_stone_brick_stairs",
    "cobblestone": "mossy_cobblestone",
    "cobblestone_wall": "mossy_cobblestone_wall",
    "cobblestone_slab": "mossy_cobblestone_slab",
    "cobblestone_stairs": "mossy_cobblestone_stairs",
}
CRACK_MAP = {
    "stone_bricks": "cracked_stone_bricks",
    "deepslate_bricks": "cracked_deepslate_bricks",
    "deepslate_tiles": "cracked_deepslate_tiles",
    "polished_blackstone_bricks": "cracked_polished_blackstone_bricks",
    "blackstone_bricks": "cracked_blackstone_bricks",
    "bricks": "cracked_bricks",
    "nether_bricks": "cracked_nether_bricks",
}


def noise3d(shape, seed: int, cell: int = 3) -> np.ndarray:
    """Trilinear value noise sampled on a (sx, sy, sz)-shaped grid over [0, 1]."""
    sx, sy, sz = shape
    rng = np.random.default_rng(seed)
    gx = max(2, int(np.ceil(sx / cell)) + 1)
    gy = max(2, int(np.ceil(sy / cell)) + 1)
    gz = max(2, int(np.ceil(sz / cell)) + 1)
    coarse = rng.random((gz, gy, gx))
    out = np.zeros((sz, sy, sx), dtype=np.float64)
    # sample trilinearly using numpy advanced indexing
    xs = np.linspace(0, gx - 1, sx)
    ys = np.linspace(0, gy - 1, sy)
    zs = np.linspace(0, gz - 1, sz)
    x0 = np.floor(xs).astype(int); x1 = np.minimum(x0 + 1, gx - 1); wx = xs - x0
    y0 = np.floor(ys).astype(int); y1 = np.minimum(y0 + 1, gy - 1); wy = ys - y0
    z0 = np.floor(zs).astype(int); z1 = np.minimum(z0 + 1, gz - 1); wz = zs - z0

    def sample(zz, yy, xx):
        return coarse[np.ix_(zz, yy, xx)]

    c000 = sample(z0, y0, x0); c100 = sample(z0, y0, x1)
    c010 = sample(z0, y1, x0); c110 = sample(z0, y1, x1)
    c001 = sample(z1, y0, x0); c101 = sample(z1, y0, x1)
    c011 = sample(z1, y1, x0); c111 = sample(z1, y1, x1)
    wx3 = wx[None, None, :]
    wy3 = wy[None, :, None]
    wz3 = wz[:, None, None]
    top = c000 * (1 - wx3) + c100 * wx3
    bot = c010 * (1 - wx3) + c110 * wx3
    front = top * (1 - wy3) + bot * wy3
    top2 = c001 * (1 - wx3) + c101 * wx3
    bot2 = c011 * (1 - wx3) + c111 * wx3
    back = top2 * (1 - wy3) + bot2 * wy3
    out = front * (1 - wz3) + back * wz3
    return out


def apply_weathering(region: Region, seed: int = 0, mossiness: float = 0.35,
                     crackiness: float = 0.25, ground_boost: float = 0.65) -> Dict[str, int]:
    """Swap mossy/cracked variants in place. Returns counts changed.

    Moss probability rises near the ground (scaled by `ground_boost`);
    crack probability rises where blocks are exposed to air.
    """
    bb = region.bbox()
    if bb is None:
        return {"mossed": 0, "cracked": 0}
    (x0, y0, z0), (x1, y1, z1) = bb
    sx, sy, sz = x1 - x0 + 1, y1 - y0 + 1, z1 - z0 + 1
    noise = noise3d((sx, sy, sz), seed)
    rng = random.Random(seed * 31 + 7)
    mossed = cracked = 0
    for (x, y, z), state in sorted(region.blocks.items()):
        s = short(state.name)
        n = float(noise[z - z0, y - y0, x - x0])
        y_frac = (y - y0) / max(1, sy - 1)
        exposed = 0
        for dx, dy, dz in ((1,0,0),(-1,0,0),(0,1,0),(0,-1,0),(0,0,1),(0,0,-1)):
            if region.get(x + dx, y + dy, z + dz) is None:
                exposed += 1
        if s in MOSS_MAP:
            p = mossiness * (1.0 - ground_boost * y_frac) * (0.35 + 0.65 * n)
            if rng.random() < p:
                region.set(x, y, z, state.with_props() if False else _swap(state, MOSS_MAP[s]))
                mossed += 1
                continue
        if s in CRACK_MAP:
            p = crackiness * (0.25 + 0.75 * n) * (1.0 + 0.22 * exposed)
            if rng.random() < p:
                region.set(x, y, z, _swap(state, CRACK_MAP[s]))
                cracked += 1
    return {"mossed": mossed, "cracked": cracked}


def _swap(state, new_material: str):
    from ..core.grid import bs
    return bs(new_material, **dict(state.props))
