"""Massive Unstable-themed capital cities (1000x1000-block schematics).

Three capitals inspired by the Unstable SMP (Unstable Universe) wiki:

* ``capitol_city`` — the Desert-Empire Capitol City near spawn: sandstone
  avenues in a strict grid, a >100-block Main Building tower in the
  central plaza, Market Street shop stalls, a multi-track train station,
  the Grand Hotel, lion statues flanking the south gate, an arena and a
  walled ring with corner towers and gatehouses.
* ``steampunk_city`` — copper-and-brick industrial capital: clock tower
  with four faces, a factory district of chimneys, an elevated rail ring
  on pillars, gear monuments and a moored airship.
* ``highwater_city`` — canal capital: waterways where other cities put
  streets, bridges over the canals, quartz-and-glazed-terracotta houses,
  docks, a pier over the lake outside the south gate and a lighthouse.

* ``unstable_colossus`` — THE COLOSSUS OF SPAWN: one single custom
  massive build, a ~260-block armored knight statue (gold sun emblem,
  point-down golden sword, heater shield, red-plumed helm) on a
  three-tier plinth, on a cliff island with banner avenue and ruined
  ring wall (Spawn-castle style, custom design).

Cities are built on a 200-block tile grid (one Region per tile, coords
centred on 0) so .litematic export stays lean and blockstate solving
runs per tile. The default footprint is 1000x1000 blocks (`city_size`
option); smaller sizes work for tests/previews.
"""

from __future__ import annotations

import math
import random
from typing import Dict, List, Optional, Tuple

import numpy as np

from .core.blockstates import solve_blockstates
from .core.grid import BS, BuildCanvas, Region, bs

TILE = 200
_DEFAULTS = {"city_size": 1000}


def _sc(v: float, u: float, lo: float) -> int:
    """Scale a 1000-city dimension by u, with a floor."""
    return max(int(lo), int(round(v * u)))


