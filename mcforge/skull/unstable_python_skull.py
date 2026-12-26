"""unstable_python_skull — the giant skull built the plain-Python way.

Hand-written loops and boxes only: no weathering/ruin/foliage/lighting
passes, no foundation drop, no blockstate solving. (Uses mcforge's core
Region + exporters so the outputs are comparable; geometry itself is raw.)
Run directly to regenerate the artifacts in skull/artifacts/.
"""

from __future__ import annotations

import random
from pathlib import Path

from mcforge.core.grid import BuildCanvas, Region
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


def skull(r, B):
    body, trim, dark, glow, tooth, rib = (
        "deepslate_bricks", "cobbled_deepslate", "deepslate_tiles",
        "shroomlight", "bone_block", "polished_deepslate")
    # cranium: layers taper in x and z (rounded dome, deep side profile)
    for (y0, y1, hx, z0, z1) in ((7, 11, 6, -6, 3), (12, 13, 6, -5, 3),
                                 (14, 15, 5, -4, 2), (16, 16, 4, -3, 1),
                                 (17, 17, 3, -2, 1)):
        box(r, -hx, B + y0, z0, hx, B + y1, z1, body)
    box(r, -4, B + 8, -7, 4, B + 12, -6, trim)         # occipital bulge (back)
    box(r, -6, B + 12, 3, 6, B + 12, 4, trim)          # brow ridge
    for s in (-1, 1):
        box(r, s * 5, B + 8, 3, s * 6, B + 9, 4, trim)  # cheekbones
        box(r, s * 6, B + 8, -2, s * 6, B + 9, 2, trim) # side cheeks
        for ex in (s * 3, s * 4):                       # eyes
            for ey in (B + 10, B + 11):
                r.set(ex, ey, 3, glow if (ex, ey) == (s * 3, B + 10) else dark)
        box(r, s * 5, B, -2, s * 5, B + 7, 3, body)     # cheek pillars
    box(r, -2, B + 6, 4, 2, B + 9, 5, trim)            # protruding muzzle
    for nx, ny in ((0, B + 8), (0, B + 7), (-1, B + 7), (1, B + 7)):  # nose
        r.set(nx, ny, 5, dark)
    box(r, -4, B, -5, 4, B + 6, -4, body)              # back jaw hinge
    box(r, -5, B + 6, 1, 5, B + 6, 4, body)            # upper jaw plate
    box(r, -4, B + 2, -3, 4, B + 5, -3, dark)          # mouth back wall
    box(r, -5, B, -1, 5, B + 1, 4, trim)               # lower jaw bar
    for x in range(-4, 5):                             # upper teeth + fangs
        if x not in (-2, 2):
            r.set(x, B + 5, 4, tooth)
    for s in (-1, 1):
        r.set(s * 3, B + 4, 4, tooth)
    for x in range(-3, 4):                             # lower teeth
        if x != 0:
            r.set(x, B + 2, 4, tooth)
    for s in (-1, 1):                                  # curled horns
        for hx, hy, hz in [(6, 15, -3), (7, 15, -3), (7, 16, -3), (7, 16, -4),
                           (8, 16, -4), (8, 17, -4), (8, 17, -5), (7, 17, -5),
                           (7, 17, -6), (6, 17, -6)]:
            r.set(s * hx, B + hy, hz, trim)
    for s in (-1, 1):                                  # rib arcs
        for ry in range(0, 4):
            r.set(s * 8, B + ry, 0, rib)
        r.set(s * 7, B + 4, 0, rib)
        r.set(s * 6, B + 5, 0, rib)

def build_skull(seed: int = 42) -> BuildCanvas:
    rng = random.Random(seed)
    r = Region("skull")
    disc(r, 13, 0, "deepslate")
    disc(r, 11, 1, "cobbled_deepslate")
    disc(r, 9, 2, "deepslate_bricks")
    for x in range(-9, 10):
        for z in range(-9, 10):
            if x * x + z * z <= 81 and rng.random() < 0.35:
                r.set(x, 2, z, rng.choice(("deepslate", "cobbled_deepslate",
                                           "polished_deepslate")))
    skull(r, 3)
    canvas = BuildCanvas()
    canvas.add(r)
    return canvas


if __name__ == "__main__":
    out = Path(__file__).parent / "artifacts"
    out.mkdir(parents=True, exist_ok=True)
    canvas = build_skull(42)
    export_litematic(canvas, out / "unstable_python_skull.litematic", name="unstable_python_skull")
    export_schem(canvas, out / "unstable_python_skull.schem", name="unstable_python_skull")
    render_contact_sheet(canvas, out / "unstable_python_skull_preview.png")
    print("wrote artifacts to", out)
