"""Built-in build presets.

``unstable_watchtower`` is the full-pipeline reference build: terrain,
parametric architecture, weathering/ruin/foundation/foliage/lighting
passes, interiors, a spiral stair with guaranteed headroom, and solved
directional blockstates. ``naive_watchtower`` is the deliberately crude
raw-cuboid baseline used by the before/after benchmark.
"""

from __future__ import annotations

import random
from typing import Dict, Iterable, Optional

from .core.blockstates import solve_blockstates
from .core.grid import BuildCanvas, Region, bs
from .core.palette import MaterialFamily, get_family, short
from .geometry.architecture import (
    build_arch,
    build_buttress,
    build_crenellations,
    build_spiral_stair,
    build_turret,
    build_window_frame,
)
from .geometry.primitives import box, cylinder, hollow_box
from .geometry.terrain import terrain_patch
from .passes.foliage import apply_foliage
from .passes.foundations import connect_floating, foundation_drop
from .passes.interiors import floor_division, stamp_prop
from .passes.lighting import place_lighting
from .passes.ruins import ruin_erosion, scatter_rubble
from .passes.weathering import apply_weathering

DEFAULT_OPTIONS: Dict[str, object] = {
    "terrain_amp": 2.0,
    "include_turret": True,
    "mossiness": 0.32,
    "crackiness": 0.28,
    "ruin_strength": 0.5,
    "rubble_count": 36,
    "vine_density": 0.22,
    "carpet_density": 0.18,
    "leaf_count": 18,
    "lighting_spacing": 5,
}


def _merge_options(options: Optional[Dict[str, object]]) -> Dict[str, object]:
    merged = dict(DEFAULT_OPTIONS)
    if options:
        unknown = sorted(set(options) - set(DEFAULT_OPTIONS))
        if unknown:
            raise ValueError(
                f"unknown preset option(s): {', '.join(unknown)}; "
                f"known: {', '.join(sorted(DEFAULT_OPTIONS))}"
            )
        merged.update(options)
    return merged


def _family_for(value) -> MaterialFamily:
    if isinstance(value, MaterialFamily):
        return value
    return get_family(value or "UNSTABLE_CASTLE")


def _perimeter(region: Region, half: int, y: int, material) -> None:
    for x in range(-half, half + 1):
        for z in range(-half, half + 1):
            if x in (-half, half) or z in (-half, half):
                region.set(x, y, z, material)


def _solve_merged(canvas: BuildCanvas) -> None:
    """Solve blockstates on the flattened union of all regions, then write
    the results back to whichever region contributed each visible block.

    Per-region solving can't see neighbours across region seams (e.g. a
    terrain block next to a tower fence); the flattened solve keeps the
    exported .schem valid under the same validator.
    """
    merged = Region("__merged__")
    for region in canvas.regions.values():
        merged.blocks.update(region.blocks)
    before = dict(merged.blocks)
    solve_blockstates(merged)
    for region in canvas.regions.values():
        for pos, state in list(region.blocks.items()):
            if before.get(pos) == state and pos in merged.blocks:
                region.blocks[pos] = merged.blocks[pos]


def _clear_stair_headroom(region: Region) -> int:
    """Remove anything (except another stair) directly above a stair tread.

    Spiral-stair treads are built first-class, but later foliage/rubble/
    lighting passes can drop decor into the two cells above a tread.
    Clearing them keeps the validator's >=2 air headroom guarantee.
    """
    removed = 0
    stair_positions = [
        pos for pos, st in list(region.blocks.items()) if short(st.name).endswith("_stairs")
    ]
    for x, y, z in stair_positions:
        for dy in (1, 2):
            above_pos = (x, y + dy, z)
            above = region.get(*above_pos)
            if above is not None and not short(above.name).endswith("_stairs"):
                region.remove(*above_pos)
                removed += 1
    return removed


