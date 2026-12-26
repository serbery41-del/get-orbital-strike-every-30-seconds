"""Massive ApexPvP arena maps: thick solid terrain, 40+ layers to bedrock.

Unlike the thin one-layer templates, these maps are full terrain columns:
a seeded heightmap surface (rolling hills / carved canyon / snow fields),
then at least ``min_depth`` solid layers of themed strata (topsoil, stone
bands with ore speckle, deepslate deep down) ending in a bedrock floor.
Structures (trees, cottages, a watchtower, a canyon bridge, an igloo) and
flattened spawn pads are placed on the heightmap grid.

Generated with mcforge and exported as .litematic templates for ApexPvP;
see mcforge/make_apexpvp_maps.py to (re)build the shipped maps.
"""

from __future__ import annotations

import hashlib
import math
import random
from typing import Dict, Tuple

import numpy as np

from .core.blockstates import solve_blockstates
from .core.grid import BS, BuildCanvas, Region, bs, parse_bs

_BS_CACHE: Dict[str, BS] = {}


def _B(text: str) -> BS:
    got = _BS_CACHE.get(text)
    if got is None:
        got = bs(text)
        _BS_CACHE[text] = got
    return got


def _hash3(x: int, y: int, z: int, seed: int) -> int:
    h = (x * 374761393 + y * 668265263 + z * 1274126177 + seed * 974634) & 0x7FFFFFFF
    h = (h ^ (h >> 13)) & 0x7FFFFFFF
    return (h * 1103515245) & 0x7FFFFFFF


def _noise_grid(rng: np.random.Generator, size: int, cells: int) -> np.ndarray:
    coarse = rng.random((cells + 1, cells + 1))
    ax = np.linspace(0, cells, size)
    def interp(vals, t):
        lo = np.floor(t).astype(int)
        hi = np.minimum(lo + 1, cells)
        f = t - lo
        return vals[lo] * (1 - f) + vals[hi] * f
    tmp = np.apply_along_axis(lambda r: interp(r, ax), 1, coarse)
    out = np.apply_along_axis(lambda c: interp(c, ax), 0, tmp)
    return out


def _heightmap(size: int, seed: int, base: int, amp: float) -> np.ndarray:
    rng = np.random.default_rng(seed)
    h = np.zeros((size, size))
    total = 0.0
    for cells, w in ((3, 1.0), (7, 0.55), (15, 0.3), (31, 0.15)):
        h += _noise_grid(rng, size, cells) * w
        total += w
    h /= total
    elev = base + (h - 0.5) * 2 * amp
    return np.rint(elev).astype(int)


def _flatten(elev: np.ndarray, cx: int, cz: int, radius: int, target: int) -> None:
    size = elev.shape[0]
    for z in range(max(0, cz - radius), min(size, cz + radius + 1)):
        for x in range(max(0, cx - radius), min(size, cx + radius + 1)):
            d = math.hypot(x - cx, z - cz)
            if d > radius:
                continue
            f = 0.5 + 0.5 * math.cos(math.pi * min(1.0, d / radius))
            elev[z, x] = int(round(elev[z, x] * (1 - f) + target * f))


# --------------------------------------------------------------------- strata
# Each theme: (surface, subsoil list[(thickness, block)], deep block, lake floor)
_THEMES = {
    "hills": {
        "surface": "grass_block", "subsoil": [(3, "dirt")], "deep": "deepslate",
        "stone": "stone", "lake_floor": "sand", "beach": "sand",
    },
    "canyon": {
        "surface": "sand", "subsoil": [(2, "red_sand")], "deep": "deepslate",
        "stone": "terracotta", "lake_floor": "sand", "beach": "sand",
        "bands": ["terracotta", "orange_terracotta", "red_terracotta",
                  "yellow_terracotta", "white_terracotta", "brown_terracotta"],
    },
    "snow": {
        "surface": "snow_block", "subsoil": [(3, "dirt")], "deep": "deepslate",
        "stone": "stone", "lake_floor": "gravel", "beach": "gravel",
    },
}


