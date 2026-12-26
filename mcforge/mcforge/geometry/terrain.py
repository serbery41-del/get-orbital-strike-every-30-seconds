"""Terrain geometry: value-noise heightmaps, craters, cliff faces and
floating islands. All deterministic for a given seed."""

from __future__ import annotations

import math
import random
from typing import Tuple

import numpy as np

from ..core.grid import Region, bs
from .primitives import rot_offset


def _upsample_bilinear(coarse: np.ndarray, rows: int, cols: int) -> np.ndarray:
    """Resize a 2D array to (rows, cols) with bilinear interpolation."""
    cr, cc = coarse.shape
    if cr == 1 and cc == 1:
        return np.full((rows, cols), float(coarse[0, 0]))
    ys = np.linspace(0, cr - 1, rows)
    xs = np.linspace(0, cc - 1, cols)
    y0 = np.floor(ys).astype(int)
    x0 = np.floor(xs).astype(int)
    y1 = np.minimum(y0 + 1, cr - 1)
    x1 = np.minimum(x0 + 1, cc - 1)
    wy = (ys - y0)[:, None]
    wx = (xs - x0)[None, :]
    top = coarse[y0][:, x0] * (1 - wx) + coarse[y0][:, x1] * wx
    bot = coarse[y1][:, x0] * (1 - wx) + coarse[y1][:, x1] * wx
    return top * (1 - wy) + bot * wy


def value_noise_2d(w: int, d: int, seed: int, scale: int = 6, octaves: int = 3) -> np.ndarray:
    """Layered value noise in [0, 1], shape (d, w)."""
    rng = np.random.default_rng(seed)
    out = np.zeros((d, w), dtype=np.float64)
    amp = 1.0
    total = 0.0
    for oct_i in range(octaves):
        cell = max(2, scale >> oct_i)
        gw = max(2, math.ceil(w / cell) + 1)
        gd = max(2, math.ceil(d / cell) + 1)
        coarse = rng.random((gd, gw))
        layer = _upsample_bilinear(coarse, d, w)
        out += layer * amp
        total += amp
        amp *= 0.5
    return out / total


def terrain_patch(region: Region, x: int, z: int, w: int, d: int, base_y: int, amp: float,
                  seed: int, surface="grass_block", subsurface="dirt", deep="stone",
                  scale: int = 6) -> int:
    """Rolling terrain block w x d. Returns blocks placed."""
    noise = value_noise_2d(w, d, seed, scale=scale)
    n = 0
    for iz in range(d):
        for ix in range(w):
            h = base_y + int(round(float(noise[iz, ix]) * amp))
            region.set(x + ix, h, z + iz, surface)
            region.set(x + ix, h - 1, z + iz, subsurface)
            region.set(x + ix, h - 2, z + iz, subsurface)
            for y in range(base_y - 3, h - 2):
                region.set(x + ix, y, z + iz, deep)
                n += 1
            n += 3
    return n


def crater(region: Region, cx: int, cz: int, r: int, depth: int, seed: int = 0,
           fill="gravel") -> int:
    """Depress existing terrain inside radius r with a smooth falloff."""
    rng = random.Random(seed)
    jitter = {(dx, dz): rng.uniform(-0.6, 0.6)
              for dx in range(-r, r + 1) for dz in range(-r, r + 1)}
    lowered = 0
    for dx in range(-r, r + 1):
        for dz in range(-r, r + 1):
            dist = math.hypot(dx, dz)
            if dist > r:
                continue
            top = region.top_y(cx + dx, cz + dz)
            if top is None:
                continue
            t = dist / r
            falloff = 0.5 * (1 + math.cos(math.pi * t))
            cut = int(round(depth * falloff + jitter[(dx, dz)]))
            if cut <= 0:
                continue
            cur = top
            while cut > 0 and cur is not None:
                region.remove(cx + dx, cur, cz + dz)
                cur = region.top_y(cx + dx, cz + dz)
                cut -= 1
                lowered += 1
            new_top = region.top_y(cx + dx, cz + dz)
            if new_top is not None and t < 0.7:
                region.set(cx + dx, new_top + 1, cz + dz, fill)
    return lowered


def cliff_face(region: Region, x: int, y: int, z: int, length: int, height: int,
               rot: int = 0, seed: int = 0, materials=("stone", "deepslate", "andesite"),
               top="grass_block") -> int:
    """Stepped rock face along local +X from base y, `height` tall, three
    columns deep with a stepped top. Returns blocks placed."""
    rng = random.Random(seed * 7919 + 13)
    profile = [0.72 + 0.28 * rng.random() for _ in range(length)]
    n = 0
    for xi in range(length):
        h = max(2, int(height * profile[xi]))
        for dzoff, hmod in ((0, 0), (1, 0), (2, -1), (3, -2)):
            rx, rz = rot_offset(xi, dzoff, rot)
            col_h = max(1, h + hmod)
            for lvl in range(col_h):
                mat = top if lvl == col_h - 1 else materials[rng.randrange(len(materials))]
                if rng.random() < 0.04 and lvl == col_h - 1:
                    mat = "coal_ore"
                region.set(x + rx, y + lvl, z + rz, mat)
                n += 1
    return n


def floating_island(region: Region, cx: int, cy: int, cz: int, r: int, thickness: int = 8,
                    seed: int = 0) -> int:
    """Disc island: grass top, dirt under, tapering stone underside."""
    rng = random.Random(seed)
    n = 0
    for dx in range(-r, r + 1):
        for dz in range(-r, r + 1):
            dist = math.hypot(dx, dz)
            if dist > r + 0.3:
                continue
            dip = 1 if dist > r - 1.5 else 0
            top = cy - dip
            region.set(cx + dx, top, cz + dz, "grass_block")
            region.set(cx + dx, top - 1, cz + dz, "dirt")
            region.set(cx + dx, top - 2, cz + dz, "dirt")
            n += 3
            for d in range(3, thickness + 1):
                rr = r * (1.0 - (d - 2) / max(thickness, 1) * 0.85)
                if dist > rr:
                    break
                mat = "stone"
                caught = rng.random()
                if caught < 0.05:
                    mat = "coal_ore"
                elif caught < 0.08:
                    mat = "iron_ore"
                region.set(cx + dx, top - d, cz + dz, mat)
                n += 1
    # a little tree stump-and-canopy for charm
    tx, tz = cx + r // 2, cz - r // 3
    gy = region.top_y(tx, tz)
    if gy is not None:
        for k in range(1, 5):
            region.set(tx, gy + k, tz, bs("oak_log", axis="y"))
            n += 1
        for dx in (-1, 0, 1):
            for dz in (-1, 0, 1):
                for dy in (3, 4):
                    region.set(tx + dx, gy + dy, tz + dz, bs("oak_leaves", persistent="true"))
                    n += 1
        region.set(tx, gy + 5, tz, bs("oak_leaves", persistent="true"))
        n += 1
    return n