class _City:
    """Tile-routed block writer: absolute coords in, per-tile Regions out."""

    def __init__(self, size: int) -> None:
        self.size = size
        self.half = size // 2
        self.lo = -self.half
        self.hi = self.half - 1
        self.regions: Dict[Tuple[int, int], Region] = {}

    def _tile(self, x: int, z: int) -> Region:
        key = ((x - self.lo) // TILE, (z - self.lo) // TILE)
        r = self.regions.get(key)
        if r is None:
            r = Region(f"tile_{key[0]}_{key[1]}")
            self.regions[key] = r
        return r

    def inb(self, x: int, z: int) -> bool:
        return self.lo <= x <= self.hi and self.lo <= z <= self.hi

    def set(self, x: int, y: int, z: int, v) -> None:
        if self.inb(x, z):
            self._tile(x, z).set(x, y, z, v)

    def get(self, x: int, y: int, z: int):
        r = self.regions.get(((x - self.lo) // TILE, (z - self.lo) // TILE))
        return r.get(x, y, z) if r else None

    def box(self, x0: int, y0: int, z0: int, x1: int, y1: int, z1: int, v) -> None:
        for x in range(min(x0, x1), max(x0, x1) + 1):
            for y in range(min(y0, y1), max(y0, y1) + 1):
                for z in range(min(z0, z1), max(z0, z1) + 1):
                    self.set(x, y, z, v)

    def canvas(self) -> BuildCanvas:
        c = BuildCanvas()
        for key in sorted(self.regions):
            c.add(self.regions[key])
        return c


# --------------------------------------------------------------------- themes
def _mats(**kw) -> Dict[str, BS]:
    return {k: bs(v) for k, v in kw.items()}


_THEMES: Dict[str, Dict[str, object]] = {
    "desert": {
        "mats": _mats(
            surface="sand", surface2="red_sand", sub="sandstone", deep="smooth_sandstone",
            road="smooth_sandstone", plaza_a="sandstone", plaza_b="cut_sandstone",
            wall_fort="sandstone", wall_fort_trim="smooth_sandstone",
            trim="dark_oak_log", floor="smooth_sandstone", glass="glass",
            roof_stair="sandstone_stairs", roof_slab="sandstone_slab",
            accent="gold_block", lamp_post="oak_fence", lamp="lantern",
            leaf="oak_leaves", trunk="oak_log", water_floor="sandstone",
            tower_wall="smooth_sandstone", tower_trim="cut_sandstone",
        ),
        "house_walls": ["sandstone", "smooth_sandstone", "white_terracotta",
                        "sandstone", "yellow_terracotta"],
        "density": 0.82,
    },
    "steampunk": {
        "mats": _mats(
            surface="dirt", surface2="grass_block", sub="coarse_dirt", deep="stone",
            road="stone_bricks", plaza_a="polished_blackstone_bricks", plaza_b="deepslate_bricks",
            wall_fort="deepslate_bricks", wall_fort_trim="polished_deepslate",
            trim="dark_oak_log", floor="dark_oak_planks", glass="tinted_glass",
            roof_stair="dark_oak_stairs", roof_slab="dark_oak_slab",
            accent="oxidized_copper", lamp_post="iron_bars", lamp="soul_lantern",
            leaf="oak_leaves", trunk="spruce_log", water_floor="stone_bricks",
            tower_wall="stone_bricks", tower_trim="polished_blackstone_bricks",
        ),
        "house_walls": ["bricks", "bricks", "deepslate_bricks", "mud_bricks"],
        "density": 0.86,
    },
    "highwater": {
        "mats": _mats(
            surface="grass_block", surface2="sand", sub="dirt", deep="stone",
            road="smooth_stone", plaza_a="quartz_block", plaza_b="smooth_quartz",
            wall_fort="quartz_block", wall_fort_trim="sea_lantern",
            trim="oak_log", floor="oak_planks", glass="glass",
            roof_stair="blue_terracotta", roof_slab="cyan_terracotta",
            accent="prismarine", lamp_post="oak_fence", lamp="sea_lantern",
            leaf="oak_leaves", trunk="oak_log", water_floor="prismarine_bricks",
            tower_wall="quartz_block", tower_trim="prismarine_bricks",
        ),
        "house_walls": ["white_concrete", "quartz_block", "white_terracotta"],
        "density": 0.76,
    },
}
# highwater roofs need real stair/slab ids (terracotta blocks are solid):
_THEMES["highwater"]["mats"]["roof_stair"] = bs("prismarine_stairs")
_THEMES["highwater"]["mats"]["roof_slab"] = bs("dark_prismarine_slab")


# ------------------------------------------------------------------ primaries
def _noise(rng: random.Random, size: int, cell: int = 64) -> np.ndarray:
    """Bilinear-upsampled smooth noise in [-1, 1], shape (size, size)."""
    n = size // cell + 3
    coarse = np.array([[rng.uniform(-1, 1) for _ in range(n)] for _ in range(n)])
    pos = np.arange(size) / cell
    i0 = np.clip(np.floor(pos).astype(int), 0, n - 2)
    f = (pos - np.floor(pos))[:, None]
    a = coarse[i0][:, i0]
    b = coarse[i0][:, i0 + 1]
    c = coarse[i0 + 1][:, i0]
    d = coarse[i0 + 1][:, i0 + 1]
    fx = f.T
    return a * (1 - fx) * (1 - f) + b * fx * (1 - f) + c * (1 - fx) * f + d * fx * f


def _disc(city: _City, cx: int, cz: int, r: int, y: int, v) -> None:
    for dx in range(-r, r + 1):
        for dz in range(-r, r + 1):
            if dx * dx + dz * dz <= r * r:
                city.set(cx + dx, y, cz + dz, v)


def _ring(city: _City, cx: int, cz: int, r: float, y: int, v) -> None:
    ri = int(math.ceil(r))
    for dx in range(-ri, ri + 1):
        for dz in range(-ri, ri + 1):
            d = math.hypot(dx, dz)
            if r - 1.1 <= d <= r + 0.6:
                city.set(cx + dx, y, cz + dz, v)


def _ring_xy(city: _City, cx: int, cy: int, cz: int, r: float, v) -> None:
    """Vertical ring in the XY plane at fixed z (clock rims, gear wheels)."""
    ri = int(math.ceil(r)) + 1
    for dx in range(-ri, ri + 1):
        for dy in range(-ri, ri + 1):
            d = math.hypot(dx, dy)
            if r - 1.1 <= d <= r + 0.6:
                city.set(cx + dx, cy + dy, cz, v)


def _ellipsoid(city: _City, cx: int, cy: int, cz: int, rx: int, ry: int, rz: int,
               v, hollow: bool = False) -> None:
    for dx in range(-rx, rx + 1):
        for dy in range(-ry, ry + 1):
            for dz in range(-rz, rz + 1):
                q = (dx / max(rx, 1)) ** 2 + (dy / max(ry, 1)) ** 2 + (dz / max(rz, 1)) ** 2
                if q <= 1.0 and not (hollow and q <= 0.55):
                    city.set(cx + dx, cy + dy, cz + dz, v)


def _stair_line(city: _City, p0: Tuple[int, int, int], p1: Tuple[int, int, int], v) -> None:
    """Face-connected staircase between two points (ropes, palm trunks)."""
    x, y, z = p0
    city.set(x, y, z, v)
    while (x, y, z) != p1:
        dx = (p1[0] > x) - (p1[0] < x)
        dy = (p1[1] > y) - (p1[1] < y)
        dz = (p1[2] > z) - (p1[2] < z)
        rem = sorted(((abs(p1[0] - x), 0), (abs(p1[1] - y), 1), (abs(p1[2] - z), 2)),
                     reverse=True)
        axis = rem[0][1]
        if axis == 0:
            x += dx
        elif axis == 1:
            y += dy
        else:
            z += dz
        city.set(x, y, z, v)


def _tree(city: _City, th, x: int, z: int, ground: int, kind: str) -> None:
    m = th["mats"]
    if kind == "palm":
        top = (x + 2, ground + 7, z)
        _stair_line(city, (x, ground + 1, z), top, m["trunk"])
        for ang in range(6):
            fx = top[0] + int(round(3 * math.cos(ang * math.pi / 3)))
            fz = top[2] + int(round(3 * math.sin(ang * math.pi / 3)))
            _stair_line(city, top, (fx, top[1] + 1, fz), m["leaf"])
            _stair_line(city, (fx, top[1] + 1, fz), (fx, top[1], fz), m["leaf"])
        return
    trunk_h = 4
    city.box(x, ground + 1, z, x, ground + trunk_h, z, m["trunk"])
    _ellipsoid(city, x, ground + trunk_h + 1, z, 2, 2, 2, m["leaf"])
    _ellipsoid(city, x, ground + trunk_h + 3, z, 1, 1, 1, m["leaf"])


def _lamp(city: _City, th, x: int, z: int, ground: int) -> None:
    m = th["mats"]
    city.set(x, ground + 1, z, m["lamp_post"])
    city.set(x, ground + 2, z, m["lamp_post"])
    city.set(x, ground + 3, z, m["lamp"])


# -------------------------------------------------------------------- houses
def _building(city: _City, th, cx: int, cz: int, w: int, d: int,
              rng: random.Random, ground: int = 0, floors: Optional[int] = None,
              roof: Optional[str] = None) -> None:
    m = th["mats"]
    wall = bs(rng.choice(th["house_walls"]))
    x0, x1 = cx - w // 2, cx - w // 2 + w - 1
    z0, z1 = cz - d // 2, cz - d // 2 + d - 1
    if floors is None:
        floors = rng.choices([1, 2, 3], weights=[3, 4, 2])[0]
    fh = 4
    top_wall = ground + 1 + floors * fh - 1
    # floor slab at street level
    city.box(x0, ground + 1, z0, x1, ground + 1, z1, m["floor"])
    door_x = cx - 1
    perimeter = ([(x, z0) for x in range(x0, x1 + 1)] + [(x, z1) for x in range(x0, x1 + 1)]
                 + [(x0, z) for z in range(z0 + 1, z1)] + [(x1, z) for z in range(z0 + 1, z1)])
    for idx, (x, z) in enumerate(perimeter):
        corner = x in (x0, x1) and z in (z0, z1)
        for y in range(ground + 2, top_wall + 1):
            rel = y - (ground + 2)
            floor_rel = rel % fh
            if (x, z) == (door_x, z1) or (x, z) == (door_x + 1, z1):
                if rel < 3:
                    continue  # doorway gap (south side)
            v = m["trim"] if corner else wall
            if floor_rel == 2 and not corner and idx % 3 == 1:
                v = m["glass"]
            city.set(x, y, z, v)
    for f in range(1, floors):
        city.box(x0, ground + 1 + f * fh, z0, x1, ground + 1 + f * fh, z1, m["floor"])
    city.box(door_x, ground + 1, z1 + 1, door_x + 1, ground + 1, z1 + 1, m["floor"])
    if rng.random() < 0.45:
        _lamp(city, th, door_x + 3, z1 + 1, ground)
    roof = roof or rng.choices(["gable", "flat", "pyramid", "dome"],
                                weights=[5, 2, 2, 1])[0]
    ry = top_wall + 1
    if roof == "gable":
        levels = max(1, (d // 2) + 1)
        for lvl in range(levels):
            y = ry + lvl
            za, zb = z0 - 1 + lvl, z1 + 1 - lvl
            if za > zb:
                break
            mat = m["roof_stair"] if lvl == 0 else m["roof_slab"]
            if za == zb:
                mat = m["trim"]
            for x in range(x0 - 1, x1 + 2):
                city.set(x, y, za, mat)
                if zb != za:
                    city.set(x, y, zb, mat)
            for zz in range(za, zb + 1):
                city.set(x0, y, zz, wall)
                city.set(x1, y, zz, wall)
    elif roof == "flat":
        city.box(x0 - 1, ry, z0 - 1, x1 + 1, ry, z1 + 1, m["roof_slab"])
        for x in range(x0 - 1, x1 + 2):
            city.set(x, ry + 1, z0 - 1, wall)
            city.set(x, ry + 1, z1 + 1, wall)
        for z in range(z0, z1 + 1):
            city.set(x0 - 1, ry + 1, z, wall)
            city.set(x1 + 1, ry + 1, z, wall)
    elif roof == "pyramid":
        levels = max(1, min(w, d) // 2)
        for lvl in range(levels):
            y = ry + lvl
            xa, xb = x0 - 1 + lvl, x1 + 1 - lvl
            za, zb = z0 - 1 + lvl, z1 + 1 - lvl
            if xa > xb or za > zb:
                break
            mat = m["roof_slab"]
            city.box(xa, y, za, xb, y, zb, mat)
        city.set(cx, ry + levels, cz, m["accent"] if rng.random() < 0.3 else m["trim"])
    else:  # dome
        dh = max(2, min(w, d) // 3)
        for dy in range(dh + 1):
            y = ry + dy
            frac = 1.0 - (dy / max(dh, 1)) ** 1.5
            rw = max(1, int((w // 2 + 1) * math.sqrt(frac)))
            rd = max(1, int((d // 2 + 1) * math.sqrt(frac)))
            for x in range(cx - rw, cx + rw + 1):
                for z in range(cz - rd, cz + rd + 1):
                    if ((x - cx) / max(rw, 1)) ** 2 + ((z - cz) / max(rd, 1)) ** 2 <= 1.0:
                        city.set(x, y, z, m["roof_slab"])
    if rng.random() < 0.35:  # chimney
        chx, chz = (x1, z0) if rng.random() < 0.5 else (x0, z1)
        chy = ry
        city.box(chx, chy, chz, chx, chy + 2, chz,
                 wall if roof != "flat" else wall)
        city.set(chx, chy + 3, chz, m["trim"])


def _round_tower(city: _City, cx: int, cz: int, r: int, h: int, wall, trim,
                 roof_mat, ground: int = 0, cap: str = "cone") -> None:
    for y in range(ground + 1, ground + h + 1):
        _ring(city, cx, cz, r, y, wall)
        if y % 9 == 0:
            _disc(city, cx, cz, r, y, trim)
    for (dx, dz) in ((r, 0), (-r, 0), (0, r), (0, -r)):
        city.box(cx + dx, ground + 1, cz + dz, cx + dx, ground + h, cz + dz, trim)
    top = ground + h
    if cap == "cone":
        for lvl in range(max(2, r)):
            y = top + 1 + lvl
            rr = r + 1 - lvl
            _disc(city, cx, cz, rr + 1 if lvl == 0 else rr, y, roof_mat)
    elif cap == "flat":
        _disc(city, cx, cz, r + 1, top + 1, trim)
        _ring(city, cx, cz, r + 1, top + 2, wall)


# ------------------------------------------------------------------ landmarks
def _main_tower_desert(city: _City, th, u: float) -> None:
    m = th["mats"]
    wall, trim, accent = m["tower_wall"], m["tower_trim"], m["accent"]
    tiers = [(36, 30), (28, 38), (20, 32)]  # (footprint, height) at u=1
    y = 1
    for foot0, h0 in tiers:
        foot = _sc(foot0, u, 16)
        hh = _sc(h0, u, 10)
        half_f = foot // 2
        for yy in range(y, y + hh):
            for x in range(-half_f, -half_f + foot):
                for z in (-half_f, -half_f + foot - 1):
                    v = trim if (abs(x) == half_f or x == -half_f + foot - 1) and z in (-half_f, -half_f + foot - 1) else wall
                    city.set(x, yy, z, v)
                if yy % 6 == 5:
                    city.set(x, yy, -half_f + foot - 1, m["glass"])
            for z in range(-half_f + 1, -half_f + foot - 1):
                for x in (-half_f, -half_f + foot - 1):
                    city.set(x, yy, z, trim if abs(z) == half_f else wall)
        city.box(-half_f - 1, y + hh, -half_f - 1, -half_f + foot, y + hh, -half_f + foot, trim)
        y += hh
    # gold crown band + spire
    crown_r = _sc(11, u, 7)
    city.box(-crown_r, y, -crown_r, crown_r, y, crown_r, accent)
    spire_h = _sc(14, u, 6)
    for lvl in range(spire_h):
        r = max(1, crown_r - 1 - lvl * (crown_r - 1) // max(spire_h, 1))
        for x in range(-r, r + 1):
            for z in range(-r, r + 1):
                city.set(x, y + 1 + lvl, z, trim)
    city.set(0, y + 1 + spire_h, 0, accent)


def _grand_hotel(city: _City, th, cx: int, cz: int, u: float) -> None:
    m = th["mats"]
    w, d, h = _sc(64, u, 30), _sc(36, u, 18), _sc(28, u, 14)
    x0, x1 = cx - w // 2, cx - w // 2 + w - 1
    z0, z1 = cz - d // 2, cz - d // 2 + d - 1
    city.box(x0, 1, z0, x1, 1, z1, m["floor"])
    for y in range(2, h + 1):
        for x in range(x0, x1 + 1):
            for z in (z0, z1):
                v = m["glass"] if (y % 4 == 2 and x % 4 == 2) else m["tower_wall"]
                if x in (x0, x1) and z in (z0, z1):
                    v = m["trim"]
                city.set(x, y, z, v)
        for z in range(z0 + 1, z1):
            for x in (x0, x1):
                v = m["glass"] if (y % 4 == 2 and z % 4 == 2) else m["tower_wall"]
                city.set(x, y, z, v)
        if y % 9 == 0:
            city.box(x0, y, z0, x1, y, z1, m["floor"])
    city.box(x0 - 1, h + 1, z0 - 1, x1 + 1, h + 1, z1 + 1, m["roof_slab"])
    for x in range(x0 - 1, x1 + 2):
        city.set(x, h + 2, z0 - 1, m["tower_wall"])
        city.set(x, h + 2, z1 + 1, m["tower_wall"])
    # entrance portico (south)
    for px in (cx - 6, cx + 6):
        city.box(px, 1, z1 + 3, px, 7, z1 + 3, m["trim"])
    city.box(cx - 7, 8, z1 + 2, cx + 7, 8, z1 + 4, m["accent"])
    for gx in (cx - 1, cx):
        for yy in range(2, 6):
            city.set(gx, yy, z1, None)


def _train_station(city: _City, th, u: float, half_in: int) -> None:
    m = th["mats"]
    rail = bs("iron_block")
    tie = bs("dark_oak_planks")
    bed = m["wall_fort"]
    xw = _sc(230, u, 70)
    z0 = _sc(322, u, 40)
    z1 = half_in - 4
    city.box(-xw, 1, z0, xw, 1, z1, bed)
    tracks = max(4, int(12 * u))
    span = z1 - z0 - 6
    for i in range(tracks):
        tz = z0 + 3 + i * max(1, span // max(tracks, 1))
        for x in range(-xw, xw + 1):
            city.set(x, 2, tz - 1, rail)
            city.set(x, 2, tz + 1, rail)
            if x % 4 == 0:
                city.set(x, 2, tz, tie)
    # canopy on pillars over the middle tracks
    cz0 = z0 + span * 2 // 5
    cz1 = z0 + span * 3 // 5
    for x in range(-xw + 8, xw - 7, 24):
        city.box(x, 2, cz0, x, 11, cz0, m["trim"])
        city.box(x, 2, cz1, x, 11, cz1, m["trim"])
    city.box(-xw + 6, 12, cz0 - 2, xw - 6, 12, cz1 + 2, m["roof_slab"])
    # station hall (west end)
    hx = -xw + _sc(30, u, 16)
    _building(city, th, hx, (z0 + z1) // 2, _sc(40, u, 20), _sc(30, u, 16),
              random.Random(99), floors=2, roof="gable")


def _arena(city: _City, th, cx: int, cz: int, u: float) -> None:
    m = th["mats"]
    r = _sc(55, u, 26)
    wall, trim = m["wall_fort"], m["trim"]
    # outer ring wall with a south entrance gap
    for y in range(1, 17):
        for dx in range(-r, r + 1):
            for dz in range(-r, r + 1):
                d = math.hypot(dx, dz)
                if r - 1.5 <= d <= r + 0.5:
                    if dz > r - 4 and abs(dx) <= 3:
                        continue
                    city.set(cx + dx, y, cz + dz, wall)
    # seating tiers
    for t in range(5):
        rr = r - 3 - t * 3
        yy = 3 + t * 2
        for dx in range(-rr, rr + 1):
            for dz in range(-rr, rr + 1):
                d = math.hypot(dx, dz)
                if rr - 2.5 <= d <= rr + 0.5:
                    city.box(cx + dx, 1, cz + dz, cx + dx, yy, cz + dz,
                             trim if t % 2 else wall)
    _disc(city, cx, cz, r - 16, 2, bs("grass_block"))
    _ring(city, cx, cz, r - 15, 2, m["plaza_b"])
    # colonnade top ring
    for ang in range(24):
        a = ang * math.pi / 12
        px = cx + int(round(r * math.cos(a)))
        pz = cz + int(round(r * math.sin(a)))
        city.box(px, 17, pz, px, 21, pz, trim)
    _ring(city, cx, cz, r, 22, m["roof_slab"])


def _lion(city: _City, th, cx: int, cz: int, u: float) -> None:
    """Stylized seated lion on a pillar, facing south (+z)."""
    m = th["mats"]
    body_m = m["plaza_a"]
    mane_m = m["accent"]
    s = max(1, int(round(u)))  # statue scale (1 at 1000)
    pw = 2 + s
    city.box(cx - pw, 1, cz - pw, cx + pw, 8, cz + pw, m["tower_trim"])
    city.box(cx - pw - 1, 9, cz - pw - 1, cx + pw + 1, 9, cz + pw + 1, m["tower_wall"])
    base = 10
    # haunches + chest + front legs
    city.box(cx - pw, base, cz - pw, cx + pw, base + 3, cz + pw, body_m)
    city.box(cx - pw, base + 4, cz + 1, cx + pw, base + 6, cz + pw, body_m)
    for lx in (cx - pw, cx + pw):
        city.box(lx, base, cz + pw + 1, lx, base + 4, cz + pw + 1, body_m)
    # head with mane ring facing south
    hy = base + 9
    city.box(cx - 1, hy - 2, cz + pw - 1, cx + 1, hy, cz + pw + 1, body_m)
    _ring_xy(city, cx, hy - 1, cz + pw + 2, pw + 1, mane_m)
    city.box(cx - 2, hy - 3, cz + pw + 2, cx + 2, hy + 1, cz + pw + 2, mane_m)
    # tail curl
    _stair_line(city, (cx + pw, base + 2, cz - pw), (cx + pw + 2, base + 5, cz - pw - 1), mane_m)


def _clock_tower(city: _City, th, u: float) -> None:
    m = th["mats"]
    wall, trim = m["tower_wall"], m["trim"]
    foot = _sc(26, u, 14)
    h = _sc(70, u, 34)
    hf = foot // 2
    for y in range(1, h + 1):
        for x in range(-hf, -hf + foot):
            for z in (-hf, -hf + foot - 1):
                v = trim if x in (-hf, -hf + foot - 1) else wall
                if y % 8 == 4 and x % 6 == 3 and z == -hf + foot - 1:
                    v = m["glass"]
                city.set(x, y, z, v)
        for z in range(-hf + 1, -hf + foot - 1):
            for x in (-hf, -hf + foot - 1):
                city.set(x, y, z, trim if (x in (-hf, -hf + foot - 1) and z in (-hf, hf - 1)) else wall)
        if y % 12 == 0:
            city.box(-hf, y, -hf, -hf + foot - 1, y, -hf + foot - 1, m["floor"])
    clock_y = h - _sc(10, u, 6)
    face = bs("white_concrete")
    hand = bs("black_concrete")
    cr = _sc(8, u, 5)
    for dy in range(-cr, cr + 1):
        for dx in range(-cr, cr + 1):
            if dx * dx + dy * dy > cr * cr:
                continue
            v = hand if (dx == 0 and dy <= 0) or (dy == 0 and dx >= 0) else face
            city.set(dx, clock_y + dy, -hf + foot, v)
            city.set(dx, clock_y + dy, -hf - 1, v)
            city.set(-hf + foot, clock_y + dy, dx, v)
            city.set(-hf - 1, clock_y + dy, dx, v)
    city.box(-hf - 1, h + 1, -hf - 1, -hf + foot, h + 1, -hf + foot, trim)
    # copper spire tiers + finial
    spire_h = _sc(22, u, 10)
    for lvl in range(spire_h):
        rr = max(1, hf - lvl * hf // max(spire_h, 1))
        y = h + 2 + lvl
        for x in range(-rr, rr + 1):
            for z in range(-rr, rr + 1):
                city.set(x, y, z, bs("oxidized_copper") if lvl % 2 else trim)
    city.set(0, h + 2 + spire_h, 0, bs("gold_block"))
    city.box(0, h + 3 + spire_h, 0, 0, h + 3 + spire_h, 0, bs("iron_block"))


def _factory(city: _City, th, cx: int, cz: int, w: int, d: int, rng: random.Random) -> None:
    m = th["mats"]
    wall = bs("bricks")
    x0, x1 = cx - w // 2, cx - w // 2 + w - 1
    z0, z1 = cz - d // 2, cz - d // 2 + d - 1
    h = _sc(14, 1.0, 8)
    city.box(x0, 1, z0, x1, 1, z1, m["floor"])
    for y in range(2, h + 1):
        for x in range(x0, x1 + 1):
            for z in (z0, z1):
                v = bs("tinted_glass") if (y % 3 == 2 and x % 5 == 2) else wall
                city.set(x, y, z, v)
        for z in range(z0 + 1, z1):
            for x in (x0, x1):
                v = bs("tinted_glass") if (y % 3 == 2 and z % 5 == 2) else wall
                city.set(x, y, z, v)
    city.box(x0, h + 1, z0, x1, h + 1, z1, wall)
    # sawtooth roof: three ridges along x
    for ridge in range(3):
        rz = z0 + (ridge + 1) * d // 4
        for x in range(x0 - 1, x1 + 2):
            city.set(x, h + 1, rz - 2, bs("cut_copper"))
            city.set(x, h + 2, rz - 1, bs("oxidized_copper"))
            city.set(x, h + 2, rz, wall)
            city.set(x, h + 3, rz, bs("oxidized_copper"))
            city.set(x, h + 2, rz + 1, bs("cut_copper"))
            city.set(x, h + 1, rz + 2, bs("cut_copper"))
    # chimneys
    for (chx, chz) in ((x0 + 3, z0 + 3), (x1 - 3, z1 - 3)):
        ch_h = h + rng.randint(12, 20)
        for y in range(2, ch_h + 1):
            for dx in (-1, 0, 1):
                for dz in (-1, 0, 1):
                    if dx == 0 and dz == 0:
                        continue
                    v = bs("deepslate_bricks") if y < ch_h - 2 else bs("oxidized_copper")
                    city.set(chx + dx, y, chz + dz, v)
        city.box(chx - 1, ch_h + 1, chz - 1, chx + 1, ch_h + 1, chz + 1, bs("black_concrete"))


def _viaduct_ring(city: _City, th, axis: int, deck_y: int) -> None:
    m = th["mats"]
    rail = bs("iron_block")
    half_w = 2

    def seg_h(z: int, x_from: int, x_to: int):
        for x in range(min(x_from, x_to), max(x_from, x_to) + 1):
            city.box(x, deck_y, z - half_w, x, deck_y, z + half_w, m["wall_fort"])
            city.set(x, deck_y + 1, z - half_w, m["trim"])
            city.set(x, deck_y + 1, z + half_w, m["trim"])
            city.set(x, deck_y + 1, z - 1, rail)
            city.set(x, deck_y + 1, z + 1, rail)
            if x % 24 == 0:
                city.box(x - 1, 1, z - 1, x + 1, deck_y - 1, z + 1, m["tower_wall"])

    def seg_v(x: int, z_from: int, z_to: int):
        for z in range(min(z_from, z_to), max(z_from, z_to) + 1):
            city.box(x - half_w, deck_y, z, x + half_w, deck_y, z, m["wall_fort"])
            city.set(x - half_w, deck_y + 1, z, m["trim"])
            city.set(x + half_w, deck_y + 1, z, m["trim"])
            city.set(x - 1, deck_y + 1, z, rail)
            city.set(x + 1, deck_y + 1, z, rail)
            if z % 24 == 0:
                city.box(x - 1, 1, z - 1, x + 1, deck_y - 1, z + 1, m["tower_wall"])

    seg_h(-axis, -axis, axis)
    seg_h(axis, -axis, axis)
    seg_v(-axis, -axis, axis)
    seg_v(axis, -axis, axis)


def _airship(city: _City, th, cx: int, cy: int, cz: int, u: float) -> None:
    hull = bs("white_wool")
    band = bs("red_wool")
    rx, ry, rz = _sc(30, u, 14), _sc(9, u, 4), _sc(11, u, 5)
    for dx in range(-rx, rx + 1):
        for dy in range(-ry, ry + 1):
            for dz in range(-rz, rz + 1):
                q = (dx / rx) ** 2 + (dy / ry) ** 2 + (dz / rz) ** 2
                if q <= 1.0:
                    v = band if (dx in range(-rx, -rx + 4) or abs(dx) <= 2 or dx >= rx - 3) else hull
                    city.set(cx + dx, cy + dy, cz + dz, v)
    # tail fins
    city.box(cx - rx - 2, cy - 1, cz, cx - rx + 2, cy + 4, cz, band)
    city.box(cx - rx - 2, cy - 1, cz, cx - rx + 2, cy - 1, cz + 4, band)
    # gondola + struts
    gy = cy - ry - 3
    city.box(cx - 8, gy, cz - 2, cx + 8, gy + 2, cz + 2, bs("dark_oak_planks"))
    city.box(cx - 8, gy + 3, cz - 2, cx + 8, gy + 3, cz + 2, bs("spruce_log"))
    for gx in (cx - 8, cx, cx + 8):
        city.box(gx, gy + 4, cz, gx, cy - 3, cz, bs("dark_oak_log"))


def _lighthouse(city: _City, th, cx: int, cz: int, u: float) -> None:
    m = th["mats"]
    r = _sc(5, u, 3)
    h = _sc(46, u, 22)
    white, red = bs("white_concrete"), bs("red_concrete")
    for y in range(1, h + 1):
        _ring(city, cx, cz, r, y, white if (y // 6) % 2 == 0 else red)
    _disc(city, cx, cz, r + 2, h + 1, m["tower_trim"])
    _ring(city, cx, cz, r + 2, h + 2, m["tower_trim"])
    glow = bs("sea_lantern")
    city.box(cx - 1, h + 2, cz - 1, cx + 1, h + 4, cz + 1, glow)
    for lvl in range(_sc(6, u, 3)):
        rr = max(1, r + 2 - lvl)
        _disc(city, cx, cz, rr, h + 5 + lvl, m["tower_trim"])


def _shops_desert(city: _City, th, u: float, avenue_half: int, rng: random.Random) -> None:
    """Market Street stalls lining the east-west avenue."""
    m = th["mats"]
    stall_mats = [bs("terracotta"), bs("orange_terracotta"), bs("yellow_terracotta"),
                  bs("red_terracotta"), bs("white_terracotta")]
    x_end = _sc(210, u, 60)
    plaza_r = _sc(104, u, 44)
    for side in (-1, 1):
        z = side * (avenue_half + 5)
        x = plaza_r + 6
        flip = side < 0
        while x < x_end:
            w = rng.randint(5, 8)
            depth = 4
            z0 = z if side > 0 else z - depth
            city.box(x, 1, z0, x + w - 1, 1, z0 + depth - 1, m["floor"])
            for y in range(2, 5):
                city.set(x, y, z0 + (depth - 1 if side > 0 else 0), m["trim"])
                city.set(x + w - 1, y, z0 + (depth - 1 if side > 0 else 0), m["trim"])
            awn_y = 5
            for xx in range(x - 1, x + w + 1):
                for zz in range(z0 - (1 if side > 0 else 0), z0 + depth + (1 if side > 0 else 0)):
                    city.set(xx, awn_y, zz, rng.choice(stall_mats))
            city.box(x + 1, 2, z0 + (depth - 1 if side > 0 else 0),
                     x + w - 2, 2, z0 + (depth - 1 if side > 0 else 0), m["floor"])
            x += w + rng.randint(3, 7)
            flip = not flip


# ---------------------------------------------------------------------- walls
def _ring_wall(city: _City, th, half: int, wall_inset: int, u: float) -> None:
    m = th["mats"]
    wall, trim = m["wall_fort"], m["wall_fort_trim"]
    a = half - wall_inset
    h = _sc(12, u, 7)
    gate_half = _sc(5, u, 3)
    for side in range(4):
        for t in range(-a, a + 1):
            if abs(t) <= gate_half:
                continue  # gate opening
            if side == 0:
                pts = [(t, -a), (t, -a + 1), (t, -a + 2)]
            elif side == 1:
                pts = [(t, a), (t, a - 1), (t, a - 2)]
            elif side == 2:
                pts = [(-a, t), (-a + 1, t), (-a + 2, t)]
            else:
                pts = [(a, t), (a - 1, t), (a - 2, t)]
            for (x, z) in pts:
                for y in range(-2, h + 1):
                    city.set(x, y, z, wall)
                if t % 2 == 0:
                    city.set(x, h + 1, z, trim)
    # corner towers
    for sx in (-1, 1):
        for sz in (-1, 1):
            th_h = _sc(20, u, 11)
            cx, cz = sx * a, sz * a
            for y in range(-2, th_h + 1):
                _ring(city, cx, cz, _sc(6, u, 4), y, wall)
            _disc(city, cx, cz, _sc(7, u, 5), th_h + 1, trim)
            cone_lvls = _sc(5, u, 3)
            for lvl in range(cone_lvls):
                _disc(city, cx, cz, _sc(7, u, 5) - lvl, th_h + 2 + lvl, trim)
            city.set(cx, th_h + 2 + cone_lvls, cz, m["accent"])
    # gatehouse lintels + flanking turrets at mid-sides
    gh_h = _sc(17, u, 10)
    for side in range(4):
        for off in (-gate_half - 3, gate_half + 3):
            if side == 0:
                cx, cz = off, -a
            elif side == 1:
                cx, cz = off, a
            elif side == 2:
                cx, cz = -a, off
            else:
                cx, cz = a, off
            for y in range(-2, gh_h + 1):
                _ring(city, cx, cz, _sc(3, u, 2), y, wall)
            _disc(city, cx, cz, _sc(4, u, 3), gh_h + 1, trim)
        # lintel slab over the opening
        for t in range(-gate_half - 1, gate_half + 2):
            for y in range(_sc(7, u, 5), h + 1):
                if side == 0:
                    city.set(t, y, -a, wall)
                elif side == 1:
                    city.set(t, y, a, wall)
                elif side == 2:
                    city.set(-a, y, t, wall)
                else:
                    city.set(a, y, t, wall)


# -------------------------------------------------------------------- builder
def _build_capital(theme_name: str, seed: int, options: Optional[dict]) -> BuildCanvas:
    th = _THEMES[theme_name]
    m = th["mats"]
    opts = dict(_DEFAULTS)
    if options:
        opts.update(options)
    size = max(64, int(opts.get("city_size", 1000)))
    u = size / 1000.0
    rng = random.Random(seed * 131 + len(theme_name) * 17 + size)
    city = _City(size)
    half = city.half
    wall_inset = max(10, min(28, int(size * 0.028)))
    inner = half - wall_inset - 4
    avenue_half = max(3, min(7, size // 140))
    spacing = max(48, min(125, size // 8))
    plaza_r = _sc(100, u, 40)
    ring_axis = half - wall_inset - max(14, size // 12)
    street_axes = [0]
    v = spacing
    while v < inner - 8:
        street_axes += [v, -v]
        v += spacing

    # --- reservations (streets/plaza/landmarks keep plots out) -------------
    canal_rects: List[Tuple[int, int, int, int]] = []
    if theme_name == "highwater":
        cw = _sc(5, u, 3)
        c_off = _sc(140, u, 44)
        for axis in (-c_off, c_off):
            canal_rects.append((axis - cw, -inner, axis + cw, inner))
            canal_rects.append((-inner, axis - cw, inner, axis + cw))
    rects: List[Tuple[int, int, int, int]] = []
    circles: List[Tuple[int, int, int]] = [(0, 0, plaza_r + 4)]
    if theme_name == "desert":
        rects.append((_sc(150, u, 44) - _sc(36, u, 18), _sc(150, u, 44) - _sc(22, u, 12),
                      _sc(150, u, 44) + _sc(36, u, 18), _sc(150, u, 44) + _sc(22, u, 12)))
        circles.append((-_sc(310, u, 70), -_sc(300, u, 66), _sc(62, u, 30)))
        rects.append((_sc(230, u, 60), -_sc(380, u, 90), _sc(380, u, 90), -_sc(230, u, 60)))
        rects.append((-_sc(230, u, 60), _sc(322, u, 40), _sc(230, u, 60), inner))
        rects.append((-_sc(215, u, 64), -avenue_half - 10, _sc(215, u, 64), avenue_half + 10))
    elif theme_name == "steampunk":
        r0 = (_sc(165, u, 46), -_sc(285, u, 70))
        rects.append((r0[0], r0[1], inner, _sc(145, u, 44)))
        rects.append((-_sc(215, u, 64), -avenue_half - 10, _sc(215, u, 64), avenue_half + 10))
    else:  # highwater: basin + south canal mouth handled by canals
        circles.append((0, 0, plaza_r + 10))

    def blocked(x: int, z: int, pad: int = 0) -> bool:
        if math.hypot(x, z) <= plaza_r + pad:
            return True
        for (x0, z0, x1, z1) in rects:
            if x0 - pad <= x <= x1 + pad and z0 - pad <= z <= z1 + pad:
                return True
        for (cx, cz, r) in circles:
            if math.hypot(x - cx, z - cz) <= r + pad:
                return True
        for (x0, z0, x1, z1) in canal_rects:
            if x0 - pad <= x <= x1 + pad and z0 - pad <= z <= z1 + pad:
                return True
        for ax in street_axes:
            hw = avenue_half if ax == 0 else 3
            if abs(x - ax) <= hw + pad + 1 or abs(z - ax) <= hw + pad + 1:
                if abs(x) <= inner + 8 and abs(z) <= inner + 8:
                    return True
        # ring road band
        if abs(max(abs(x), abs(z)) - ring_axis) <= 5 + pad:
            return True
        return False

    # --- terrain -------------------------------------------------------------
    hmap = _noise(rng, size)
    h2 = _noise(rng, size)
    lake_c = (int(0.15 * size), half - int(0.13 * size))
    lake_r = (max(30, int(0.17 * size)), max(24, int(0.09 * size)))
    for iz in range(size):
        z = iz + city.lo
        for ix in range(size):
            x = ix + city.lo
            inside = abs(x) <= half - wall_inset and abs(z) <= half - wall_inset
            if inside:
                h = 0
            else:
                h = max(-3, min(2, int(round(hmap[iz][ix] * 2.2))))
            surf = m["surface"]
            if theme_name == "desert" and not inside and h2[iz][ix] > 0.35:
                surf = m["surface2"]
            elif theme_name == "steampunk" and inside and h2[iz][ix] > 0.25:
                surf = m["surface2"]
            if theme_name == "highwater":
                dl = ((x - lake_c[0]) / lake_r[0]) ** 2 + ((z - lake_c[1]) / lake_r[1]) ** 2
                if not inside and dl <= 1.0:
                    city.set(x, -3, z, m["sub"])
                    city.set(x, -2, z, bs("water"))
                    city.set(x, -1, z, bs("water"))
                    continue
                if not inside and dl <= 1.5:
                    surf = m["surface2"]
            city._tile(x, z).set(x, h, z, surf)
            city._tile(x, z).set(x, h - 1, z, m["sub"])

    # --- canals (highwater): carve + water + embankment floor ---------------
    if theme_name == "highwater":
        for (x0, z0, x1, z1) in canal_rects:
            for x in range(x0, x1 + 1):
                for z in range(z0, z1 + 1):
                    for y in (-1, 0, 1):
                        city.set(x, y, z, None)
                    city.set(x, -2, z, m["water_floor"])
                    city.set(x, -1, z, bs("water"))

    # --- roads ----------------------------------------------------------------
    def pave_rect(x0: int, z0: int, x1: int, z1: int, v, y: int = 0) -> None:
        for x in range(max(x0, city.lo), min(x1, city.hi) + 1):
            for z in range(max(z0, city.lo), min(z1, city.hi) + 1):
                city.set(x, y, z, v)

    pave_rect(-avenue_half, -inner - 24, avenue_half, inner + 24, m["road"])
    pave_rect(-inner - 24, -avenue_half, inner + 24, avenue_half, m["road"])
    for ax in street_axes[1:]:
        pave_rect(ax - 3, -inner, ax + 3, inner, m["road"])
        pave_rect(-inner, ax - 3, inner, ax + 3, m["road"])
    # ring road
    ra = ring_axis
    for t in range(-ra - 4, ra + 5):
        for off in range(-4, 5):
            for (x, z) in ((t, ra + off), (t, -ra + off), (ra + off, t), (-ra + off, t)):
                if abs(x) <= inner + 10 and abs(z) <= inner + 10:
                    city.set(x, 0, z, m["road"])
    # plaza paving (checker rings)
    for x in range(-plaza_r, plaza_r + 1):
        for z in range(-plaza_r, plaza_r + 1):
            d = math.hypot(x, z)
            if d <= plaza_r:
                v = m["plaza_a"] if (int(d) // 6 + (x + z)) % 2 == 0 else m["plaza_b"]
                city.set(x, 0, z, v)
    if theme_name == "highwater":
        # central basin: water disc + island (overrides plaza centre)
        br = _sc(46, u, 20)
        for x in range(-br, br + 1):
            for z in range(-br, br + 1):
                d = math.hypot(x, z)
                if d <= br:
                    city.set(x, 0, z, None)
                    city.set(x, -1, z, bs("water"))
                    city.set(x, -2, z, m["water_floor"])
        _ring(city, 0, 0, br, 0, m["tower_trim"])
        # bridges: avenue decks with rails where avenues cross canals
        for (x0, z0, x1, z1) in canal_rects:
            # N-S canal crossed by E-W avenue (z near 0)
            if x1 < x0:
                continue
            if z0 <= 0 <= z1 and abs(x0) > avenue_half:  # vertical canal
                pave_rect(x0 - 1, -avenue_half, x1 + 1, avenue_half, m["road"])
                for x in range(x0 - 1, x1 + 2):
                    city.set(x, 1, -avenue_half, m["tower_trim"])
                    city.set(x, 1, avenue_half, m["tower_trim"])
            if x0 <= 0 <= x1 and abs(z0) > avenue_half:  # horizontal canal
                pave_rect(-avenue_half, z0 - 1, avenue_half, z1 + 1, m["road"])
                for z in range(z0 - 1, z1 + 2):
                    city.set(-avenue_half, 1, z, m["tower_trim"])
                    city.set(avenue_half, 1, z, m["tower_trim"])

    # --- street lamps + avenue trees -----------------------------------------
    tree_kind = "palm" if theme_name == "desert" else "oak"
    basin_r = _sc(46, u, 20) if theme_name == "highwater" else -1
    for t in range(-inner, inner + 1, 28):
        for s in (-1, 1):
            lx, lz = s * (avenue_half + 2), t
            if city.inb(lx, lz) and math.hypot(lx, lz) > basin_r + 2:
                _lamp(city, th, lx, lz, 0)
            lx, lz = t, s * (avenue_half + 2)
            if city.inb(lx, lz) and math.hypot(lx, lz) > basin_r + 2:
                _lamp(city, th, lx, lz, 0)
    for t in range(-inner + 18, inner - 10, 36):
        for s in (-1, 1):
            if rng.random() < 0.8 and math.hypot(s * (avenue_half + 5), t) > basin_r + 2:
                _tree(city, th, s * (avenue_half + 5), t, 0, tree_kind)
            if rng.random() < 0.8 and math.hypot(t, s * (avenue_half + 5)) > basin_r + 2:
                _tree(city, th, t, s * (avenue_half + 5), 0, tree_kind)

    # --- residential plots -----------------------------------------------------
    pitch = max(18, min(26, size // 38))
    limit = inner - pitch // 2 - 2
    gx = -limit
    while gx <= limit:
        gz = -limit
        while gz <= limit:
            cx = gx + rng.randint(-3, 3)
            cz = gz + rng.randint(-3, 3)
            if not blocked(cx, cz, pad=pitch // 2 - 2) and rng.random() < th["density"]:
                w = rng.randint(11, min(20, pitch - 5))
                d = rng.randint(11, min(20, pitch - 5))
                if rng.random() < 0.3:
                    w, d = d, w
                floors = None
                if theme_name == "steampunk" and rng.random() < 0.25:
                    floors = 3
                _building(city, th, cx, cz, w, d, rng, floors=floors)
            gz += pitch
        gx += pitch

    # --- landmarks ---------------------------------------------------------------
    if theme_name == "desert":
        _shops_desert(city, th, u, avenue_half, rng)
        _main_tower_desert(city, th, u)
        _grand_hotel(city, th, _sc(150, u, 44), _sc(150, u, 44), u)
        _train_station(city, th, u, inner)
        _arena(city, th, -_sc(310, u, 70), -_sc(300, u, 66), u)
        # NW gardens: hedges, paths, palms (rect reserved above is x>0 side; mirror here)
        gcx, gcz = _sc(300, u, 70), -_sc(300, u, 66)
        for i in range(-3, 4):
            for j in range(-2, 3):
                px, pz = gcx + i * _sc(22, u, 10), gcz + j * _sc(22, u, 10)
                if rng.random() < 0.75 and abs(px) <= inner and abs(pz) <= inner:
                    _tree(city, th, px, pz, 0, "palm")
        for t in range(-_sc(70, u, 24), _sc(71, u, 24), 8):
            city.box(gcx + t, 1, gcz - _sc(70, u, 24), gcx + t, 2, gcz - _sc(70, u, 24), bs("oak_leaves"))
            city.box(gcx + t, 1, gcz + _sc(70, u, 24), gcx + t, 2, gcz + _sc(70, u, 24), bs("oak_leaves"))
        # lions flanking the south gate
        _lion(city, th, -_sc(11, u, 6), half - wall_inset - 4, u)
        _lion(city, th, _sc(11, u, 6), half - wall_inset - 4, u)
    elif theme_name == "steampunk":
        _clock_tower(city, th, u)
        _viaduct_ring(city, th, _sc(150, u, 48), _sc(15, u, 8))
        # gear monument in the plaza
        for gx_off in (-_sc(18, u, 9), _sc(18, u, 9)):
            city.box(gx_off - 2, 1, -2, gx_off + 2, 6, 2, m["tower_trim"])
            _ring_xy(city, gx_off, _sc(13, u, 7), 0, _sc(7, u, 4), bs("oxidized_copper"))
            _ring_xy(city, gx_off, _sc(13, u, 7), 0, _sc(3, u, 2), bs("cut_copper"))
        # factories in the reserved east district
        fx0, fz0 = rects[0][0] + 24, rects[0][1] + 24
        fx1, fz1 = rects[0][2] - 24, rects[0][3] - 24
        placed = []
        tries = 0
        while len(placed) < 7 and tries < 80:
            tries += 1
            fw = rng.randint(_sc(34, u, 18), _sc(52, u, 26))
            fd = rng.randint(_sc(26, u, 14), _sc(40, u, 20))
            fcx = rng.randint(fx0 + fw // 2, max(fx0 + fw // 2, fx1 - fw // 2))
            fcz = rng.randint(fz0 + fd // 2, max(fz0 + fd // 2, fz1 - fd // 2))
            rect = (fcx - fw // 2 - 4, fcz - fd // 2 - 4, fcx + fw // 2 + 4, fcz + fd // 2 + 4)
            if any(not (rect[2] < p[0] or rect[0] > p[2] or rect[3] < p[1] or rect[1] > p[3])
                   for p in placed):
                continue
            placed.append(rect)
            _factory(city, th, fcx, fcz, fw, fd, rng)
        # airship + dock tower
        ax, az = _sc(150, u, 44), -_sc(175, u, 52)
        _airship(city, th, ax, _sc(80, u, 36), az, u)
        dock_x, dock_z = ax + _sc(30, u, 14), az + _sc(18, u, 9)
        _round_tower(city, dock_x, dock_z, _sc(4, u, 3), _sc(58, u, 28),
                     m["tower_wall"], m["trim"], bs("oxidized_copper"), cap="flat")
        _stair_line(city, (ax + 8, _sc(80, u, 36) - _sc(12, u, 6), az),
                    (dock_x, _sc(58, u, 28) + 2, dock_z), bs("dark_oak_log"))
        _stair_line(city, (ax - 8, _sc(80, u, 36) - _sc(12, u, 6), az),
                    (dock_x, _sc(58, u, 28) + 2, dock_z), bs("dark_oak_log"))
    else:  # highwater
        # island fountain in the basin
        iw = _sc(7, u, 4)
        _disc(city, 0, 0, iw, 0, m["tower_trim"])
        city.box(-1, 1, -1, 1, 5, 0, m["tower_trim"])
        _disc(city, 0, 0, 3, 6, bs("prismarine"))
        _ring(city, 0, 0, 3, 7, bs("sea_lantern"))
        # lighthouse by the south canal mouth
        lh_x = _sc(140, u, 44) + _sc(9, u, 5)
        lh_z = inner - _sc(30, u, 14)
        _lighthouse(city, th, lh_x, lh_z, u)
        # pier from the south gate over the lake
        pier_x0 = -3
        for z in range(half - wall_inset, half):
            city.box(pier_x0, 0, z, pier_x0 + 6, 0, z, bs("oak_planks"))
            if z % 8 == 0:
                for px in (pier_x0, pier_x0 + 6):
                    city.box(px, -2, z, px, -1, z, bs("oak_log"))
            city.set(pier_x0, 1, z, bs("oak_fence"))
            city.set(pier_x0 + 6, 1, z, bs("oak_fence"))
        # canal-side lamps
        for (x0, z0, x1, z1) in canal_rects:
            if x1 - x0 < z1 - z0:  # vertical canal
                for z in range(z0 + 12, z1 - 10, 44):
                    _lamp(city, th, x1 + 2, z, 0)
                    _lamp(city, th, x0 - 2, z, 0)
            else:
                for x in range(x0 + 12, x1 - 10, 44):
                    _lamp(city, th, x, z1 + 2, 0)
                    _lamp(city, th, x, z0 - 2, 0)

    # --- walls last (gate lintels over the avenues) -------------------------
    _ring_wall(city, th, half, wall_inset, u)

    # --- wilderness dressing outside the walls --------------------------------
    for _ in range(900):
        x = rng.randint(city.lo + 10, city.hi - 10)
        z = rng.randint(city.lo + 10, city.hi - 10)
        if abs(x) <= half - wall_inset + 3 and abs(z) <= half - wall_inset + 3:
            continue
        ix, iz = x - city.lo, z - city.lo
        h = int(round(hmap[iz][ix] * 2.2)) if not (abs(x) <= half - wall_inset and abs(z) <= half - wall_inset) else 0
        h = max(-3, min(h, 2))
        if theme_name == "highwater":
            dl = ((x - lake_c[0]) / lake_r[0]) ** 2 + ((z - lake_c[1]) / lake_r[1]) ** 2
            if dl <= 1.2:
                continue
        if city.get(x, h + 1, z) is not None:
            continue
        r = rng.random()
        if r < 0.45:
            _tree(city, th, x, z, h, tree_kind if rng.random() < 0.6 else "oak")
        elif r < 0.7:
            city.box(x - 1, h + 1, z - 1, x + 1, h + 1, z + 1, bs("oak_leaves"))
            city.set(x, h + 2, z, bs("oak_leaves"))
        elif r < 0.85:
            city.box(x - 1, h + 1, z - 1, x, h + 2, z, bs("stone") if theme_name != "desert" else bs("sandstone"))

    # --- solve blockstates per tile --------------------------------------------
    canvas = city.canvas()
    for region in canvas.regions.values():
        solve_blockstates(region)
    return canvas


def build_capitol_city(seed: int = 42, family_name=None, options=None) -> BuildCanvas:
    """Desert-Empire Capitol City (Unstable SMP canon): sandstone capital
    with a >100-block Main Building, Market Street, train station, Grand
    Hotel, gate lions and arena. Default 1000x1000 (`city_size` option)."""
    return _build_capital("desert", seed, options)


def build_steampunk_city(seed: int = 42, family_name=None, options=None) -> BuildCanvas:
    """Steampunk City: clock tower, factory chimneys, elevated rail ring,
    gear monuments and a moored airship. Default 1000x1000."""
    return _build_capital("steampunk", seed, options)


def build_highwater_city(seed: int = 42, family_name=None, options=None) -> BuildCanvas:
    """Highwater City: canal capital with bridges, a central basin,
    lighthouse and a pier over the lake. Default 1000x1000."""
    return _build_capital("highwater", seed, options)


CAPITAL_PRESETS = {
    "capitol_city": build_capitol_city,
    "steampunk_city": build_steampunk_city,
    "highwater_city": build_highwater_city,
}


# --------------------------------------------------------------- the Colossus
def _limb(city: _City, p0: Tuple[int, int, int], p1: Tuple[int, int, int],
          w: int, v) -> None:
    """Thick diagonal limb: overlapping boxes along a 3D line (face-connected)."""
    steps = max(abs(p1[0] - p0[0]), abs(p1[1] - p0[1]), abs(p1[2] - p0[2]), 1)
    half_w = max(0, w // 2)
    for i in range(steps + 1):
        t = i / steps
        cx = round(p0[0] + (p1[0] - p0[0]) * t)
        cy = round(p0[1] + (p1[1] - p0[1]) * t)
        cz = round(p0[2] + (p1[2] - p0[2]) * t)
        city.box(cx - half_w, cy - half_w, cz - half_w,
                 cx + half_w, cy + half_w, cz + half_w, v)


def build_unstable_colossus(seed: int = 42, family_name=None,
                            options=None) -> BuildCanvas:
    """THE COLOSSUS OF SPAWN — one single custom massive build.

    A ~260-block armored knight statue in the Unstable Spawn-castle style
    (grey stone, gold sun emblems, point-down golden sword, heater shield,
    red-plumed helm), standing on a three-tier plinth on a cliff island
    with a banner-lined causeway, ruined ring wall, braziers and rubble.
    Footprint defaults to 1000x1000 (`city_size` option); the statue
    scales with it. Grey stone with light weathering (cracked/mossy swaps).
    """
    opts = dict(_DEFAULTS)
    if options:
        opts.update(options)
    size = max(64, int(opts.get("city_size", 1000)))
    k = size / 1000.0
    rng = random.Random(seed * 911 + 137)
    city = _City(size)
    half = city.half

    def B(v, lo=1):
        return max(int(lo), int(round(v * k)))

    def Y(v):
        return max(1, int(round(v * k)))

    def P(x, y, z):
        return (int(round(x * k)) if x >= 0 else -int(round(abs(x) * k)),
                Y(y), int(round(z * k)))

    def cbox(cx, cz, w, d, y0, y1, v):
        city.box(cx - w // 2, y0, cz - d // 2, cx - w // 2 + w - 1, y1,
                 cz - d // 2 + d - 1, v)

    stone = bs("stone_bricks")
    stone_cracked = bs("cracked_stone_bricks")
    stone_mossy = bs("mossy_stone_bricks")
    diorite = bs("polished_diorite")
    deepslate = bs("deepslate_bricks")
    dark_trim = bs("blackstone")
    gold = bs("gold_block")
    red = bs("red_wool")
    gem = bs("redstone_block")
    white_wool = bs("white_wool")
    grip_mat = bs("dark_oak_log")
    noise2 = _noise(rng, size)

    plateau_inset = max(8, int(size * 0.06))
    p_half = half - plateau_inset  # plateau rect half-size
    plaza_half = B(190, 30)
    avenue_half = B(13, 3)

    # --- island: plateau top, stepped cliff skirt, surrounding water -------
    for iz in range(size):
        z = iz + city.lo
        for ix in range(size):
            x = ix + city.lo
            dx_out = max(0, abs(x) - p_half)
            dz_out = max(0, abs(z) - p_half)
            d_out = max(dx_out, dz_out)
            if d_out == 0:
                if abs(x) <= plaza_half and abs(z) <= plaza_half:
                    surf = stone if ((x // B(8, 2)) + (z // B(8, 2))) % 2 == 0 else diorite
                elif abs(x) <= avenue_half and z >= 0:
                    surf = stone
                elif abs(max(abs(x), abs(z)) - plaza_half) <= B(4, 1):
                    surf = deepslate
                else:
                    surf = diorite if noise2[iz][ix] > 0.45 else stone
                    if d_out == 0 and max(abs(x), abs(z)) > p_half - B(10, 2):
                        surf = deepslate
                r = city._tile(x, z)
                r.set(x, 0, z, surf)
                r.set(x, -1, z, deepslate)
            elif d_out <= B(44, 10):
                top = -((d_out // max(2, B(7, 2))) * 3)
                surf = stone_cracked if noise2[iz][ix] < -0.3 else stone
                r = city._tile(x, z)
                r.set(x, top, z, surf)
                # fill 3 below the surface so each terrace overlaps the next
                # lower one (face-connected at small sizes too)
                for yy in range(max(top - 3, -18), top):
                    r.set(x, yy, z, deepslate)
            else:
                r = city._tile(x, z)
                r.set(x, -21, z, bs("sand"))
                r.set(x, -20, z, bs("water"))
                r.set(x, -19, z, bs("water"))

    # --- causeway over the south cliff/water --------------------------------
    for z in range(p_half, half):
        for x in range(-avenue_half, avenue_half + 1):
            city.box(x, -18, z, x, -1, z, deepslate)
            city.set(x, 0, z, stone)
        for x in (-avenue_half, avenue_half):
            if z % 2 == 0:
                city.set(x, 1, z, stone)

    # --- banner poles along the avenue (on the island) -----------------------
    def banner_pole(x, z):
        city.box(x, 1, z, x, Y(16), z, grip_mat)
        city.set(x, Y(16) + 1, z, gold)
        yb, yt = Y(6), Y(15)
        cyy = (yb + yt) // 2
        for yy in range(yb, yt + 1):
            for dz in range(-2, 2 + 1):
                if yy == yb and abs(dz) == 2:
                    continue  # notched banner tail
                d2 = dz * dz + (yy - cyy) * (yy - cyy)
                v = gold if d2 <= 4 or (abs(dz) == 2 and yy == cyy) or (dz == 0 and abs(yy - cyy) == 3) else white_wool
                city.set(x, yy, z + dz, v)

    pole_x = B(20, 5)
    for z in range(B(60, 12), p_half - B(8, 2), B(48, 10)):
        banner_pole(-pole_x, z)
        banner_pole(pole_x, z)

    # --- ruined ring wall + corner bastions -----------------------------------
    wall_r = p_half - B(18, 4)
    perimeter_pts = set()
    for t in range(-wall_r, wall_r + 1):
        perimeter_pts.add((t, -wall_r)); perimeter_pts.add((t, wall_r))
        perimeter_pts.add((-wall_r, t)); perimeter_pts.add((wall_r, t))
    for (x, z) in perimeter_pts:
        if rng.random() < 0.28:
            continue
        h = max(1, B(2 + int(rng.random() * 5), 1))
        v = stone_cracked if rng.random() < 0.3 else stone
        city.box(x, 1, z, x, h, z, v)
    for sx in (-1, 1):
        for sz in (-1, 1):
            _round_tower(city, sx * wall_r, sz * wall_r, B(9, 4), B(12, 5),
                         stone, deepslate, stone_cracked, cap="cone")

    # --- braziers + rubble + dead trees ----------------------------------------
    for sx in (-1, 1):
        for sz in (-1, 1):
            bx, bz = sx * B(150, 26), sz * B(150, 26)
            city.box(bx - 1, 1, bz - 1, bx + 1, Y(4), bz + 1, deepslate)
            city.set(bx, Y(4) + 1, bz, bs("campfire"))
    for _ in range(140):
        x = rng.randint(-p_half + 6, p_half - 6)
        z = rng.randint(-p_half + 6, p_half - 6)
        if abs(x) <= B(138, 20) and abs(z) <= B(138, 20):
            continue  # keep the plinth footprint clear
        v = rng.choice([stone, stone_cracked, diorite, deepslate])
        city.set(x, 1, z, v)
        if rng.random() < 0.5:
            city.set(x + rng.choice([-1, 1]), 1, z, v)
        if rng.random() < 0.3:
            city.set(x, 2, z, v)
    for (tx, tz) in ((B(-350, 40), B(320, 36)), (B(360, 40), B(-330, 36)),
                     (B(-380, 44), B(-300, 34)), (B(330, 38), B(350, 40))):
        if abs(tx) < p_half and abs(tz) < p_half:
            _stair_line(city, (tx, 1, tz), (tx + B(3, 1), Y(7), tz + B(1, 0)), grip_mat)
            _stair_line(city, (tx + B(3, 1), Y(7), tz), (tx + B(7, 2), Y(10), tz + B(3, 1)), grip_mat)
            _stair_line(city, (tx + B(3, 1), Y(7), tz), (tx - B(3, 1), Y(9), tz - B(2, 1)), grip_mat)

    # --- three-tier plinth -------------------------------------------------------
    for half_w, y0, y1 in ((130, 1, 6), (100, 7, 12), (75, 13, 18)):
        hw = B(half_w, 14)
        city.box(-hw, Y(y0), -hw, hw - 1, Y(y1), hw - 1, stone)
        city.box(-hw, Y(y1), -hw, hw - 1, Y(y1), hw - 1, diorite)  # polished cap row
    top_y = Y(18)

    # --- the Knight ---------------------------------------------------------------
    # boots + greaves + knees + thighs
    for s in (-1, 1):
        bx = s * B(17, 4)
        cbox(bx, B(4, 0), B(18, 4), B(34, 8), top_y + 1, Y(26), stone)          # boot
        cbox(bx, B(23, 5), B(14, 4), B(8, 2), top_y + 1, Y(23), stone)          # toe cap
        cbox(bx, 0, B(18, 4), B(34, 8), top_y + 1, top_y + 1, deepslate)        # sole trim
        cbox(bx, 0, B(22, 5), B(26, 6), Y(27), Y(46), stone)                    # greave low
        cbox(bx, 0, B(19, 5), B(23, 6), Y(47), Y(66), stone)                    # greave high
        _ellipsoid(city, bx, Y(72), B(8, 2), B(11, 3), B(6, 2), B(10, 3), diorite)  # knee cop
        cbox(bx, 0, B(24, 6), B(28, 7), Y(77), Y(118), stone)                   # thigh
    # faulds (skirt armor tiers)
    cbox(0, 0, B(76, 16), B(40, 10), Y(119), Y(128), stone)
    cbox(0, 0, B(84, 18), B(44, 11), Y(129), Y(138), stone)
    city.box(-B(42, 9), Y(138), -B(22, 6), B(42, 9) - 1, Y(138), B(22, 6) - 1, deepslate)
    cbox(0, 0, B(80, 17), B(42, 11), Y(139), Y(148), stone)
    # cuirass
    cbox(0, 0, B(72, 15), B(38, 10), Y(149), Y(164), stone)
    cbox(0, 0, B(78, 16), B(42, 11), Y(165), Y(180), stone)
    cbox(0, 0, B(70, 15), B(40, 10), Y(181), Y(196), stone)
    # gold sun emblem on the chest (+z face)
    front_z = -B(40, 10) // 2 + B(40, 10) - 1
    _ring_xy(city, 0, Y(186), front_z + 1, B(9, 3), gold)
    hub_r = B(3, 1)
    for dx in range(-hub_r, hub_r + 1):
        for dy in range(-hub_r, hub_r + 1):
            if dx * dx + dy * dy <= hub_r * hub_r:
                city.set(dx, Y(186) + dy, front_z + 1, gold)
    city.set(0, Y(186), front_z + 1, gem)
    # gorget + helm
    cbox(0, 0, B(38, 9), B(34, 8), Y(197), Y(202), deepslate)
    cbox(0, 0, B(30, 7), B(28, 7), Y(203), Y(206), stone)
    helm_w, helm_d = B(32, 8), B(34, 8)
    cbox(0, 0, helm_w, helm_d, Y(207), Y(240), stone)
    helm_front = -helm_d // 2 + helm_d - 1
    for x in range(-B(10, 2), B(10, 2) + 1):  # visor slit
        for y in range(Y(216), Y(220) + 1):
            city.set(x, y, helm_front, dark_trim)
    city.box(-B(1, 0), Y(210), helm_front, B(1, 0), Y(232), helm_front + 1, stone)  # nose guard
    cbox(0, 0, B(36, 9), B(38, 9), Y(207), Y(210), diorite)  # helm brim
    # red plume (mohawk crest front-to-back, tall front, tapering tail)
    city.box(-B(2, 0), Y(241), -B(16, 4), B(2, 0), Y(252), B(10, 3), red)
    city.box(-B(2, 0), Y(241), -B(22, 5), B(2, 0), Y(246), -B(16, 4), red)
    # pauldrons: three stacked lames per shoulder
    for s in (-1, 1):
        px = s * B(52, 13)
        _ellipsoid(city, px, Y(188), B(4, 1), B(24, 6), B(14, 4), B(24, 6), stone)
        _ellipsoid(city, px, Y(198), B(4, 1), B(20, 5), B(12, 3), B(20, 5), diorite)
        _ellipsoid(city, px, Y(207), B(4, 1), B(15, 4), B(10, 3), B(15, 4), stone)
    # arms: shoulders -> elbows -> hands meeting at the sword hilt
    arm_w = B(17, 4)
    for s in (-1, 1):
        _limb(city, P(s * 52, 188, 6), P(s * 40, 158, 26), arm_w, stone)
        _limb(city, P(s * 40, 158, 26), P(s * 7, 140, 40), B(14, 4), stone)
        hx, hy, hz = P(s * 7, 140, 40)
        gw = B(14, 4)
        city.box(hx - gw // 2, hy - gw // 2, hz - gw // 2,
                 hx - gw // 2 + gw - 1, hy - gw // 2 + gw - 1, hz - gw // 2 + gw - 1, deepslate)
    # the golden sword (point down, held two-handed at the hilt)
    sz = B(40, 4)
    _ellipsoid(city, 0, Y(154), sz, B(4, 1), B(4, 1), B(4, 1), gem)          # pommel gem
    city.box(-B(3, 1), Y(150), sz - B(2, 1), B(3, 1), Y(156), sz + B(2, 1), gold)  # pommel cap
    city.box(-B(3, 1), Y(140), sz - B(2, 1), B(3, 1), Y(149), sz + B(2, 1), grip_mat)  # grip
    city.box(-B(17, 4), Y(139), sz - B(3, 1), B(17, 4), Y(139), sz + B(3, 1), gold)     # crossguard
    for s in (-1, 1):
        _ellipsoid(city, s * B(17, 4), Y(139), sz, B(3, 1), B(3, 1), B(3, 1), gold)
    tip_y = Y(24)
    for y in range(tip_y, Y(139)):
        design_y = y / k if k else y
        halfw = 5 if design_y >= 64 else max(0, int((design_y - 24) // 8))
        hw = B(halfw, 0) if halfw else 0
        zd = B(2, 1) if halfw >= 2 else 0
        city.box(-hw, y, sz - zd, hw, y, sz + zd, gold)
    # heater shield strapped to the left forearm
    sh_cx = -B(44, 10)
    sh_w = B(14, 4)
    sh_z = B(46, 10)
    sh_t = max(1, B(3, 1))
    sh_y0, sh_y1 = Y(118), Y(162)
    for y in range(sh_y0, sh_y1 + 1):
        t = (y - sh_y0) / max(1, sh_y1 - sh_y0)
        hw = sh_w if t > 0.25 else max(1, int(sh_w * (0.3 + 0.7 * t / 0.25)))
        for x in range(sh_cx - hw, sh_cx + hw + 1):
            edge = abs(x - sh_cx) >= hw or y == sh_y1
            v = deepslate if edge else white_wool
            city.box(x, y, sh_z, x, y, sh_z + sh_t - 1, v)
    _ring_xy(city, sh_cx, Y(140), sh_z + sh_t, B(7, 2), gold)
    hub_r = B(2, 1)
    for dx in range(-hub_r, hub_r + 1):
        for dy in range(-hub_r, hub_r + 1):
            if dx * dx + dy * dy <= hub_r * hub_r:
                city.set(sh_cx + dx, Y(140) + dy, sh_z + sh_t, gold)
    _limb(city, P(-28, 152, 33), (sh_cx, Y(150), sh_z - 1), B(6, 2), stone)  # shield strut

    # --- light weathering: cracked stone + moss near the base -------------------
    lim = B(140, 30)
    for region in city.regions.values():
        for (x, y, z), st in list(region.blocks.items()):
            if y < Y(19) or abs(x) > lim or abs(z) > lim:
                continue
            if st.name.endswith("stone_bricks") and not st.name.endswith("cracked_stone_bricks"):
                r = rng.random()
                if r < 0.025:
                    region.blocks[(x, y, z)] = stone_cracked
                elif y < Y(60) and r < 0.055:
                    region.blocks[(x, y, z)] = stone_mossy

    canvas = city.canvas()
    for region in canvas.regions.values():
        solve_blockstates(region)
    return canvas


CAPITAL_PRESETS["unstable_colossus"] = build_unstable_colossus


# ------------------------------------------------------- simulator maps
# Real paste-ready arenas for the unstable_sim_pack datapack, modeled on the
# reference maps: the Final Law Battle / Law Simulator battlefield and the
# Orbital Defense (Far Lands orbital array) facility. Both fit the
# datapack's 101x31x101 clone boxes when pasted with their min corner at
# y=54 (floor surface lands at y=60).

def _map_base(r: Region, floor: str, floor2: str, trim: str) -> None:
    """End-island style base: flat top at y=6, stepped underside to y=0."""
    for layer, inset in ((6, 0), (5, 2), (4, 6), (3, 12), (2, 20), (1, 28), (0, 36)):
        mat = floor if layer == 6 else ("end_stone" if layer >= 3 else trim)
        for x in range(inset, 100 - inset):
            for z in range(inset, 100 - inset):
                if layer == 6:
                    edge = x < 2 or x > 97 or z < 2 or z > 97
                    r.set(x, layer, z, trim if edge else (floor if (x + z) % 2 == 0 else floor2))
                else:
                    r.set(x, layer, z, mat)


def _banner(r: Region, x: int, y: int, z: int) -> None:
    """White LAW banner with a gold sun disc, hanging on a wall face at z."""
    for dx in range(-1, 2):
        for dy in range(0, 5):
            r.set(x + dx, y + dy, z, "white_wool")
    for dx, dy in ((0, 4), (-1, 3), (0, 3), (1, 3), (0, 2)):
        r.set(x + dx, y + dy, z, "gold_block")


def build_law_simulator_map(seed: int = 42, family_name=None, options=None) -> BuildCanvas:
    """Final Law Battle arena: night plaza, LAW fortress, statue, kill tower, sign-wall lobby."""
    rng = random.Random(seed)
    canvas = BuildCanvas()
    r = canvas.region("law_simulator")
    _map_base(r, "polished_diorite", "diorite", "stone_bricks")

    # Plaza paths and centre medallion.
    for x in range(3, 97):
        for z in range(48, 53):
            r.set(x, 6, z, "stone_bricks")
    for z in range(3, 97):
        for x in range(48, 53):
            r.set(x, 6, z, "stone_bricks")
    for dx in range(-3, 4):
        for dz in range(-3, 4):
            if abs(dx) == 3 or abs(dz) == 3:
                r.set(50 + dx, 6, 50 + dz, "chiseled_stone_bricks")
    for dx, dz in ((0, 0), (1, 0), (-1, 0), (0, 1), (0, -1)):
        r.set(50 + dx, 6, 50 + dz, "gold_block")

    # Perimeter wall with corner posts and a south entrance gap.
    for x in range(2, 98):
        for z in (2, 97):
            if z == 2 and 47 <= x <= 52:
                continue
            r.fill_box(x, 7, z, x, 8, z, "stone_bricks")
    for z in range(2, 98):
        for x in (2, 97):
            r.fill_box(x, 7, z, x, 8, z, "stone_bricks")
    for cx, cz in ((2, 2), (2, 97), (97, 2), (97, 97), (50, 97)):
        r.fill_box(cx, 7, cz, cx, 10, cz, "deepslate_tiles")
        r.set(cx, 11, cz, "lantern")

    # North fortress: curtain wall, battlements, four roofed towers, gatehouse.
    r.fill_box(8, 7, 96, 91, 20, 99, "stone_bricks")
    r.fill_box(8, 21, 96, 91, 21, 99, "deepslate_tiles")
    for x in range(8, 92, 2):
        r.set(x, 22, 96, "stone_bricks")
        r.set(x, 22, 99, "stone_bricks")
    for tx in (12, 40, 60, 88):
        r.fill_box(tx - 4, 7, 94, tx + 4, 24, 99, "stone_bricks")
        r.fill_box(tx - 5, 25, 93, tx + 5, 25, 99, "deepslate_tiles")
        for dy, half in ((26, 4), (27, 3), (28, 2), (29, 1)):
            r.fill_box(tx - half, dy, 96 - half, tx + half, dy, 96 + half, "deepslate_tiles")
        r.set(tx, 30, 96, "gold_block")
        for wx in (tx - 2, tx + 2):
            r.set(wx, 18, 93, "glowstone")
    # Gatehouse arch through the centre tower, gold sun panel above it.
    r.fill_box(47, 7, 94, 51, 12, 99, None)
    for bx in (47, 49, 51):
        r.fill_box(bx, 7, 97, bx, 11, 97, "iron_bars")
    for dx in range(-3, 4):
        for dy in range(15, 20):
            r.set(49 + dx, dy, 95, "white_wool")
    for dx, dy in ((0, 19), (-1, 18), (0, 18), (1, 18), (0, 17)):
        r.set(49 + dx, dy, 95, "gold_block")
    # Hanging LAW banners along the curtain face.
    for bx in (20, 30, 70, 80):
        _banner(r, bx, 13, 95)

    # Giant knight statue on the plaza before the gate (mini Colossus).
    sx, sz = 50, 82
    r.fill_box(sx - 4, 7, sz - 4, sx + 4, 9, sz + 4, "stone_bricks")
    r.fill_box(sx - 4, 10, sz - 4, sx + 4, 10, sz + 4, "polished_diorite")
    for lx in (sx - 2, sx + 2):
        r.fill_box(lx - 1, 11, sz - 1, lx + 1, 13, sz + 1, "polished_diorite")
        r.fill_box(lx - 1, 14, sz - 1, lx + 1, 15, sz + 1, "stone_bricks")
    r.fill_box(sx - 3, 16, sz - 2, sx + 3, 20, sz + 2, "stone_bricks")
    r.set(sx, 18, sz + 3, "gold_block")
    r.fill_box(sx - 4, 20, sz - 2, sx - 4, 21, sz + 2, "polished_diorite")
    r.fill_box(sx + 4, 20, sz - 2, sx + 4, 21, sz + 2, "polished_diorite")
    r.fill_box(sx - 2, 21, sz - 2, sx + 2, 23, sz + 2, "stone_bricks")
    r.set(sx, 22, sz + 3, "blackstone")
    r.fill_box(sx - 1, 24, sz - 1, sx + 1, 24, sz + 1, "polished_diorite")
    r.fill_box(sx, 25, sz - 1, sx, 27, sz - 1, "red_wool")
    r.fill_box(sx - 1, 11, sz + 3, sx + 1, 11, sz + 3, "gold_block")
    for yy in range(12, 17):
        r.set(sx, yy, sz + 3, "gold_block")

    # East kill-counter tower: banded rows up a tall shaft.
    r.fill_box(90, 7, 42, 96, 27, 58, "stone_bricks")
    for yy in range(8, 27):
        band = "white_wool" if yy % 4 else "glowstone"
        r.fill_box(89, yy, 44, 89, yy, 56, band)
    r.fill_box(89, 28, 41, 97, 28, 59, "deepslate_tiles")
    r.set(93, 29, 50, "gold_block")
    r.set(93, 30, 50, "glowstone")

    # Lamp posts at the plaza corners.
    for px, pz in ((20, 20), (79, 20), (20, 79), (79, 79), (50, 20)):
        r.fill_box(px, 7, pz, px, 9, pz, "spruce_fence")
        r.set(px, 10, pz, "lantern")

    # South sign-wall lobby: stone brick wall, sign rows, note-block buttons.
    r.fill_box(20, 7, 2, 79, 16, 4, "stone_bricks")
    r.fill_box(20, 17, 2, 79, 17, 4, "deepslate_tiles")
    r.fill_box(47, 7, 2, 52, 11, 4, None)
    for x in range(24, 76, 3):
        if not (47 <= x <= 52):
            r.set(x, 8, 5, "note_block")
    for x in range(25, 76, 4):
        if not (47 <= x <= 52):
            r.set(x, 11, 5, bs("oak_wall_sign", facing="north"))
    for x in range(27, 76, 6):
        r.set(x, 14, 5, bs("oak_wall_sign", facing="north"))
    r.fill_box(20, 7, 6, 79, 7, 10, "polished_diorite")

    # Rubble, obsidian spikes and chorus accents.
    for _ in range(46):
        x, z = rng.randint(4, 95), rng.randint(4, 90)
        if 44 <= x <= 56 and 44 <= z <= 56:
            continue
        r.set(x, 7, z, rng.choice(("cobblestone", "deepslate", "cracked_deepslate_tiles")))
        if rng.random() < 0.3:
            r.set(x, 8, z, "cobblestone")
    for px, pz, ph in ((8, 30, 4), (91, 30, 3), (8, 66, 3), (91, 66, 5)):
        r.fill_box(px, 7, pz, px, 6 + ph, pz, "obsidian")
        r.set(px, 7 + ph, pz, "chorus_flower")

    solve_blockstates(r)
    return canvas


def build_orbital_defense_map(seed: int = 42, family_name=None, options=None) -> BuildCanvas:
    """Far Lands orbital array: cannon towers, copper-bulb pillars, redstone beams, core pylon."""
    rng = random.Random(seed)
    canvas = BuildCanvas()
    r = canvas.region("orbital_defense")
    # Grass-and-dirt facility floor over a trimmed island base.
    _map_base(r, "grass_block", "coarse_dirt", "smooth_quartz")
    for _ in range(260):
        x, z = rng.randint(3, 96), rng.randint(3, 96)
        if rng.random() < 0.5:
            r.set(x, 6, z, "dirt")
    # South quartz command deck.
    r.fill_box(24, 6, 2, 75, 6, 24, "smooth_quartz")
    r.fill_box(24, 7, 2, 75, 7, 3, "smooth_quartz_slab")

    # Enclosing grey concrete facility walls with a window slit.
    for x in range(1, 99):
        for z in (1, 98):
            r.fill_box(x, 7, z, x, 13, z, "grey_concrete")
            if x % 6 == 0:
                r.set(x, 11, z, "glass")
    for z in range(1, 99):
        for x in (1, 98):
            r.fill_box(x, 7, z, x, 13, z, "grey_concrete")
            if z % 6 == 0:
                r.set(x, 11, z, "glass")
    r.fill_box(1, 14, 1, 98, 14, 1, "polished_diorite")
    r.fill_box(1, 14, 98, 98, 14, 98, "polished_diorite")
    r.fill_box(1, 14, 1, 1, 14, 98, "polished_diorite")
    r.fill_box(98, 14, 1, 98, 14, 98, "polished_diorite")

    # Three orbital cannon towers along the north wall, redstone beams behind each.
    for tx in (18, 50, 82):
        r.fill_box(tx - 4, 7, 84, tx + 4, 18, 92, "smooth_quartz")
        r.fill_box(tx - 5, 19, 83, tx + 5, 19, 93, "quartz_bricks")
        r.fill_box(tx - 2, 20, 86, tx + 2, 22, 90, "obsidian")
        r.set(tx, 21, 85, "redstone_block")
        r.set(tx, 21, 91, "redstone_block")
        for cx, cz in ((tx - 5, 83), (tx + 5, 83), (tx - 5, 93), (tx + 5, 93)):
            r.fill_box(cx, 7, cz, cx, 20, cz, "oxidized_copper_bulb")
            r.set(cx, 21, cz, "glowstone")
        for px in (tx - 7, tx + 7):
            r.fill_box(px, 7, 86, px, 12, 86, "piston")
            r.set(px, 13, 86, "target")
        r.fill_box(tx, 7, 97, tx, 29, 97, "redstone_block")
        r.set(tx, 30, 97, "glowstone")

    # Oxidized copper bulb pillar forest (the cannon-array texture from the references).
    placed = 0
    tries = 0
    while placed < 26 and tries < 400:
        tries += 1
        x, z = rng.randint(4, 95), rng.randint(28, 76)
        if abs(x - 50) < 9 and abs(z - 50) < 9:
            continue
        h = rng.randint(3, 11)
        r.fill_box(x, 7, z, x, 6 + h, z, "oxidized_copper_bulb")
        if rng.random() < 0.5:
            r.set(x, 7 + h, z, "glowstone")
        placed += 1

    # Central orbital core pylon on a quartz dais.
    for dx in range(-7, 8):
        for dz in range(-7, 8):
            if dx * dx + dz * dz <= 49:
                r.set(50 + dx, 7, 50 + dz, "smooth_quartz_slab")
    r.fill_box(49, 7, 49, 51, 19, 51, "obsidian")
    r.fill_box(48, 13, 48, 52, 14, 52, "deepslate_tiles")
    r.fill_box(49, 15, 49, 51, 16, 51, "redstone_block")
    for cx, cz in ((48, 48), (52, 48), (48, 52), (52, 52)):
        r.fill_box(cx, 7, cz, cx, 17, cz, "oxidized_copper_bulb")
    r.set(50, 20, 50, "glowstone")
    r.set(50, 21, 50, "beacon")

    # Corner redstone beam columns with glowstone caps.
    for cx, cz in ((5, 5), (94, 5), (5, 94), (94, 94)):
        r.fill_box(cx, 7, cz, cx, 28, cz, "oxidized_copper_bulb")
        r.set(cx, 29, cz, "redstone_block")
        r.set(cx, 30, cz, "glowstone")

    # West machine shelves: plank levels stacked with pistons, targets and bulbs.
    for lvl, yy in enumerate((9, 13, 17)):
        r.fill_box(3, yy, 32, 9, yy, 68, "oak_planks")
        for z in range(34, 69, 4):
            r.set(5, yy + 1, z, "piston")
            r.set(7, yy + 1, z, "oxidized_copper_bulb")
            if lvl == 1:
                r.set(6, yy + 1, z, "target")

    # South control room on the quartz deck.
    r.fill_box(36, 7, 8, 63, 13, 8, "smooth_quartz")
    r.fill_box(36, 7, 14, 63, 13, 14, "smooth_quartz")
    r.fill_box(36, 7, 8, 36, 13, 14, "smooth_quartz")
    r.fill_box(63, 7, 8, 63, 13, 14, "smooth_quartz")
    r.fill_box(35, 14, 7, 64, 14, 15, "quartz_bricks")
    for x in range(40, 60, 3):
        r.set(x, 11, 14, "glass")
    r.fill_box(47, 7, 12, 52, 7, 14, None)
    r.fill_box(44, 7, 11, 55, 7, 11, "target")
    r.set(49, 8, 11, "redstone_block")

    # Amethyst flecks and impact craters across the grass.
    for _ in range(30):
        x, z = rng.randint(3, 96), rng.randint(3, 96)
        if 24 <= x <= 75 and z >= 2 and z <= 24:
            continue
        r.set(x, 7, z, rng.choice(("amethyst_block", "budding_amethyst")))
        if rng.random() < 0.4:
            r.set(x, 8, z, bs("small_amethyst_bud", facing="up"))
    for cx, cz in ((30, 40), (70, 62), (58, 30)):
        for dx in range(-2, 3):
            for dz in range(-2, 3):
                if abs(dx) + abs(dz) <= 2:
                    r.set(cx + dx, 6, cz + dz, "coarse_dirt")
        r.set(cx, 6, cz, "deepslate")
        r.set(cx, 7, cz, "obsidian")

    solve_blockstates(r)
    return canvas


CAPITAL_PRESETS["law_simulator"] = build_law_simulator_map
CAPITAL_PRESETS["orbital_defense"] = build_orbital_defense_map