def build_unstable_watchtower(
    seed: int = 42,
    family_name="UNSTABLE_CASTLE",
    options: Optional[Dict[str, object]] = None,
) -> BuildCanvas:
    """Build the ruined Unstable-castle watchtower (full mcforge pipeline)."""
    fam = _family_for(family_name)
    opts = _merge_options(options)

    canvas = BuildCanvas()

    # -- terrain region ------------------------------------------------------
    terrain = Region("terrain")
    terrain_patch(
        terrain, -16, -16, 33, 33, 0, float(opts["terrain_amp"]), seed + 101,
        surface="grass_block", subsurface="dirt", deep="stone", scale=7,
    )
    place_lighting(terrain, seed=seed + 37, spacing=9,
                   light_material="lantern", post_probability=0.6)
    canvas.add(terrain)

    # -- tower region --------------------------------------------------------
    tower = Region("tower")
    half = 6
    floor_y = 2
    wall_bottom = 3
    wall_top = 15
    mid_floor_y = 9
    deck_y = 16

    # Ground-floor plate and hollow shaft (south door panel left open for arch).
    box(tower, -half, floor_y, -half, 2 * half + 1, 1, 2 * half + 1, fam.accent)
    for y in range(wall_bottom, wall_top + 1):
        mat = fam.accent if y in (8, 13) else fam.base
        for x in range(-half, half + 1):
            for z in range(-half, half + 1):
                if x not in (-half, half) and z not in (-half, half):
                    continue
                if z == half and -2 <= x <= 2 and wall_bottom <= y <= wall_bottom + 4:
                    continue  # arch panel fills this below
                tower.set(x, y, z, mat)

    # Corner pillars (full height, into the deck).
    for sx in (-half, half):
        for sz in (-half, half):
            tower.fill_box(sx, wall_bottom, sz, sx, deck_y, sz,
                           bs(fam.pillar, axis="y"))

    # Arched south doorway and barred windows.
    build_arch(tower, fam, -2, wall_bottom, half, width=5, height=5,
               rot=0, depth=1, opening_w=3)
    build_window_frame(tower, fam, -4, 11, half, w=3, h=4, rot=0, bars=True)
    build_window_frame(tower, fam, 2, 11, half, w=3, h=4, rot=0, bars=True)
    build_window_frame(tower, fam, 4, 11, -half, w=3, h=4, rot=2, bars=True)
    build_window_frame(tower, fam, half, 11, 3, w=3, h=4, rot=3, bars=True)
    build_window_frame(tower, fam, -half, 11, -3, w=3, h=4, rot=1, bars=True)

    # Stepped exterior buttresses (kept clear of the door panel).
    build_buttress(tower, fam, -4, wall_bottom, half, height=6, rot=0, width=3, depth=2)
    build_buttress(tower, fam, 4, wall_bottom, half, height=6, rot=0, width=3, depth=2)
    build_buttress(tower, fam, 3, wall_bottom, -half, height=6, rot=2, width=3, depth=2)
    build_buttress(tower, fam, half, wall_bottom, 3, height=6, rot=3, width=3, depth=2)
    build_buttress(tower, fam, -half, wall_bottom, -3, height=6, rot=1, width=3, depth=2)

    # Interior floors with a stairwell shaft carved around the centre.
    floor_division(tower, -half + 1, mid_floor_y, -half + 1,
                   2 * half - 1, 2 * half - 1, fam.wood)
    for x in range(-5, 6):
        for z in (-3, 3):
            tower.set(x, mid_floor_y - 1, z, fam.trim)  # floor beams
    box(tower, -half, deck_y, -half, 2 * half + 1, 1, 2 * half + 1, fam.accent)
    for fy in (mid_floor_y, deck_y):
        for x in range(-2, 3):
            for z in range(-2, 3):
                tower.remove(x, fy, z)

    # Weathering, then directional ruin erosion of the upper works.
    apply_weathering(
        tower, seed=seed + 7,
        mossiness=float(opts["mossiness"]),
        crackiness=float(opts["crackiness"]),
    )
    erosion = ruin_erosion(
        tower, seed=seed + 13, keep_below=0.58, direction=(1, -1),
        strength=float(opts["ruin_strength"]),
    )

    # Ruined corner turret (NE) with its own floor disc.
    if opts["include_turret"]:
        build_turret(tower, fam, 9, wall_bottom, -9, radius=3, height=14,
                     seed=seed + 29, ruined=True, door=False)
        cylinder(tower, 9, -9, floor_y, floor_y, 3, fam.accent)

    # Battlements around the deck; repair any merlon whose deck was eroded.
    cren_y = deck_y + 1
    build_crenellations(tower, fam, -half, cren_y, half, length=2 * half + 1, rot=0)
    build_crenellations(tower, fam, half, cren_y, -half, length=2 * half + 1, rot=2)
    build_crenellations(tower, fam, half, cren_y, -half, length=2 * half + 1, rot=1)
    build_crenellations(tower, fam, -half, cren_y, half, length=2 * half + 1, rot=3)
    for (x, y, z) in list(tower.blocks.keys()):
        if y == cren_y and tower.get(x, y - 1, z) is None:
            if tower.get(x, y - 2, z) is not None:
                tower.set(x, y - 1, z, fam.accent)

    # Foundations drop every exterior column to y=-3 so nothing floats.
    foundation_drop(tower, -3, material=fam.rubble, flare=True, seed=seed + 3)
    connect_floating(tower, material=fam.rubble)

    # Props, rubble and foliage first (lighting/stairs last, overwriting the shaft).
    for kind, x, y, z, rot in (
        ("barrel", -4, 3, -4, 1),
        ("crate_stack", 4, 3, -4, 0),
        ("chest", 4, 3, 4, 2),
        ("furnace", -4, 3, 4, 3),
        ("bookshelf", -5, 10, 0, 3),
        ("bookshelf", 5, 10, -2, 1),
        ("table", -4, 10, 4, 0),
        ("bed", 3, 10, 4, 2),
        ("crafting_table", 4, 10, -4, 0),
        ("anvil_table", -4, 10, -4, 0),
    ):
        stamp_prop(tower, kind, x, y, z, rot=rot, seed=seed + 19)

    damaged_columns: Iterable = erosion.get("columns", ()) if isinstance(erosion, dict) else ()
    scatter_rubble(
        tower, seed=seed + 23, count=int(opts["rubble_count"]), family=fam,
        near_columns=damaged_columns, spread=3,
    )
    apply_foliage(
        tower, seed=seed + 31,
        vine_density=float(opts["vine_density"]),
        carpet_density=float(opts["carpet_density"]),
        leaf_count=int(opts["leaf_count"]),
    )
    place_lighting(
        tower, seed=seed + 17, spacing=int(opts["lighting_spacing"]),
        light_material=fam.light, post_probability=0.25,
    )

    build_spiral_stair(tower, fam, 0, wall_bottom, 0, radius=2, height=13)
    _clear_stair_headroom(tower)

    # Remove lamp posts that ended up on foundation/rubble columns below the
    # tower floor (buried artefacts whose neighbours belong to the terrain).
    for pos, state in list(tower.blocks.items()):
        if short(state.name) == "oak_fence" and pos[1] < wall_bottom:
            tower.remove(*pos)
            above = tower.get(pos[0], pos[1] + 1, pos[2])
            if above is not None and short(above.name) == "lantern":
                tower.remove(pos[0], pos[1] + 1, pos[2])

    # Keep terrain-region lamp posts clear of the tower footprint so that
    # per-region solving and flattened (.schem) solving agree at the seam.
    # (Footprint = tower blocks at/above the first floor; the buried
    # foundation flare does not interact with surface lamp posts.)
    above_floor = [p for p in tower.blocks if p[1] >= wall_bottom]
    if above_floor:
        tx0 = min(p[0] for p in above_floor)
        tx1 = max(p[0] for p in above_floor)
        tz0 = min(p[2] for p in above_floor)
        tz1 = max(p[2] for p in above_floor)
        for pos, state in list(terrain.blocks.items()):
            if short(state.name) in ("oak_fence", "lantern", "soul_lantern"):
                if tx0 - 1 <= pos[0] <= tx1 + 1 and tz0 - 1 <= pos[2] <= tz1 + 1:
                    terrain.remove(*pos)

    solve_blockstates(tower)
    solve_blockstates(terrain)
    canvas.add(tower)
    _solve_merged(canvas)
    return canvas


