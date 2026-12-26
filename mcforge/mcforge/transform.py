"""Rotate/mirror a built canvas (schematic editing operations).

Coordinates are transformed around the build's bounding box and then
re-normalised so the minimum corner matches the original minimum
corner. Facing/axis properties are remapped to match, and the result
is re-solved so stair corners, fence connections etc. settle back to
valid blockstates.
"""

from __future__ import annotations

from typing import Dict, Optional, Tuple

from .core.blockstates import solve_blockstates
from .core.grid import BS, BuildCanvas, Region, bs
from .place import canvas_blocks

Pos = Tuple[int, int, int]

_CYCLE = ("north", "east", "south", "west")


def _remap_props(props: Dict[str, str], rotate: int, mirror: Optional[str]) -> Dict[str, str]:
    out = dict(props)
    facing = out.get("facing")
    if facing in _CYCLE:
        idx = _CYCLE.index(facing)
        idx = (idx + rotate // 90) % 4
        if mirror == "x":
            idx = (-idx) % 4
        elif mirror == "z":
            idx = (2 - idx) % 4
        out["facing"] = _CYCLE[idx]
    axis = out.get("axis")
    if axis in ("x", "z"):
        swap = (rotate // 90) % 2 == 1
        if swap:
            out["axis"] = "z" if axis == "x" else "x"
    return out


def transform_canvas(canvas, *, rotate: int = 90,
                     mirror: Optional[str] = None) -> BuildCanvas:
    """Return a new single-region canvas: `rotate` degrees clockwise
    (from above, one of 0/90/180/270) and/or mirror across "x"/"z"."""
    if rotate not in (0, 90, 180, 270):
        raise ValueError("rotate must be one of 0/90/180/270")
    if mirror not in (None, "x", "z"):
        raise ValueError("mirror must be None, 'x' or 'z'")
    blocks = canvas_blocks(canvas)
    if not blocks:
        raise ValueError("nothing to transform (empty build)")
    xs = [p[0] for p in blocks]; ys = [p[1] for p in blocks]; zs = [p[2] for p in blocks]
    x0, z0 = min(xs), min(zs)
    steps = rotate // 90

    def xf(x: int, z: int) -> Tuple[int, int]:
        x -= x0
        z -= z0
        for _ in range(steps):  # clockwise from above: (x,z) -> (z,-x)
            x, z = z, -x
        if mirror == "x":
            x = -x
        elif mirror == "z":
            z = -z
        return x, z

    moved: Dict[Pos, BS] = {}
    for (x, y, z), state in blocks.items():
        nx, nz = xf(x, z)
        props = _remap_props(dict(state.props), rotate, mirror)
        moved[(nx, y, nz)] = bs(state.name, **props) if props else state
    # renormalise min corner back to the original (x0, min_y, z0)
    mx = min(p[0] for p in moved); mz = min(p[2] for p in moved)
    region = Region("transformed")
    for (x, y, z), state in moved.items():
        region.set(x - mx + x0, y, z - mz + z0, state)
    solve_blockstates(region)
    out = BuildCanvas()
    out.add(region)
    return out
