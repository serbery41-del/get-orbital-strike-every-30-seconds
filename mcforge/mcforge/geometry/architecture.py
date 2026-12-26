"""Parametric architecture helpers.

Every helper takes a Region, a MaterialFamily, a base offset and a 90-degree
rotation (0..3, clockwise from above), and builds in local space where
+X is "along the wall" and +Z is "out of the wall face". Directional
properties (stair facing, log axis) are rotated to match.
"""

from __future__ import annotations

import math
import random
from typing import List, Optional, Tuple

from ..core.blockstates import DIRS
from ..core.grid import BS, Region, bs
from ..core.palette import MaterialFamily
from .primitives import rot_facing, rot_offset

Pos = Tuple[int, int, int]
BBox = Tuple[Pos, Pos]


def _w(region: Region, ox: int, oy: int, oz: int, rot: int, dx: int, dy: int, dz: int) -> Pos:
    rx, rz = rot_offset(dx, dz, rot)
    return (ox + rx, oy + dy, oz + rz)


def _bbox(points: List[Pos]) -> Optional[BBox]:
    if not points:
        return None
    xs = [p[0] for p in points]
    ys = [p[1] for p in points]
    zs = [p[2] for p in points]
    return ((min(xs), min(ys), min(zs)), (max(xs), max(ys), max(zs)))


# --------------------------------------------------------------------- arch
def build_arch(region: Region, family: MaterialFamily, x: int, y: int, z: int,
               width: int, height: int, rot: int = 0, depth: int = 1,
               pointed: bool = False, opening_w: Optional[int] = None) -> Optional[BBox]:
    """A wall panel (width x height x depth) with a semicircular (or pointed
    gothic) arched opening, recessed trim around the opening and a keystone."""
    ow = opening_w if opening_w is not None else max(1, width - 2)
    if ow % 2 == 0:
        ow += 1
    cx = (width - 1) / 2.0
    r = ow / 2.0
    apex_y = float(height - 1)
    spring_y = apex_y - r

    def is_opening(dx: int, dy: int) -> bool:
        dist = abs(dx - cx)
        if dist >= r:
            return False
        top = spring_y + math.sqrt(max(0.0, r * r - dist * dist))
        if pointed:
            top += 0.6 * (1.0 - dist / r)
        return dy <= top

    placed: List[Pos] = []
    for dx in range(width):
        for dy in range(height):
            if is_opening(dx, dy):
                continue
            # Trim if any neighbour (in the panel plane) is opening.
            near_opening = any(
                is_opening(dx + ox, dy + oy)
                for ox, oy in ((1, 0), (-1, 0), (0, 1), (0, -1))
                if 0 <= dx + ox < width and 0 <= dy + oy < height
            )
            keystone = dy == height - 1 and abs(dx - cx) < 0.6
            mat = family.trim if (near_opening or keystone) else family.base
            for dz in range(depth):
                p = _w(region, x, y, z, rot, dx, dy, dz)
                region.set(*p, mat)
                placed.append(p)
    return _bbox(placed)


# --------------------------------------------------------------- crenellations
def build_crenellations(region: Region, family: MaterialFamily, x: int, y: int, z: int,
                        length: int, rot: int = 0, cap_slab: bool = True) -> Optional[BBox]:
    """Battlements along local +X starting at y: merlon block + slab cap, alternating."""
    placed: List[Pos] = []
    for i in range(length):
        if i % 2 == 1:
            continue  # embrasure
        p = _w(region, x, y, z, rot, i, 0, 0)
        region.set(*p, family.base)
        placed.append(p)
        if cap_slab:
            p2 = _w(region, x, y, z, rot, i, 1, 0)
            region.set(*p2, bs(family.slab, type="bottom"))
            placed.append(p2)
    return _bbox(placed)


# -------------------------------------------------------------- spiral stair
def _ring_path(radius: int) -> List[Tuple[int, int]]:
    """Square ring cells (Chebyshev radius) walked counter-clockwise from east."""
    r = radius
    path: List[Tuple[int, int]] = []
    # north along x=+r (z from 0 down to -r), then west, south, east, and back north.
    for z in range(0, -r - 1, -1):
        path.append((r, z))
    for x in range(r - 1, -r - 1, -1):
        path.append((x, -r))
    for z in range(-r + 1, r + 1):
        path.append((-r, z))
    for x in range(-r + 1, r + 1):
        path.append((x, r))
    for z in range(r - 1, 0, -1):
        path.append((r, z))
    return path


