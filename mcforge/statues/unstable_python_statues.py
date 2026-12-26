"""unstable_python_statues — the statue pair built the plain-Python way.

Hand-written loops and boxes only: no weathering/ruin/foliage/lighting
passes, no foundation drop, no blockstate solving. (Uses mcforge's core
Region + exporters so the outputs are comparable; the building itself is
raw.) Run directly to regenerate the artifacts in statues/artifacts/.
"""

from __future__ import annotations

import random
from pathlib import Path

from mcforge.core.grid import BuildCanvas, Region, bs
from mcforge.io.litematic_io import export_litematic
from mcforge.io.schem_io import export_schem
from mcforge.render.preview import render_contact_sheet


def box(r, x0, y0, z0, x1, y1, z1, mat):
    for x in range(min(x0, x1), max(x0, x1) + 1):
        for y in range(min(y0, y1), max(y0, y1) + 1):
            for z in range(min(z0, z1), max(z0, z1) + 1):
                r.set(x, y, z, mat)


def disc(r, rad, y, mat):
    for x in range(-rad, rad + 1):
        for z in range(-rad, rad + 1):
            if x * x + z * z <= rad * rad:
                r.set(x, y, z, mat)


def statue(r, cx, base_y, body, trim, dark, head, sword):
    tiers = [(3, 2, 2), (3, 2, 3), (2, 2, 3), (2, 1, 3), (2, 1, 2)]
    y = base_y
    for hx, hz, h in tiers:
        box(r, cx - hx, y, 0 - hz, cx + hx, y + h - 1, hz, body)
        y += h
    shoulder = y - 1
    box(r, cx - 3, shoulder, -1, cx + 3, shoulder, 1, trim)
    head_y = shoulder + 1
    head_h = 3 if sword else 4
    box(r, cx - 2, head_y, -1, cx + 2, head_y + head_h - 1, 1, head)
    if sword:  # visor + mouth slits
        for x in range(cx - 2, cx + 3):
            r.set(x, head_y + 1, 1, dark)
        for x in (cx, cx + 1):
            r.set(x, head_y, 1, dark)
        # lowered right arm
        box(r, cx + 3, base_y + 4, 0, cx + 3, shoulder - 1, 0, body)
        # raised left arm + sword
        box(r, cx - 3, shoulder - 2, 0, cx - 3, shoulder + 1, 0, body)
        r.set(cx - 4, shoulder + 1, 0, body)
        r.set(cx - 4, shoulder + 2, 0, body)
        gx, gy = cx - 3, shoulder + 3
        for dz in (-1, 0, 1):
            r.set(gx, gy, dz, trim)
        r.set(gx - 1, gy - 1, 0, bs("dark_oak_log"))       # grip, no axis prop
        r.set(gx - 2, gy - 1, 0, bs("dark_oak_log"))
        for i in range(8):  # crude diagonal blade
            r.set(gx + i, gy + i, -(i // 3), "iron_block")
    else:  # tall eyes + open mouth
        for ex in (cx - 1, cx + 1):
            r.set(ex, head_y + 2, 1, dark)
        for mx in (cx, cx + 1):
            r.set(mx, head_y, 1, dark)
        # lowered left arm, raised right arm holding a dark orb
        box(r, cx - 3, base_y + 4, 0, cx - 3, shoulder - 1, 0, body)
        box(r, cx + 3, shoulder - 3, 0, cx + 3, shoulder + 2, 0, body)
        box(r, cx + 3, shoulder + 2, 1, cx + 3, shoulder + 2, 3, body)
        box(r, cx + 2, shoulder + 2, 3, cx + 3, shoulder + 3, 4, dark)
    box(r, cx - 2, head_y + head_h, -1, cx + 2, head_y + head_h, 1, trim)


def build_statues(seed: int = 42) -> BuildCanvas:
    rng = random.Random(seed)
    r = Region("statues")
    disc(r, 11, 0, "dirt")
    disc(r, 10, 1, "dirt")
    disc(r, 9, 2, "sand")
    for x in range(-9, 10):  # a little patchiness, still hand-rolled
        for z in range(-9, 10):
            if x * x + z * z <= 81 and rng.random() < 0.3:
                r.set(x, 2, z, rng.choice(("dirt", "coarse_dirt", "gravel")))
    statue(r, -5, 3, "stone_bricks", "diorite", "obsidian", "calcite", sword=False)
    statue(r, 5, 3, "deepslate_bricks", "polished_blackstone_bricks", "obsidian", "blackstone", sword=True)
    canvas = BuildCanvas()
    canvas.add(r)
    return canvas


if __name__ == "__main__":
    out = Path(__file__).parent / "artifacts"
    out.mkdir(parents=True, exist_ok=True)
    canvas = build_statues(42)
    export_litematic(canvas, out / "unstable_python_statues.litematic", name="unstable_python_statues")
    export_schem(canvas, out / "unstable_python_statues.schem", name="unstable_python_statues")
    render_contact_sheet(canvas, out / "unstable_python_statues_preview.png")
    print("wrote artifacts to", out)