def build_naive_watchtower(seed: int = 42, family_name=None, options=None) -> BuildCanvas:
    """Crude raw-cuboid watchtower: no passes, no blockstate solving.

    Deliberately leaves directional properties unset, a flat slab roof,
    a straight unsupported stair run and a floating chimney stub so the
    benchmark can quantify what the full pipeline fixes.
    """
    rng = random.Random(seed)
    canvas = BuildCanvas()
    region = Region("naive")
    canvas.add(region)

    box(region, -12, 0, -12, 25, 1, 25, "stone")
    box(region, -12, 1, -12, 25, 1, 25, "grass_block")

    hollow_box(region, -5, 2, -5, 11, 13, 11, "stone_bricks")
    # Seed-driven patchiness: a few cracked blocks, still unsolved cuboids.
    for (x, y, z) in list(region.blocks.keys()):
        if rng.random() < 0.03:
            region.set(x, y, z, "cracked_stone_bricks")

    # Crude 2-wide doorway and punched window holes.
    for y in range(2, 5):
        for x in (0, 1):
            region.remove(x, y, 5)
    for x, y, z in ((0, 9, 5), (0, 10, 5), (0, 9, -5), (0, 10, -5),
                    (5, 9, 0), (5, 10, 0), (-5, 9, 0), (-5, 10, 0)):
        region.remove(x, y, z)

    # Flat roof slabs and unsolved perimeter walls on top.
    box(region, -6, 15, -6, 13, 1, 13, bs("stone_brick_slab"))
    for x in range(-6, 7):
        for z in range(-6, 7):
            if x in (-6, 6) or z in (-6, 6):
                if (x + z) % 2 == 0:
                    region.set(x, 16, z, "stone_bricks")
                region.set(x, 15, z, bs("stone_brick_wall"))  # overwrites slab edge

    # Corner log posts with no axis property (invalid by vanilla rules).
    for sx in (-5, 5):
        for sz in (-5, 5):
            region.fill_box(sx, 2, sz, sx, 16, sz, bs("oak_log"))

    # Straight stair run with no facing/half/shape at all.
    for i in range(8):
        region.set(-4 + i, 2 + i, 4, bs("stone_brick_stairs"))

    # A few bare torches; no systematic lighting.
    for x, y, z in ((-4, 5, 4), (4, 5, -4), (0, 12, 4)):
        region.set(x, y, z, bs("torch"))

    # Floating chimney stub: face-disconnected from the roof by a gap.
    for x, y, z in ((7, 18, -7), (7, 19, -7), (8, 19, -7)):
        region.set(x, y, z, "cobblestone")

    return canvas


