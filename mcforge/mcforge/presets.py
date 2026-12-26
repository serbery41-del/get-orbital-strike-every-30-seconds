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
from .passes.foundations import foundation_drop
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
