"""unstable_python houses — two multi-room houses built the plain-Python way.

Hand-written loops/boxes only: same floor plans as the mcforge presets
(cottage_house / modern_house) but no passes, no foundation drop and no
blockstate solving — stairs/logs/glass keep whatever (missing) properties
they were placed with. Run directly to regenerate artifacts in
houses/artifacts/ for both styles.
"""

from __future__ import annotations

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


def run_x(x0, x1, z):
    return [(x, z) for x in range(min(x0, x1), max(x0, x1) + 1)]


def run_z(z0, z1, x):
    return [(x, z) for z in range(min(z0, z1), max(z0, z1) + 1)]


def perim(x0, x1, z0, z1):
    return run_x(x0, x1, z0) + run_x(x0, x1, z1) + run_z(z0, z1, x0) + run_z(z0, z1, x1)


def wall(r, cells, y0, y1, mat, door_cols=(), door_h=3):
    doors = set(door_cols)
    for (x, z) in cells:
        for y in range(y0, y1 + 1):
            if (x, z) in doors and y < y0 + door_h:
                continue
            r.set(x, y, z, mat)


def stairs(r, x, step, support):
    for (sy, sz) in ((1, 4), (2, 3), (3, 2), (4, 1), (4, 0)):
        for yy in range(1, sy):
            r.set(x, yy, sz, support)
        r.set(x, sy, sz, step)


def prop(r, kind, x, y, z, dx=0, dz=1):
    """Naive furniture: plain block strings, no facing/part properties."""
    if kind == "table":
        for ax in (x, x + 1):
            r.set(ax, y, z, "spruce_log")
            r.set(ax, y + 1, z, "spruce_slab")
    elif kind == "bookshelf":
        r.set(x, y, z, "bookshelf")
        r.set(x, y + 1, z, "bookshelf")
    elif kind == "bed":
        r.set(x, y, z, "red_bed")
        r.set(x + dx, y, z + dz, "red_bed")
    elif kind == "crate_stack":
        box(r, x, y, z, x, y + 1, z, "spruce_planks")
        r.set(x + 1, y, z, "oak_planks")
    elif kind == "anvil_table":
        r.set(x, y, z, "smooth_stone_slab")
        r.set(x, y + 1, z, "anvil")
    else:  # chest / barrel / furnace / crafting_table: single block, no props
        r.set(x, y, z, kind)