PRESETS = {
    "unstable_watchtower": build_unstable_watchtower,
    "naive_watchtower": build_naive_watchtower,
}

ALIASES = {
    "watchtower": "unstable_watchtower",
    "unstable": "unstable_watchtower",
    "before": "naive_watchtower",
    "after": "unstable_watchtower",
}


def build_preset(name: str, seed: int = 42, family_name="UNSTABLE_CASTLE",
                 options: Optional[Dict[str, object]] = None) -> BuildCanvas:
    key = ALIASES.get(name, name)
    builder = PRESETS.get(key)
    if builder is None:
        raise KeyError(
            f"unknown preset {name!r}; known: {', '.join(sorted(PRESETS))} "
            f"(aliases: {', '.join(sorted(ALIASES))})"
        )
    return builder(seed=seed, family_name=family_name, options=options)


__all__ = [
    "DEFAULT_OPTIONS",
    "PRESETS",
    "ALIASES",
    "build_preset",
    "build_unstable_watchtower",
    "build_naive_watchtower",
]


# ------------------------------------------------------------- statue pair
def _statue_mound(region: Region, seed: int) -> None:
    """Irregular tan mound the statues stand on (disc layers, patchy top)."""
    rng = random.Random(seed + 71)
    for i, (r, mat) in enumerate(((11, "dirt"), (10, "dirt"), (9, "sand"))):
        cylinder(region, 0, 0, i, i, r, mat)
    for x in range(-9, 10):
        for z in range(-9, 10):
            if x * x + z * z <= 81 and rng.random() < 0.45:
                region.set(x, 2, z, rng.choice(("sand", "dirt", "coarse_dirt", "gravel")))


