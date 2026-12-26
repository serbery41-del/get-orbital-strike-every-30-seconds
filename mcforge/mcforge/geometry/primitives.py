"""Voxel primitives: boxes, cylinders, spheres, domes, cones and 3D lines.

All functions accept a Region and a material (BS or str). Coordinates not
given a rotation are world-axis aligned; architecture helpers layer
90-degree rotations on top via rot_offset/rot_facing.
"""

from __future__ import annotations

import math
from typing import Tuple

from ..core.grid import Region


def rot_offset(dx: int, dz: int, rot: int) -> Tuple[int, int]:
    """Rotate a horizontal offset by rot*90 degrees clockwise (from above)."""
    rot %= 4
    if rot == 0:
        return dx, dz
    if rot == 1:
        return -dz, dx
    if rot == 2:
        return -dx, -dz
    return dz, -dx


_ROTATE_FACING = {
    0: {"north": "north", "east": "east", "south": "south", "west": "west"},
    1: {"north": "east", "east": "south", "south": "west", "west": "north"},
    2: {"north": "south", "east": "west", "south": "north", "west": "east"},
    3: {"north": "west", "east": "north", "south": "east", "west": "south"},
}


def rot_facing(facing: str, rot: int) -> str:
    return _ROTATE_FACING[rot % 4][facing]


def box(region: Region, x: int, y: int, z: int, sx: int, sy: int, sz: int, mat) -> int:
    """Fill an sx*sy*sz box starting at (x, y, z). Returns blocks placed."""
    return region.fill_box(x, y, z, x + sx - 1, y + sy - 1, z + sz - 1, mat)


def hollow_box(region: Region, x: int, y: int, z: int, sx: int, sy: int, sz: int, mat) -> int:
    """Fill only the shell of a box (floor, lid and four walls)."""
    n = 0
    for dx in range(sx):
        for dy in range(sy):
            for dz in range(sz):
                if dx in (0, sx - 1) or dy in (0, sy - 1) or dz in (0, sz - 1):
                    region.set(x + dx, y + dy, z + dz, mat)
                    n += 1
    return n


def cylinder(region: Region, cx: int, cz: int, y0: int, y1: int, r: int, mat,
             hollow: bool = False) -> int:
    """Vertical cylinder/disc between y0..y1 inclusive. Hollow keeps only the ring."""
    n = 0
    r2 = r * r
    inner2 = (r - 1) * (r - 1) if hollow else -1
    for dx in range(-r, r + 1):
        for dz in range(-r, r + 1):
            d2 = dx * dx + dz * dz
            if d2 > r2:
                continue
            if hollow and d2 <= inner2:
                continue
            for y in range(y0, y1 + 1):
                region.set(cx + dx, y, cz + dz, mat)
                n += 1
    return n


def sphere(region: Region, cx: int, cy: int, cz: int, rx: int, ry: int, rz: int, mat,
           hollow: bool = False) -> int:
    n = 0
    for dx in range(-rx, rx + 1):
        for dy in range(-ry, ry + 1):
            for dz in range(-rz, rz + 1):
                q = (dx / max(rx, 1)) ** 2 + (dy / max(ry, 1)) ** 2 + (dz / max(rz, 1)) ** 2
                if q > 1.0:
                    continue
                if hollow and q <= 0.45:
                    continue
                region.set(cx + dx, cy + dy, cz + dz, mat)
                n += 1
    return n


def dome(region: Region, cx: int, cy: int, cz: int, r: int, mat, hollow: bool = True) -> int:
    """Hemisphere sitting on cy (flat disc at cy, apex at cy+r)."""
    n = 0
    for dy in range(0, r + 1):
        rr = math.sqrt(max(0.0, r * r - dy * dy))
        ri = int(rr)
        for dx in range(-ri, ri + 1):
            for dz in range(-ri, ri + 1):
                d2 = dx * dx + dz * dz
                if d2 > rr * rr:
                    continue
                if hollow and d2 <= (rr - 1.2) ** 2:
                    continue
                region.set(cx + dx, cy + dy, cz + dz, mat)
                n += 1
    return n


def cone(region: Region, cx: int, cy: int, cz: int, r: int, h: int, mat,
         hollow: bool = False) -> int:
    """Cone rising h blocks from a base disc of radius r at cy."""
    n = 0
    for dy in range(0, h + 1):
        frac = 1.0 - dy / max(h, 1)
        rr = r * frac
        ri = int(math.ceil(rr))
        for dx in range(-ri, ri + 1):
            for dz in range(-ri, ri + 1):
                d2 = dx * dx + dz * dz
                if d2 > rr * rr + 0.5:
                    continue
                if hollow and d2 <= (rr - 1.2) ** 2:
                    continue
                region.set(cx + dx, cy + dy, cz + dz, mat)
                n += 1
    return n


def line_3d(region: Region, p0: Tuple[int, int, int], p1: Tuple[int, int, int], mat) -> int:
    """Bresenham line between two points. Returns blocks placed."""
    x0, y0, z0 = p0
    x1, y1, z1 = p1
    dx, dy, dz = abs(x1 - x0), abs(y1 - y0), abs(z1 - z0)
    sx = 1 if x1 >= x0 else -1
    sy = 1 if y1 >= y0 else -1
    sz = 1 if z1 >= z0 else -1
    err = dx - dy - dz
    x, y, z = x0, y0, z0
    n = 0
    while True:
        region.set(x, y, z, mat)
        n += 1
        if (x, y, z) == (x1, y1, z1):
            break
        e2 = 2 * err
        if e2 > -dz:
            err -= dy
            x += sx
        if e2 > -dx:
            err -= dx
            z += sz
        if e2 < dx:
            err += dy
            y += sy
    return n