# --------------------------------------------------------------------- cottage
def build_cottage(seed: int = 42) -> BuildCanvas:
    r = Region("cottage")
    per = perim(-7, 7, -5, 5)
    door = {(-1, 5), (0, 5)}
    box(r, -7, 0, -5, 7, 0, 5, "spruce_planks")
    wall(r, per, 1, 1, "cobblestone", door)
    wall(r, per, 2, 4, "spruce_planks", door)
    for (x, z) in per:
        r.set(x, 4, z, "dark_oak_log")
    for sx in (-7, 7):
        for sz in (-5, 5):
            for y in range(1, 9):
                r.set(sx, y, sz, "dark_oak_log")
    for x in (-4, 4):
        for y in range(2, 4):
            r.set(x, y, 5, "dark_oak_log")
    for x in (-4, 0, 4):
        for y in range(2, 4):
            r.set(x, y, -5, "dark_oak_log")
    box(r, -5, 2, 5, -4, 3, 5, "glass")
    box(r, 3, 2, 5, 4, 3, 5, "glass")
    for (x0, x1) in ((-4, -3), (1, 2), (5, 6)):
        box(r, x0, 2, -5, x1, 3, -5, "glass")
    for sx in (-7, 7):
        box(r, sx, 2, -2, sx, 3, -1, "glass")
        box(r, sx, 2, 2, sx, 3, 3, "glass")
    # partitions: living | entry/dining | kitchen / study | utility | storage
    wall(r, run_x(-6, 6, 0), 1, 4, "spruce_planks", {(-4, 0), (-1, 0), (0, 0), (4, 0)})
    wall(r, run_z(1, 4, -2), 1, 4, "spruce_planks", {(-2, 2)})
    wall(r, run_z(1, 4, 3), 1, 4, "spruce_planks", {(3, 2)})
    wall(r, run_z(-4, -1, -3), 1, 4, "spruce_planks", {(-3, -2)})
    wall(r, run_z(-4, -1, 2), 1, 4, "spruce_planks", {(2, -2)})
    box(r, -6, 1, 1, -6, 4, 3, "stone_bricks")
    r.set(-6, 1, 2, "campfire")
    r.set(-5, 2, 2, "dark_oak_slab")
    box(r, 4, 1, 1, 4, 1, 4, "smooth_stone")
    # loft + upper walls
    box(r, -7, 5, -5, 7, 5, 0, "spruce_planks")
    wall(r, per, 5, 7, "spruce_planks")
    for (x, z) in per:
        r.set(x, 8, z, "dark_oak_log")
    for sx in (-7, 7):
        for sz in (-5, 5):
            for y in range(5, 9):
                r.set(sx, y, sz, "dark_oak_log")
    box(r, -5, 6, 5, -4, 7, 5, "glass")
    box(r, 3, 6, 5, 4, 7, 5, "glass")
    for (x0, x1) in ((-4, -3), (1, 2), (5, 6)):
        box(r, x0, 6, -5, x1, 7, -5, "glass")
    for sx in (-7, 7):
        box(r, sx, 6, -2, sx, 7, -1, "glass")
    for x in range(-6, 5):
        r.set(x, 6, 1, "oak_fence")
    wall(r, run_z(-4, 0, -3), 6, 8, "spruce_planks", {(-3, -2)})
    wall(r, run_z(-4, -1, 1), 6, 8, "spruce_planks", {(1, -2)})
    stairs(r, 6, "spruce_stairs", "dark_oak_log")
    # manual stepped gable roof (7 levels to the ridge)
    for level in range(7):
        y = 9 + level
        zlo, zhi = -6 + level, 6 - level
        mat = "spruce_stairs" if level == 0 else "dark_oak_slab"
        if zlo == zhi:
            mat = "dark_oak_log"
        for x in range(-8, 9):
            r.set(x, y, zlo, mat)
            if zhi != zlo:
                r.set(x, y, zhi, mat)
        for gx in (-7, 7):
            for z in range(zlo, zhi + 1):
                r.set(gx, y, z, "spruce_log")
    box(r, -6, 5, 2, -6, 14, 2, "stone_bricks")
    r.set(-6, 15, 2, "cobblestone_slab")
    # porch + path
    box(r, -3, 0, 6, 3, 0, 7, "spruce_planks")
    box(r, -1, 0, 8, 2, 0, 12, "cobblestone")
    for sx in (-3, 3):
        for y in range(1, 4):
            r.set(sx, y, 7, "dark_oak_log")
    box(r, -4, 4, 6, 4, 4, 7, "spruce_slab")
    # furniture (naive)
    prop(r, "table", -5, 1, 3)
    prop(r, "bookshelf", -3, 1, 1)
    prop(r, "chest", -5, 1, 4)
    prop(r, "furnace", 4, 2, 2)
    prop(r, "crafting_table", 5, 1, 1)
    prop(r, "barrel", 5, 1, 4)
    prop(r, "chest", 5, 1, 3)
    prop(r, "table", -1, 1, 3)
    prop(r, "bookshelf", -6, 1, -3)
    prop(r, "bookshelf", -6, 1, -2)
    prop(r, "table", -4, 1, -3)
    prop(r, "chest", -4, 1, -1)
    prop(r, "barrel", 1, 1, -2)
    prop(r, "anvil_table", -1, 1, -4)
    r.set(0, 1, -3, "cauldron")
    prop(r, "crate_stack", 5, 1, -3)
    prop(r, "barrel", 4, 1, -1)
    prop(r, "chest", 6, 1, -4)
    prop(r, "bed", -6, 6, -3, dx=1)
    prop(r, "table", -4, 6, -1)
    prop(r, "bed", 4, 6, -3, dz=-1)
    prop(r, "bookshelf", 6, 6, -4)
    prop(r, "table", 3, 6, -1)
    prop(r, "chest", 6, 6, -2)
    box(r, -2, 6, -4, 0, 6, -3, "polished_diorite")
    r.set(-1, 6, -3, "water")
    r.set(-1, 6, -4, "water")
    r.set(0, 6, -3, "cauldron")
    for sx in (-3, 3):
        r.set(sx, 1, 8, "oak_fence")
        r.set(sx, 2, 8, "lantern")
    canvas = BuildCanvas()
    canvas.add(r)
    return canvas