def _sword_arm(region: Region, cx: int, cz: int, shoulder_y: int, body: str, trim: str) -> None:
    """Raised sword arm: column -> hand -> bridge -> grip -> crossguard ->
    stepped blade, every cell face-connected to the next."""
    ax = cx - 3
    region.fill_box(ax, shoulder_y - 2, cz, ax, shoulder_y + 1, cz, body)
    region.set(ax - 1, shoulder_y + 1, cz, body)
    hand = (ax - 1, shoulder_y + 2, cz)
    region.set(*hand, body)
    gx, gy, gz = hand[0] + 1, hand[1] + 1, hand[2]
    region.set(gx, gy - 1, gz, body)                               # bridge: arm column -> guard
    region.set(gx - 1, gy, gz, bs("dark_oak_log", axis="x"))     # grip stacked into the guard
    for dz in (-1, 0, 1):  # crossguard
        region.set(gx, gy, gz + dz, trim)
    region.set(gx + 1, gy, gz, "polished_deepslate")              # blade base step
    # stepped blade rising diagonally (face-connected staircase)
    for i in range(8):
        bx, by, bz = gx + i, gy + i, gz - (i // 3)
        region.set(bx, by, bz, "polished_deepslate")
        if i >= 1:
            region.set(bx, by - 1, bz, "polished_deepslate")
        if i < 5:
            region.set(bx, by, bz + 1, "polished_deepslate")
        if i % 3 == 2 and i < 7:  # horizontal step where the blade shifts -z
            region.set(bx, by, bz - 1, "polished_deepslate")


def _statue(region: Region, cx: int, cz: int, base_y: int, pal: Dict[str, str],
            raised: str, sword: bool = False) -> None:
    """One robed statue: tapered tiers, pillar-striped front, boxy head with
    dark eyes/mouth, a raised arm (orb or sword) and a lowered arm."""
    body, trim, pillar, dark, head = pal["body"], pal["trim"], pal["pillar"], pal["dark"], pal["head"]
    tiers = [(3, 2, 2), (2, 2, 3), (2, 1, 3), (2, 1, 2)]  # (half-x, half-z, height)
    y = base_y
    for hx, hz, h in tiers:
        region.fill_box(cx - hx, y, cz - hz, cx + hx, y + h - 1, cz + hz, body)
        for sx in (cx - hx, cx + hx):  # front pillar stripes
            region.fill_box(sx, y, cz + hz, sx, y + h - 1, cz + hz, pillar)
        y += h
    shoulder_y = y - 1
    region.fill_box(cx - 3, shoulder_y, cz - 1, cx + 3, shoulder_y, cz + 1, trim)

    down_side = -1 if raised == "right" else 1
    region.fill_box(cx + down_side * 3, base_y + 4, cz, cx + down_side * 3, shoulder_y - 1, cz, body)
    region.set(cx + down_side * 3, base_y + 3, cz, trim)  # hand

    head_y = shoulder_y + 1
    head_h = 3 if sword else 4
    region.fill_box(cx - 2, head_y, cz - 1, cx + 2, head_y + head_h - 1, cz + 1, head)
    front_z = cz + 1
    if sword:
        for x in range(cx - 2, cx + 3):  # visor slit
            region.set(x, head_y + 1, front_z, dark)
        for x in (cx, cx + 1):  # mouth slit
            region.set(x, head_y, front_z, dark)
    else:
        for ex in (cx - 1, cx + 1):  # eyes
            region.set(ex, head_y + 2, front_z, dark)
        for mx in (cx, cx + 1):  # mouth
            region.set(mx, head_y, front_z, dark)
    region.fill_box(cx - 2, head_y + head_h, cz - 1, cx + 2, head_y + head_h, cz + 1, trim)
    region.set(cx, head_y + head_h + 1, cz, pillar)  # crest block

    if raised == "right":
        ax = cx + 3
        region.fill_box(ax, shoulder_y - 3, cz, ax, shoulder_y + 2, cz, body)
        region.fill_box(ax, shoulder_y + 2, cz + 1, ax, shoulder_y + 2, cz + 3, body)
        region.fill_box(ax - 1, shoulder_y + 2, cz + 3, ax, shoulder_y + 3, cz + 4, dark)
    else:
        _sword_arm(region, cx, cz, shoulder_y, body, trim)


def build_statue_pair(seed: int = 42, family_name="UNSTABLE_CASTLE",
                      options: Optional[Dict[str, object]] = None) -> BuildCanvas:
    """Two robed statues (pale + dark, sword arm) on a tan mound, full pipeline."""
    fam = _family_for(family_name)
    opts = _merge_options(options)
    canvas = BuildCanvas()
    region = Region("statues")
    canvas.add(region)

    _statue_mound(region, seed)
    light = {"body": "stone_bricks", "trim": "diorite", "pillar": "polished_diorite",
             "dark": "obsidian", "head": "calcite"}
    dark = {"body": "deepslate_bricks", "trim": "polished_blackstone_bricks",
            "pillar": "polished_blackstone_pillar", "dark": "obsidian",
            "head": "blackstone"}
    _statue(region, -5, 0, 3, light, raised="right")
    _statue(region, 5, 0, 3, dark, raised="left", sword=True)

    apply_weathering(region, seed=seed + 7, mossiness=float(opts["mossiness"]),
                     crackiness=float(opts["crackiness"]))
    erosion = ruin_erosion(region, seed=seed + 13, keep_below=0.78,
                           direction=(1, 0), strength=float(opts["ruin_strength"]))
    damaged = erosion.get("columns", ()) if isinstance(erosion, dict) else ()
    scatter_rubble(region, seed=seed + 23, count=int(opts["rubble_count"]),
                   family=fam, near_columns=damaged, spread=3)
    apply_foliage(region, seed=seed + 31, vine_density=float(opts["vine_density"]),
                  carpet_density=float(opts["carpet_density"]),
                  leaf_count=int(opts["leaf_count"]))
    place_lighting(region, seed=seed + 17, spacing=int(opts["lighting_spacing"]),
                   light_material=fam.light, post_probability=0.2)
    for pos, state in list(region.blocks.items()):  # no lamp posts up on the blade/heads
        if short(state.name) == "oak_fence" and pos[1] > 10:
            region.remove(*pos)
            above = region.get(pos[0], pos[1] + 1, pos[2])
            if above is not None and short(above.name) == "lantern":
                region.remove(pos[0], pos[1] + 1, pos[2])
    # Re-stamp the sword arm so erosion/rubble cannot sever the blade.
    _sword_arm(region, 5, 0, 3 + 2 + 3 + 3 + 2 - 1, dark["body"], dark["trim"])
    foundation_drop(region, -3, material=fam.rubble, flare=True, seed=seed + 3)
    connect_floating(region)
    solve_blockstates(region)
    return canvas


PRESETS["statue_pair"] = build_statue_pair


# ------------------------------------------------------------- skull shrine
def _skull_mound(region: Region, seed: int) -> None:
    """Deepslate ash mound discs with a patchy top (deepslate family only)."""
    rng = random.Random(seed + 97)
    for i, (r, mat) in enumerate(((13, "deepslate"), (11, "cobbled_deepslate"),
                                  (9, "deepslate_bricks"))):
        cylinder(region, 0, 0, i, i, r, mat)
    for x in range(-9, 10):
        for z in range(-9, 10):
            if x * x + z * z <= 81 and rng.random() < 0.4:
                region.set(x, 2, z, rng.choice(("deepslate", "cobbled_deepslate",
                                                "deepslate_bricks", "polished_deepslate")))


def _skull(region: Region, base_y: int, pal: Dict[str, str]) -> None:
    """Giant skull with real depth: stacked cranium layers tapering in x
    and z (rounded dome), occipital bulge, protruding brow/muzzle/cheekbones,
    cheek pillars + back jaw hinge, hanging upper teeth, deep jaw bar with
    lower teeth, horns curling up and back, rib arcs flanking the jaw."""
    body, trim, dark, glow, tooth, rib = (pal["body"], pal["trim"], pal["dark"],
                                          pal["glow"], pal["tooth"], pal["rib"])
    B = base_y
    # cranium: layers taper in both x and z -> rounded dome, deep side profile
    for (y0, y1, hx, z0, z1) in ((7, 11, 6, -6, 3), (12, 13, 6, -5, 3),
                                 (14, 15, 5, -4, 2), (16, 16, 4, -3, 1),
                                 (17, 17, 3, -2, 1)):
        region.fill_box(-hx, B + y0, z0, hx, B + y1, z1, body)
    # occipital bulge at the back of the cranium
    region.fill_box(-4, B + 8, -7, 4, B + 12, -6, trim)
    # brow ridge protruding from the front face
    region.fill_box(-6, B + 12, 3, 6, B + 12, 4, trim)
    for s in (-1, 1):
        # cheekbones protrude at the front corners; side cheeks wrap the sides
        region.fill_box(s * 5, B + 8, 3, s * 6, B + 9, 4, trim)
        region.fill_box(s * 6, B + 8, -2, s * 6, B + 9, 2, trim)
    # eyes on the front face, either side of the muzzle
    for s in (-1, 1):
        for ex in (s * 3, s * 4):
            for ey in (B + 10, B + 11):
                region.set(ex, ey, 3, glow if ey == B + 10 else dark)
    # protruding muzzle/snout with nasal cavity on its front
    region.fill_box(-2, B + 6, 4, 2, B + 9, 5, trim)
    for nx, ny in ((0, B + 8), (0, B + 7), (-1, B + 7), (1, B + 7)):
        region.set(nx, ny, 5, dark)
    # cheek pillars at the sides + back hinge pillar (jaw depth)
    for s in (-1, 1):
        region.fill_box(s * 5, B, -2, s * 5, B + 7, 3, body)
    region.fill_box(-4, B, -5, 4, B + 6, -4, body)
    # upper jaw plate (deep) + dark mouth back wall in front of the hinge
    region.fill_box(-5, B + 6, 1, 5, B + 6, 4, body)
    region.fill_box(-4, B + 2, -3, 4, B + 5, -3, dark)
    # lower jaw bar, deep, protruding at the front
    region.fill_box(-5, B, -1, 5, B + 1, 4, trim)
    # teeth on the front plane: upper row + fangs hanging, lower row rising
    for x in range(-4, 5):
        if x not in (-2, 2):
            region.set(x, B + 5, 4, tooth)
    for s in (-1, 1):
        region.set(s * 3, B + 4, 4, tooth)
    for x in range(-3, 4):
        if x != 0:
            region.set(x, B + 2, 4, tooth)
    # curled horns: face-connected path spiralling up, out and back
    horn_path = [(6, 15, -3), (7, 15, -3), (7, 16, -3), (7, 16, -4),
                 (8, 16, -4), (8, 17, -4), (8, 17, -5), (7, 17, -5),
                 (7, 17, -6), (6, 17, -6)]
    for s in (-1, 1):
        for hx, hy, hz in horn_path:
            region.set(s * hx, B + hy, hz, trim)
    # rib arcs flanking the jaw
    for s in (-1, 1):
        for ry in range(0, 4):
            region.set(s * 8, B + ry, 0, rib)
        region.set(s * 7, B + 4, 0, rib)
        region.set(s * 6, B + 5, 0, rib)
        region.set(s * 8, B, 1, rib)
        region.set(s * 8, B, -1, rib)

def build_skull_shrine(seed: int = 42, family_name="DEEPSLATE_OBSIDIAN",
                       options: Optional[Dict[str, object]] = None) -> BuildCanvas:
    """Giant stone skull shrine on an ash mound — full mcforge pipeline."""
    fam = _family_for(family_name)
    opts = _merge_options(options)
    canvas = BuildCanvas()
    region = Region("skull")
    canvas.add(region)

    _skull_mound(region, seed)
    pal = {"body": "deepslate_bricks", "trim": "cobbled_deepslate",
           "dark": "deepslate_tiles", "glow": "shroomlight",
           "tooth": "bone_block", "rib": "polished_deepslate"}
    _skull(region, 3, pal)

    apply_weathering(region, seed=seed + 7, mossiness=float(opts["mossiness"]),
                     crackiness=float(opts["crackiness"]))
    erosion = ruin_erosion(region, seed=seed + 13, keep_below=0.8,
                           direction=(0, 1), strength=float(opts["ruin_strength"]))
    damaged = erosion.get("columns", ()) if isinstance(erosion, dict) else ()
    scatter_rubble(region, seed=seed + 23, count=int(opts["rubble_count"]),
                   materials=("cobbled_deepslate", "cracked_deepslate_bricks",
                              "deepslate_tiles", "polished_deepslate"),
                   near_columns=damaged, spread=3)
    apply_foliage(region, seed=seed + 31, vine_density=float(opts["vine_density"]),
                  carpet_density=float(opts["carpet_density"]),
                  leaf_count=int(opts["leaf_count"]))
    if int(opts["lighting_spacing"]) > 0:
        place_lighting(region, seed=seed + 17, spacing=int(opts["lighting_spacing"]),
                       light_material="soul_lantern", post_probability=0.15)
    foundation_drop(region, -3, material=fam.rubble, flare=True, seed=seed + 3)
    connect_floating(region)
    solve_blockstates(region)
    return canvas


PRESETS["skull_shrine"] = build_skull_shrine