def _column_block(theme: str, depth: int, y: int, x: int, z: int, seed: int,
                  band_noise: float) -> str:
    cfg = _THEMES[theme]
    if y == 0:
        return "bedrock"
    for thickness, block in cfg["subsoil"]:
        if depth <= thickness:
            return block
        depth -= thickness
    if theme == "canyon":
        bands = cfg["bands"]
        band = int((y + band_noise * 3) // 4) % len(bands)
        return bands[band] if depth > 4 else cfg["stone"]
    # stone matrix with depth bands + ore speckle + rock patches
    if depth > 26:
        return cfg["deep"]
    if depth > 10 and band_noise > 0.72:
        return "andesite" if band_noise > 0.86 else "granite"
    h = _hash3(x, y, z, seed)
    if depth >= 34 and h % 997 == 0:
        return "diamond_ore"
    if depth >= 24 and h % 331 == 0:
        return "gold_ore"
    if depth >= 14 and h % 211 == 0:
        return "iron_ore"
    if h % 89 == 0:
        return "coal_ore"
    return cfg["stone"]


# --------------------------------------------------------------------- structures

def _tree(region: Region, x: int, y: int, z: int, rng: random.Random, spruce: bool) -> None:
    if spruce:
        h = rng.randint(6, 9)
        for i in range(h):
            region.set(x, y + i, z, _B("spruce_log"))
        for dy in range(h - 2, h + 2):
            r = 2 if dy < h else 1
            for dx in range(-r, r + 1):
                for dz in range(-r, r + 1):
                    if abs(dx) == r and abs(dz) == r and rng.random() < 0.7:
                        continue
                    if dx == 0 and dz == 0 and dy < h:
                        continue
                    region.set(x + dx, y + dy, z + dz, _B("spruce_leaves"))
        region.set(x, y + h, z, _B("spruce_leaves"))
    else:
        h = rng.randint(4, 6)
        for i in range(h):
            region.set(x, y + i, z, _B("oak_log"))
        for dy in range(h - 1, h + 2):
            r = 2 if dy < h + 1 else 1
            for dx in range(-r, r + 1):
                for dz in range(-r, r + 1):
                    if dx == 0 and dz == 0 and dy < h:
                        continue
                    if region.get(x + dx, y + dy, z + dz) is None:
                        region.set(x + dx, y + dy, z + dz, _B("oak_leaves"))


def _house(region: Region, x: int, y: int, z: int, wall: str, roof: str) -> None:
    """7x5 cottage: stone base course, plank walls, slab roof, glass windows."""
    for dx in range(-3, 4):
        for dz in range(-2, 3):
            region.set(x + dx, y, z + dz, _B("cobblestone"))
    for dy in (1, 2, 3):
        for dx in range(-3, 4):
            for dz in range(-2, 3):
                if -3 < dx < 3 and -2 < dz < 2:
                    continue
                mat = wall
                if dy == 2 and dz in (-2, 2) and dx in (-2, 0, 2):
                    mat = "glass"
                if dy in (1, 2) and dz == 2 and dx == 0:
                    continue  # door gap (front)
                region.set(x + dx, y + dy, z + dz, _B(mat))
    for dx in range(-3, 4):
        for dz in range(-2, 3):
            if abs(dz) == 2:
                region.set(x + dx, y + 4, z + dz, _B(roof))
            elif dz == 0:
                region.set(x + dx, y + 5, z + dz, _B(roof))
            elif dz == -1:
                region.set(x + dx, y + 4, z + dz, _B(roof))
    region.set(x, y + 4, z, _B("glowstone"))


def _watchtower(region: Region, x: int, y: int, z: int) -> None:
    for dy in range(0, 11):
        for dx in range(-1, 2):
            for dz in range(-1, 2):
                if dx == 0 and dz == 0 and dy > 0:
                    continue
                if dy == 0:
                    region.set(x + dx, y + dy, z + dz, _B("stone_bricks"))
                elif dy < 10:
                    if dy == 1 and dz == 1 and dx == 0:
                        continue  # door
                    region.set(x + dx, y + dy, z + dz, _B("stone_bricks"))
    region.set(x, y + 10, z, _B("stone_bricks"))
    for dx in (-1, 1):
        for dz in (-1, 1):
            region.set(x + dx, y + 11, z + dz, _B("cobblestone"))
    region.set(x, y + 11, z, _B("glowstone"))


def _lamp(region: Region, x: int, y: int, z: int) -> None:
    region.set(x, y + 1, z, _B("spruce_log"))
    region.set(x, y + 2, z, _B("glowstone"))


# --------------------------------------------------------------------- builder

def build_massive_map(theme: str = "hills", seed: int = 42, size: int = 224,
                      min_depth: int = 41) -> BuildCanvas:
    """One massive solid-terrain map. Every column is >= min_depth blocks thick
    (bedrock at y=0, surface at y >= min_depth)."""
    if theme not in _THEMES:
        raise ValueError(f"unknown theme {theme!r} (hills|canyon|snow)")
    cfg = _THEMES[theme]
    rng = random.Random(seed * 7919 + size)
    base = min_depth + 6
    elev = _heightmap(size, seed, base, 6.0)
    elev = np.clip(elev, min_depth, min_depth + 14)

    c = size // 2
    # flattened pads: centre structure + two spawn pads
    _flatten(elev, c, c, max(8, size // 16), int(elev[c, c]))
    s1x, s1z = size // 4, c
    s2x, s2z = (3 * size) // 4, c
    _flatten(elev, s1x, s1z, 7, int(elev[s1z, s1x]))
    _flatten(elev, s2x, s2z, 7, int(elev[s2z, s2x]))

    # lake (hills/snow) or canyon carve
    water_level = None
    lake_c = (size // 3, (2 * size) // 3)
    if theme in ("hills", "snow"):
        deep = int(elev[lake_c[1], lake_c[0]]) - 4
        r = max(9, size // 14)
        for z in range(max(0, lake_c[1] - r - 3), min(size, lake_c[1] + r + 4)):
            for x in range(max(0, lake_c[0] - r - 3), min(size, lake_c[0] + r + 4)):
                d = math.hypot(x - lake_c[0], z - lake_c[1])
                if d < r:
                    elev[z, x] = int(round(deep + (elev[z, x] - deep) * (d / r) ** 2))
        water_level = deep + 2
    if theme == "canyon":
        for z in range(size):
            cx = c + int(math.sin(z * 0.045 + seed) * size * 0.09)
            for x in range(size):
                d = abs(x - cx)
                if d < 16:
                    drop = 11.0 * (0.5 + 0.5 * math.cos(math.pi * d / 16))
                    elev[z, x] = max(min_depth, int(elev[z, x] - drop))
        # mesa pillars
        for _ in range(5):
            mx, mz = rng.randint(12, size - 13), rng.randint(12, size - 13)
            top = int(elev[mz, mx]) + rng.randint(8, 13)
            for z in range(mz - 4, mz + 5):
                for x in range(mx - 4, mx + 5):
                    if 0 <= x < size and 0 <= z < size and math.hypot(x - mx, z - mz) < 4.5:
                        elev[z, x] = max(int(elev[z, x]), top)

    elev = np.clip(elev, min_depth, min_depth + 20)  # guarantee: 40+ layers, then bedrock
    band_rng = np.random.default_rng(seed + 5)
    band_noise = _noise_grid(band_rng, size, 9)

    region = Region(f"massive_{theme}")
    surf, deep_block, lake_floor = cfg["surface"], cfg["deep"], cfg["lake_floor"]
    for z in range(size):
        for x in range(size):
            top = int(elev[z, x])
            in_lake = water_level is not None and top < water_level
            for y in range(top + 1):
                depth = top - y
                if y == top:
                    block = lake_floor if in_lake else (cfg["beach"] if water_level and top <= water_level + 1 else surf)
                    if theme == "canyon" and _hash3(x, 0, z, seed) % 23 == 0:
                        block = "red_sand"
                else:
                    block = _column_block(theme, depth, y, x, z, seed, float(band_noise[z, x]))
                region.blocks[(x, y, z)] = _B(block)
            if in_lake:
                top_block = "ice" if theme == "snow" else "water"
                for y in range(top + 1, water_level + 1):
                    region.blocks[(x, y, z)] = _B(top_block)

    cx_e, cz_e = c, int(elev[c, c])
    if theme == "hills":
        _watchtower(region, c, cz_e + 1, c)
        _house(region, size // 5, int(elev[size // 3, size // 5]) + 1, size // 3, "oak_planks", "spruce_planks")
        _house(region, (4 * size) // 5, int(elev[(2 * size) // 3, (4 * size) // 5]) + 1, (2 * size) // 3, "spruce_planks", "dark_oak_planks")
        for _ in range(size * size // 700):
            x, z = rng.randint(3, size - 4), rng.randint(3, size - 4)
            if abs(x - lake_c[0]) < 12 and abs(z - lake_c[1]) < 12:
                continue
            if water_level and int(elev[z, x]) < water_level + 1:
                continue
            _tree(region, x, int(elev[z, x]) + 1, z, rng, spruce=False)
        for x in range(size):
            if _hash3(x, 1, c + 9, seed) % 41 == 0:
                region.set(x, int(elev[c + 9, x]) + 1, c + 9, _B("short_grass"))
    elif theme == "canyon":
        # bridge across the channel at the centre row
        by = int(elev[c, c - 20]) + 1
        for x in range(c - 20, c + 21):
            region.set(x, by, c, _B("oak_planks"))
            region.set(x, by, c + 1, _B("oak_planks"))
            if x % 4 == 0:
                region.set(x, by + 1, c, _B("oak_fence"))
                region.set(x, by + 1, c + 1, _B("oak_fence"))
        for _ in range(size * size // 2600):
            x, z = rng.randint(3, size - 4), rng.randint(3, size - 4)
            kind = rng.random()
            y = int(elev[z, x]) + 1
            if kind < 0.4:
                region.set(x, y, z, _B("cactus"))
                if rng.random() < 0.6:
                    region.set(x, y + 1, z, _B("cactus"))
            elif kind < 0.7:
                region.set(x, y, z, _B("dead_bush"))
            else:
                region.set(x, y, z, _B("bone_block"))
        # desert well near centre
        wx, wz = c + 10, c - 12
        wy = int(elev[wz, wx])
        for dx in (-1, 0, 1):
            for dz in (-1, 0, 1):
                if dx == 0 and dz == 0:
                    continue
                region.set(wx + dx, wy + 1, wz + dz, _B("sandstone"))
        region.set(wx, wy + 1, wz, _B("water"))
        _put_block(region, wx, wy + 2, wz - 1, "spruce_fence")
        _put_block(region, wx, wy + 2, wz + 1, "spruce_fence")
        slab = parse_bs("minecraft:oak_slab[type=top]")
        region.set(wx, wy + 3, wz - 1, slab)
        region.set(wx, wy + 3, wz + 1, slab)
    else:  # snow
        # igloo: packed-ice shell with a door gap
        ix, iz = (2 * size) // 3, size // 3
        iy = int(elev[iz, ix]) + 1
        for dx in range(-2, 3):
            for dz in range(-2, 3):
                if abs(dx) == 2 or abs(dz) == 2:
                    for dy in (0, 1):
                        if dz == 2 and dx == 0 and dy == 0:
                            continue
                        region.set(ix + dx, iy + dy, iz + dz, _B("packed_ice"))
                region.set(ix + dx, iy + 3, iz + dz, _B("snow_block"))
        for _ in range(size * size // 500):
            x, z = rng.randint(3, size - 4), rng.randint(3, size - 4)
            if abs(x - lake_c[0]) < 12 and abs(z - lake_c[1]) < 12:
                continue
            if water_level and int(elev[z, x]) < water_level + 1:
                continue
            _tree(region, x, int(elev[z, x]) + 1, z, rng, spruce=True)
    # lamp posts at spawn pads and centre
    for (lx, lz) in [(s1x - 4, s1z - 4), (s2x + 4, s2z + 4), (c - 6, c - 6), (c + 6, c + 6)]:
        if 0 <= lx < size and 0 <= lz < size:
            _lamp(region, lx, int(elev[lz, lx]) + 1, lz)
    # gravel paths centre -> spawn pads (top block only)
    for (tx, tz) in [(s1x, s1z), (s2x, s2z)]:
        steps = max(abs(tx - c), abs(tz - c), 1)
        for i in range(steps + 1):
            x = round(c + (tx - c) * i / steps)
            z = round(c + (tz - c) * i / steps)
            region.set(x, int(elev[z, x]), z, _B("gravel"))

    if size <= 96:  # big maps skip the solver pass (no directional shapes that need it)
        solve_blockstates(region)
    canvas = BuildCanvas()
    canvas.add(region)
    return canvas


def _put_block(region: Region, x: int, y: int, z: int, mat: str) -> None:
    region.set(x, y, z, _B(mat))


MAPS = [
    ("massive_hills_arena", "hills", 1337, "TERRAIN", "Massive Hills"),
    ("massive_canyon_arena", "canyon", 7331, "TERRAIN", "Massive Canyon"),
    ("massive_snow_arena", "snow", 9021, "SMP", "Massive Snowfall"),
]