# ---------------------------------------------------------------------- modern
def build_modern(seed: int = 42) -> BuildCanvas:
    r = Region("modern")
    per = perim(-9, 9, -6, 6)
    door = {(-1, 6), (0, 6)}
    box(r, -9, 0, -6, 9, 0, 6, "polished_deepslate")
    wall(r, per, 1, 1, "polished_blackstone_bricks", door)
    wall(r, per, 2, 4, "polished_blackstone_bricks", door)
    for (x, z) in per:
        r.set(x, 4, z, "white_concrete")
    box(r, -6, 1, 6, -3, 3, 6, "tinted_glass")
    box(r, 3, 2, 6, 6, 3, 6, "tinted_glass")
    for (x0, x1) in ((-5, -3), (0, 1), (4, 5)):
        box(r, x0, 2, -6, x1, 3, -6, "tinted_glass")
    for sx in (-9, 9):
        box(r, sx, 2, -3, sx, 3, -2, "tinted_glass")
        box(r, sx, 2, 2, sx, 3, 3, "tinted_glass")
    wall(r, run_x(-8, 8, -1), 1, 4, "deepslate_bricks", {(-1, -1), (0, -1), (5, -1)})
    wall(r, run_z(0, 5, -3), 1, 4, "deepslate_bricks", {(-3, 2)})
    wall(r, run_z(0, 5, 3), 1, 4, "deepslate_bricks", {(3, 2)})
    wall(r, run_z(-5, -2, -4), 1, 4, "deepslate_bricks", {(-4, -3)})
    wall(r, run_z(-5, -2, 2), 1, 4, "deepslate_bricks", {(2, -3)})
    box(r, 4, 1, 5, 8, 1, 5, "deepslate_tiles")
    box(r, 5, 1, 2, 6, 1, 3, "polished_blackstone_bricks")
    box(r, 5, 2, 2, 6, 2, 3, "smooth_stone_slab")
    box(r, -8, 1, 2, -8, 3, 2, "polished_blackstone_bricks")
    r.set(-8, 1, 2, "campfire")
    r.set(-7, 3, 2, "polished_blackstone_slab")
    box(r, -9, 5, -6, 9, 5, 6, "polished_deepslate")
    stairs(r, 8, "cobbled_deepslate_stairs", "polished_deepslate")
    wall(r, per, 6, 8, "deepslate_bricks")
    for (x, z) in per:
        r.set(x, 9, z, "white_concrete")
    box(r, -7, 7, 6, 7, 8, 6, "tinted_glass")
    for (x0, x1) in ((-5, -3), (0, 1), (4, 5)):
        box(r, x0, 7, -6, x1, 8, -6, "tinted_glass")
    for sx in (-9, 9):
        box(r, sx, 7, -3, sx, 8, -2, "tinted_glass")
        box(r, sx, 7, 2, sx, 8, 3, "tinted_glass")
    for sx in (-9, 9):
        for sz in (-6, 6):
            for y in range(1, 10):
                r.set(sx, y, sz, "white_concrete")
    wall(r, run_x(-8, 8, -1), 6, 9, "deepslate_bricks", {(-2, -1), (-1, -1), (4, -1)})
    wall(r, run_z(0, 5, -4), 6, 9, "deepslate_bricks", {(-4, 2)})
    wall(r, run_z(0, 5, 2), 6, 9, "deepslate_bricks", {(2, 2)})
    wall(r, run_z(-5, -2, -5), 6, 9, "deepslate_bricks", {(-5, -3)})
    wall(r, run_z(-5, -2, 1), 6, 9, "deepslate_bricks", {(1, -3)})
    # flat roof + parapet + planters + stair bulkhead
    box(r, -10, 10, -7, 10, 10, 7, "polished_deepslate")
    for (x, z) in perim(-10, 10, -7, 7):
        r.set(x, 11, z, "deepslate_bricks")
    for sx in (-10, 10):
        for sz in (-7, 7):
            r.set(sx, 11, sz, "white_concrete")
    for (x0, z0) in ((-9, -6), (7, 4)):
        box(r, x0, 11, z0, x0 + 2, 11, z0 + 1, "deepslate_tiles")
        box(r, x0, 12, z0, x0 + 2, 12, z0 + 1, "oak_leaves")
    wall(r, perim(6, 8, -5, -3), 11, 12, "deepslate_bricks", {(7, -3)}, door_h=2)
    box(r, 6, 13, -5, 8, 13, -3, "polished_deepslate")
    # decks + pool
    box(r, -2, 0, 7, 2, 0, 8, "polished_deepslate")
    box(r, -1, 0, 9, 1, 0, 12, "cobbled_deepslate")
    box(r, 3, 0, 7, 9, 0, 9, "polished_deepslate")
    box(r, 4, 0, 10, 9, 0, 13, "polished_deepslate")
    box(r, 5, 0, 11, 8, 0, 12, "water")
    # furniture (naive)
    prop(r, "table", -6, 1, 4)
    prop(r, "bookshelf", -4, 1, 1)
    prop(r, "table", 0, 1, 3)
    prop(r, "furnace", 6, 2, 5)
    prop(r, "crafting_table", 4, 1, 1)
    prop(r, "chest", 7, 1, 4)
    prop(r, "bookshelf", -8, 1, -4)
    prop(r, "bookshelf", -8, 1, -3)
    prop(r, "table", -6, 1, -4)
    prop(r, "anvil_table", -5, 1, -2)
    prop(r, "crate_stack", 7, 1, -4)
    prop(r, "barrel", 5, 1, -2)
    prop(r, "barrel", 6, 1, -2)
    prop(r, "chest", 8, 1, -5)
    prop(r, "bed", -7, 6, 4, dx=1)
    prop(r, "table", -5, 6, 1)
    prop(r, "bookshelf", -8, 6, 1)
    prop(r, "bookshelf", -3, 6, 4)
    prop(r, "table", 0, 6, 2)
    prop(r, "bed", 7, 6, 4, dx=1)
    prop(r, "table", 4, 6, 4)
    prop(r, "chest", 8, 6, 1)
    prop(r, "bed", -7, 6, -3, dx=1)
    prop(r, "bookshelf", -6, 6, -5)
    prop(r, "furnace", 3, 6, -5)
    prop(r, "barrel", 5, 6, -2)
    prop(r, "crate_stack", 7, 6, -4)
    prop(r, "chest", 8, 6, -2)
    box(r, -3, 1, -4, -1, 1, -3, "polished_deepslate")
    r.set(-2, 1, -4, "water")
    r.set(-2, 1, -3, "water")
    r.set(0, 1, -5, "cauldron")
    box(r, -4, 6, -4, -2, 6, -3, "polished_deepslate")
    r.set(-3, 6, -4, "water")
    r.set(-3, 6, -3, "water")
    r.set(-1, 6, -5, "cauldron")
    prop(r, "table", -5, 11, 3)
    for (x, y, z) in ((-3, 1, 7), (3, 1, 7), (9, 1, 9), (-8, 11, 5)):
        r.set(x, y, z, "oak_fence")
        r.set(x, y + 1, z, "lantern")
    canvas = BuildCanvas()
    canvas.add(r)
    return canvas


if __name__ == "__main__":
    out = Path(__file__).parent / "artifacts"
    out.mkdir(parents=True, exist_ok=True)
    for stem, builder in (("unstable_python_cottage", build_cottage),
                          ("unstable_python_modern", build_modern)):
        canvas = builder(42)
        export_litematic(canvas, out / f"{stem}.litematic", name=stem)
        export_schem(canvas, out / f"{stem}.schem", name=stem)
        render_contact_sheet(canvas, out / f"{stem}_preview.png")
        print("wrote", stem)