def build_spiral_stair(region: Region, family: MaterialFamily, cx: int, cy: int, cz: int,
                       radius: int = 2, height: int = 8) -> Tuple[int, List[Pos]]:
    """Stairs spiralling up around a central pillar. Returns (top_y, stair positions).

    One quarter-turn of ascent per side of the square ring; headroom is
    guaranteed because nothing is ever placed above a tread.
    """
    positions: List[Pos] = []
    for y in range(cy - 1, cy + height + 1):
        region.set(cx, y, cz, bs(family.pillar, axis="y"))
    ring = _ring_path(radius)
    steps_per_level = max(1, len(ring) // 4)
    for i, (dx, dz) in enumerate(ring):
        # repeat the climb until the requested height is reached
        pass
    levels = height
    total_steps = levels * steps_per_level
    for i in range(total_steps):
        dx, dz = ring[i % len(ring)]
        ndx, ndz = ring[(i + 1) % len(ring)]
        travel = (ndx - dx, ndz - dz)
        facing = next(name for name, v in DIRS.items() if v == travel)
        y = cy + i // steps_per_level
        p = (cx + dx, y, cz + dz)
        region.set(*p, bs(family.stair, facing=facing, half="bottom", shape="straight"))
        positions.append(p)
        # Bracket block one cell inward at tread level, tying each run of
        # treads back to the central pillar (no floating stair clusters).
        if radius > 1:
            ix = (1 if dx > 0 else -1 if dx < 0 else 0)
            iz = (1 if dz > 0 else -1 if dz < 0 else 0)
            support = (cx + ix, y, cz + iz)
            if region.get(*support) is None:
                region.set(*support, bs(family.pillar, axis="y"))
    top_y = cy + levels
    region.set(cx, top_y + 1, cz, bs(family.pillar, axis="y"))
    return top_y, positions


# ------------------------------------------------------------------ buttress
def build_buttress(region: Region, family: MaterialFamily, x: int, y: int, z: int,
                   height: int, rot: int = 0, width: int = 3, depth: int = 2) -> Optional[BBox]:
    """Stepped exterior buttress against a wall face at local z=0, sloping
    back (toward the wall) as it rises, capped with an outward stair."""
    placed: List[Pos] = []
    half_w = width // 2
    for level in range(height):
        inset = level // 2
        for dx in range(-half_w, width - half_w):
            for dz in range(depth):
                p = _w(region, x, y, z, rot, dx, level, inset + dz)
                region.set(*p, family.base)
                placed.append(p)
    top_inset = (height - 1) // 2
    cap_facing = rot_facing("south", rot)
    for dx in range(-half_w, width - half_w):
        p = _w(region, x, y, z, rot, dx, height, top_inset + depth - 1)
        region.set(*p, bs(family.stair, facing=cap_facing, half="bottom", shape="straight"))
        placed.append(p)
    return _bbox(placed)


# ---------------------------------------------------------------- gable roof
def build_gable_roof(region: Region, family: MaterialFamily, x: int, y: int, z: int,
                     length: int, width: int, height: int, rot: int = 0,
                     overhang: int = 1) -> Optional[BBox]:
    """Stepped gable roof: eave stairs facing outward, full-block slopes,
    ridge pillar beam, and stepped gable-end triangles in family.base."""
    placed: List[Pos] = []
    total_z = width + 2 * overhang
    ridge_axis = "x" if rot % 2 == 0 else "z"

    def put(dx: int, dy: int, dz: int, mat) -> None:
        p = _w(region, x, y, z, rot, dx, dy, dz - overhang)
        region.set(*p, mat)
        placed.append(p)

    for level in range(height):
        left = level
        right = total_z - 1 - level
        if left > right:
            break
        for xi in range(length):
            if left == right:
                put(xi, level, left, bs(family.pillar, axis=ridge_axis))
            else:
                if level == 0:
                    put(xi, level, left, bs(family.stair, facing=rot_facing("north", rot), half="bottom", shape="straight"))
                    put(xi, level, right, bs(family.stair, facing=rot_facing("south", rot), half="bottom", shape="straight"))
                else:
                    put(xi, level, left, family.roof)
                    put(xi, level, right, family.roof)
        # gable infill triangles at both ends
        for gx in (0, length - 1):
            for gz in range(left, right + 1):
                if left == right and gz == left:
                    continue  # ridge already there
                put(gx, level, gz, family.accent)
    return _bbox(placed)


# -------------------------------------------------------------------- turret
def build_turret(region: Region, family: MaterialFamily, cx: int, base_y: int, cz: int,
                 radius: int, height: int, seed: int = 0, ruined: bool = False,
                 door: bool = False) -> int:
    """Hollow round tower: ring walls, corbel flare + trim near the top,
    arrow slits with iron bars, optional south door and ruined jagged top."""
    rng = random.Random(seed)
    top = base_y + height - 1
    ring_cells: List[Tuple[int, int]] = []
    r2 = radius * radius
    inner2 = (radius - 1) * (radius - 1)
    for dx in range(-radius, radius + 1):
        for dz in range(-radius, radius + 1):
            d2 = dx * dx + dz * dz
            if inner2 < d2 <= r2:
                ring_cells.append((dx, dz))
    ring_set = set(ring_cells)

    def jagged(x: int, z: int, y: int) -> bool:
        """Whether a wall block at this height survives ruin erosion."""
        if not ruined:
            return True
        frac = (y - base_y) / max(1, height)
        if frac < 0.72:
            return True
        h = ((x * 73856093) ^ (z * 19349663) ^ (y * 83492791) ^ (seed * 2654435761)) & 0xFFFF
        return (h / 65535.0) > (frac - 0.72) * 2.2

    for (dx, dz) in ring_cells:
        for y in range(base_y, top + 1):
            if not jagged(cx + dx, cz + dz, y):
                continue
            mat = family.trim if y >= top - 1 else family.base
            region.set(cx + dx, y, cz + dz, mat)
    # corbel flare one row below the top
    corbel_y = top - 2
    for (dx, dz) in ring_cells:
        if not jagged(cx + dx, cz + dz, corbel_y + 1):
            continue
        ox = dx + (1 if dx > 0 else -1 if dx < 0 else 0)
        oz = dz + (1 if dz > 0 else -1 if dz < 0 else 0)
        if (ox, oz) not in ring_set:
            region.set(cx + ox, corbel_y, cz + oz, family.trim)
    # arrow slits at 45-degree compass points, two levels
    for level_frac in (0.45, 0.68):
        sy = base_y + int(height * level_frac)
        for ang in (45, 135, 225, 315):
            rad = math.radians(ang)
            dx = round(math.cos(rad) * radius)
            dz = round(math.sin(rad) * radius)
            if (dx, dz) not in ring_set:
                continue
            for yy in (sy, sy + 1):
                region.set(cx + dx, yy, cz + dz, bs("iron_bars"))
    # merlons on the top ring (alternating, seeded when ruined)
    ordered = sorted(ring_cells, key=lambda c: math.atan2(c[1], c[0]))
    for i, (dx, dz) in enumerate(ordered):
        if i % 2 == 1:
            continue
        if ruined and rng.random() < 0.35:
            continue
        if not jagged(cx + dx, cz + dz, top):
            continue
        region.set(cx + dx, top + 1, cz + dz, family.base)
    if door:
        for dx in (-1, 0, 1):
            if (dx, radius) in ring_set:
                for y in range(base_y, base_y + 3):
                    region.remove(cx + dx, y, cz + radius)
    return top


# -------------------------------------------------------------- window frame
def build_window_frame(region: Region, family: MaterialFamily, x: int, y: int, z: int,
                       w: int = 3, h: int = 4, rot: int = 0, bars: bool = True) -> Optional[BBox]:
    """Recessed window in the local z=0 plane facing local +Z: trim border,
    slab sill and lintel, iron bars (or glass) inside."""
    placed: List[Pos] = []
    for dx in range(w):
        for dy in range(h):
            border = dx in (0, w - 1) or dy in (0, h - 1)
            if dy == 0:
                mat = bs(family.slab, type="bottom")
            elif border:
                mat = family.trim
            else:
                mat = bs("iron_bars") if bars else family.glass
            p = _w(region, x, y, z, rot, dx, dy, 0)
            region.set(*p, mat)
            placed.append(p)
    return _bbox(placed)
