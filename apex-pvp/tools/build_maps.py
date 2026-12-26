#!/usr/bin/env python3
"""
ApexPvP v2 map builder.

Generates every gamemode map FROM SCRATCH (no imported schematics):
  * apex-pvp/maps/structures/<map>.nbt          - placeable structure templates
  * apex-pvp/maps/functions/apex/build_<map>.mcfunction  - /function builders
  * apex-pvp/datapack/...                        - ready-to-drop datapack with both
  * apex-pvp/maps.yml + apex-pvp/gamemodes.yml   - sizes, borders, spawns, rules

Every map has a physical BORDER: bedrock base row, a full-height wall ring
(map-specific block) and a glowstone top ring, plus taller corner pillars.
The mcfunction and the .nbt are generated from the same voxel model, so
they always build identical arenas.

Crystal, anchor and crystal-mace get flat-world rebuilds (crystal_arena,
anchor_arena, crystal_mace_arena): superflat-style - a flat DIRT surface
inside the border over 100 explodable dirt layers with bedrock far below at
the very bottom (no obsidian surface), no plaza, no pillars, no terrain, no
raised blocks anywhere. Flat spawn pads, border walls at least 12 high with
glowstone cap ring. These kits always spawn on FLAT_BEDROCK arenas.

Run (after rebalance_kits.py):  python3 apex-pvp/tools/build_maps.py
"""
import gzip
import hashlib
import pathlib
import random
import struct
import sys

ROOT = pathlib.Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "tools"))
from rebalance_kits import MODES, PROFILES, BASE_CAPS  # noqa: E402

STRUCT_DIR = ROOT / "maps" / "structures"
FUNC_DIR = ROOT / "maps" / "functions" / "apex"
DPACK = ROOT / "datapack" / "data" / "apex"

# ---------------------------------------------------------------- map specs
# size=(x,z) blocks, border_h = wall height above the floor surface block row.
def spec(size=(64, 64), border_h=8, floor="stone_bricks", accent="glowstone",
         wall="deepslate_bricks", center="plaza", trees=0, long_axis=False, depth=0):
    # depth = extra dirt layers buried under the surface (flat-bedrock maps:
    # surface dirt + depth below it = 100 dirt layers over the bedrock base).
    return dict(size=size, border_h=border_h, floor=floor, accent=accent,
                wall=wall, center=center, trees=trees, long_axis=long_axis, depth=depth)

MAP_SPECS = {
    "spear_mace_arena": spec(floor="deepslate_tiles", accent="polished_deepslate", center="wind_pillars"),
    "mace_arena":       spec(floor="deepslate_tiles", accent="polished_deepslate", center="wind_pillars"),
    "sword_arena":      spec(size=(48, 48), border_h=6, center="plaza"),
    "axe_arena":        spec(size=(48, 48), border_h=6, floor="mossy_stone_bricks", center="plaza"),
    "pot_arena":        spec(size=(48, 48), border_h=7, accent="sea_lantern", center="pot_cross"),
    "uhc_arena":        spec(size=(72, 72), floor="grass_block", center="mixed", trees=7),
    "smp_arena":        spec(size=(96, 96), floor="grass_block", center="pillars", trees=8),
    "diasmp_arena":     spec(size=(80, 80), floor="grass_block", center="towers", trees=6),
    "moneysmp_arena":   spec(size=(80, 80), floor="smooth_stone", accent="gold_block", center="town"),
    "nethop_arena":     spec(border_h=9, floor="nether_bricks", accent="glowstone",
                             wall="nether_bricks", center="plaza"),
    "cart_arena":       spec(size=(80, 80), center="cart_cross"),
    "crystal_arena":    spec(border_h=10, floor="dirt", accent="glowstone",
                             wall="obsidian", center="flat", depth=99),
    "anchor_arena":     spec(border_h=10, floor="dirt", accent="glowstone",
                             wall="nether_bricks", center="flat", depth=99),
    "bow_arena":        spec(size=(96, 32), border_h=7, floor="sandstone", center="end_platforms", long_axis=True),
    "crossbow_arena":   spec(size=(96, 32), border_h=7, floor="deepslate_tiles", center="end_platforms", long_axis=True),
    "shield_arena":     spec(size=(48, 48), border_h=7, floor="cobblestone", accent="oak_planks",
                             wall="cobblestone", center="cover"),
    "spear_arena":      spec(floor="deepslate_tiles", accent="polished_deepslate", center="wind_pillars"),
    "mace_only_arena":  spec(floor="deepslate_tiles", accent="polished_deepslate", center="wind_tall"),
    "elytra_arena":     spec(size=(96, 96), border_h=16, floor="polished_deepslate",
                             accent="glowstone", center="platforms"),
    "ocean_arena":      spec(border_h=8, floor="prismarine_bricks", accent="sea_lantern",
                             wall="prismarine_bricks", center="water"),
    "law_hq_arena":     spec(size=(80, 80), border_h=9, accent="iron_block", center="fortress"),
    "law_raid_arena":   spec(size=(80, 80), border_h=8, floor="cobblestone", accent="iron_block",
                             wall="iron_bars", center="cells"),
    "null_army_arena":  spec(size=(80, 80), border_h=9, floor="deepslate_tiles", accent="crying_obsidian",
                             wall="obsidian", center="fortress"),
    "commander_arena":  spec(border_h=9, floor="nether_bricks", accent="glowstone",
                             wall="obsidian", center="boss"),
    "parrot_army_arena": spec(size=(72, 72), border_h=8, floor="grass_block", accent="oak_log",
                              wall="oak_log", center="fortress", trees=8),
    "wemmbu_arena":     spec(border_h=9, floor="end_stone", accent="end_stone_bricks",
                             wall="obsidian", center="wind_pillars"),
    "flame_arena":      spec(border_h=9, floor="netherrack", accent="glowstone",
                             wall="nether_bricks", center="wind_pillars"),
    "mafia_arena":      spec(size=(80, 80), floor="terracotta", accent="gold_block",
                             wall="bricks", center="town"),
    "prison_arena":     spec(size=(72, 72), border_h=8, floor="stone_bricks", accent="iron_block",
                             wall="iron_bars", center="cells"),
    "lifesteal_arena":  spec(floor="grass_block", wall="oak_log", center="plaza", trees=6),
    "forest_arena":     spec(size=(80, 80), border_h=8, floor="grass_block", accent="oak_log",
                             wall="oak_log", center="forest", trees=14),
    "mole_arena":       spec(size=(72, 72), border_h=14, floor="deepslate", accent="glowstone",
                             wall="deepslate_bricks", center="mole_cavern"),
    "sumo_arena":       spec(size=(48, 48), border_h=6, floor="polished_deepslate", accent="glowstone",
                             wall="deepslate_bricks", center="sumo_ring"),
    "boxing_arena":     spec(size=(48, 48), border_h=6, floor="oak_planks", accent="spruce_planks",
                             wall="cobblestone", center="boxing_ring"),
    "iron_arena":       spec(size=(48, 48), border_h=6, floor="iron_block", accent="smooth_stone",
                             wall="stone_bricks", center="plaza"),
    "debuff_arena":     spec(border_h=7, floor="mossy_cobblestone", accent="lime_concrete",
                             wall="mossy_stone_bricks", center="cover"),
    "elytra_pot_arena": spec(size=(96, 96), border_h=16, floor="smooth_stone", accent="sea_lantern",
                             wall="deepslate_bricks", center="platforms"),
    "crystal_mace_arena": spec(border_h=10, floor="dirt", accent="sea_lantern",
                               wall="obsidian", center="flat", depth=99),
    "cart_mace_arena":  spec(size=(80, 80), floor="deepslate_tiles", accent="redstone_block",
                             wall="deepslate_bricks", center="cart_cross"),
    "chaos_arena":      spec(size=(80, 80), border_h=9, floor="blackstone", accent="crying_obsidian",
                             wall="blackstone", center="boss"),
    "tnt_arena":        spec(size=(64, 64), border_h=12, floor="gravel", accent="redstone_block",
                             wall="deepslate_bricks", center="cover"),
    "spear_clip_arena": spec(size=(64, 64), border_h=12, floor="polished_deepslate", accent="glowstone",
                             wall="deepslate_bricks", center="plaza"),
}
DEFAULT_SPEC = spec()

# ---------------------------------------------------------------- voxel model
class Vox:
    def __init__(self):
        self.blocks = {}  # (x,y,z) -> block name (no properties used)

    def set(self, x, y, z, block):
        if block is None:
            self.blocks.pop((x, y, z), None)
        else:
            self.blocks[(x, y, z)] = block

    def box(self, x1, y1, z1, x2, y2, z2, block):
        for x in range(x1, x2 + 1):
            for y in range(y1, y2 + 1):
                for z in range(z1, z2 + 1):
                    self.blocks[(x, y, z)] = block

    def column(self, x, z, y1, y2, block):
        for y in range(y1, y2 + 1):
            self.blocks[(x, y, z)] = block


def build_voxels(map_id, s):
    sx, sz = s["size"]
    bh = s["border_h"]
    cx, cz = sx // 2, sz // 2
    rng = random.Random(int(hashlib.md5(map_id.encode()).hexdigest()[:8], 16))
    v = Vox()
    center = s["center"]
    water = center == "water"
    platforms = center == "platforms"

    # --- base + floor -----------------------------------------------------
    v.box(0, 0, 0, sx - 1, 0, sz - 1, "bedrock")
    if not platforms and center != "sumo_ring":
        v.box(1, 1, 1, sx - 2, 1, sz - 2, s["floor"])
        if center == "mixed":  # UHC: four terrain quadrants
            quads = ["grass_block", "dirt", "stone", "gravel"]
            for i, qb in enumerate(quads):
                qx = (0, cx) if i % 2 == 0 else (cx, sx - 1)
                qz = (0, cz) if i < 2 else (cz, sz - 1)
                v.box(max(1, qx[0]), 1, max(1, qz[0]), min(sx - 2, qx[1] - 1) if i % 2 else min(sx - 2, qx[1]),
                      1, min(sz - 2, qz[1] - 1) if i < 2 else min(sz - 2, qz[1]), qb)
    if water:
        v.box(1, 1, 1, sx - 2, 1, sz - 2, s["floor"])          # prismarine bed
        v.box(1, 2, 1, sx - 2, 2, sz - 2, "water")
        for _ in range(26):                                    # coral patches on the bed
            x, z = rng.randint(3, sx - 4), rng.randint(3, sz - 4)
            v.set(x, 2, z, rng.choice(["tube_coral_block", "brain_coral_block",
                                       "bubble_coral_block", "horn_coral_block"]))

    # --- BORDER (every map): wall ring + glowstone cap + corner pillars --
    wall_top = 1 + bh
    for x in range(sx):
        for z in range(sz):
            if x in (0, sx - 1) or z in (0, sz - 1):
                y_start = 2 if water else 1
                for y in range(y_start, wall_top + 1):
                    v.set(x, y, z, s["wall"])
                v.set(x, wall_top + 1, z, "glowstone")
    corners = [(0, 0), (sx - 1, 0), (0, sz - 1), (sx - 1, sz - 1)]
    for (x, z) in corners:
        for y in range(1, wall_top + 4):
            v.set(x, y, z, s["accent"])
        v.set(x, wall_top + 4, z, "glowstone")

    # --- spawn pads (flat 5x5 accent pads, glowstone marker) -------------
    if center == "sumo_ring":
        spawns = [(cx - 6, cz), (cx + 6, cz)]
    elif s["long_axis"]:
        spawns = [(4, cz), (sx - 5, cz)]
    else:
        spawns = [(4, cz), (sx - 5, cz)]
    pad_y = 3 if water else 1
    for (px, pz) in spawns:
        for dx in range(-2, 3):
            for dz in range(-2, 3):
                v.set(px + dx, pad_y, pz + dz, s["accent"] if (dx or dz) else "glowstone")
        if water:
            for dx in range(-2, 3):
                for dz in range(-2, 3):
                    v.blocks.pop((px + dx, 2, pz + dz), None)  # dry pad above water

    # --- center features ---------------------------------------------------
    def pillars(offsets, h, block=None, cap="glowstone", size=2):
        block = block or s["accent"]
        for (dx, dz) in offsets:
            px, pz = cx + dx, cz + dz
            for x in range(px - size // 2, px - size // 2 + size):
                for z in range(pz - size // 2, pz - size // 2 + size):
                    for y in range(2, 2 + h):
                        v.set(x, y, z, block)
                    v.set(x, 2 + h, z, cap)

    if center == "plaza":
        v.box(cx - 5, 2, cz - 5, cx + 6, 2, cz + 6, s["accent"])
        for (dx, dz) in [(-5, -5), (6, -5), (-5, 6), (6, 6)]:
            v.set(cx + dx, 2, cz + dz, "glowstone")
    elif center == "flat":
        # Flat-world arena (Crystal): superflat-style single layer - the floor
        # box above IS the whole arena. No plaza, no pillars, no terrain, no
        # raised blocks anywhere inside the border. Flat obsidian is the
        # crystal-PvP surface (players place their own obsidian/crystals).
        pass
    elif center == "mole_cavern":
        # Sealed underground cavern: ceiling slab with glowstone lanterns and stalactites,
        # a lava channel across the middle (stone bridges over it), tunnel-able staggered
        # partition walls, full-height rock pillars, lamp-lit ledges, rubble cover and
        # ore-flecked rock throughout. Spawns sit on the west/east pads.
        ceil_y = 1 + bh + 2
        v.box(1, ceil_y, 1, sx - 2, ceil_y, sz - 2, "deepslate_tiles")
        for gx in range(5, sx - 4, 8):
            for gz in range(5, sz - 4, 8):
                v.set(gx, ceil_y, gz, "glowstone")
        for _ in range(16):  # stalactites
            tx, tz = rng.randint(4, sx - 5), rng.randint(4, sz - 5)
            for ty in range(ceil_y - rng.randint(2, 4), ceil_y):
                v.set(tx, ty, tz, "deepslate")
        for _ in range(140):  # floor texture (keeps the lava channel clear)
            ox, oz = rng.randint(8, sx - 9), rng.randint(3, sz - 4)
            if cz - 2 <= oz <= cz + 1:
                continue
            v.set(ox, 1, oz, rng.choice(["dirt", "gravel", "stone", "cobbled_deepslate", "deepslate"]))
        v.box(8, 1, cz - 2, sx - 9, 1, cz + 1, "lava")  # lava channel splits the cavern
        for bx in (cx - 9, cx + 7):  # stone bridges over the channel
            v.box(bx, 1, cz - 2, bx + 2, 1, cz + 1, "stone_bricks")
            v.set(bx + 1, 2, cz - 3, "glowstone")
            v.set(bx + 1, 2, cz + 2, "glowstone")
        for (dx, dz) in [(-18, -12), (18, -12), (-18, 12), (18, 12), (0, -18), (0, 18)]:
            for px in (cx + dx, cx + dx + 1):
                for pz in (cz + dz, cz + dz + 1):
                    v.column(px, pz, 2, ceil_y - 1, "deepslate_bricks")
        def rubble_wall(wx, z1, z2):
            for gz in range(z1, z2 + 1):
                for gy in range(2, 10):
                    r = (gz * 7 + gy * 3) % 17
                    v.set(wx, gy, gz, "stone" if r < 11 else ("dirt" if r < 14 else "gravel"))
        rubble_wall(cx - 10, 3, cz - 6)
        rubble_wall(cx + 10, cz + 6, sz - 4)
        for _ in range(46):  # ore flecks in the partition walls
            wx = rng.choice([cx - 10, cx + 10])
            wz = rng.randint(3, sz - 4)
            v.set(wx, rng.randint(2, 9), wz,
                  rng.choice(["coal_ore", "iron_ore", "iron_ore", "diamond_ore", "redstone_ore", "gold_ore"]))
        for _ in range(30):  # ore flecks in the floor
            ox, oz = rng.randint(8, sx - 9), rng.randint(3, sz - 4)
            if cz - 2 <= oz <= cz + 1:
                continue
            v.set(ox, 1, oz, rng.choice(["coal_ore", "iron_ore", "stone"]))
        for (dx, dz) in [(-24, -20), (24, -20), (-24, 20), (24, 20)]:  # ledges with lamp corners
            lx, lz = cx + dx, cz + dz
            v.box(lx - 3, 4, lz - 2, lx + 2, 4, lz + 1, "deepslate_tiles")
            for (px, pz) in [(lx - 3, lz - 2), (lx + 2, lz - 2), (lx - 3, lz + 1), (lx + 2, lz + 1)]:
                v.column(px, pz, 2, 3, "deepslate_bricks")
                v.set(px, 5, pz, "glowstone")
        for _ in range(36):  # rubble bumps (cover)
            ox, oz = rng.randint(8, sx - 9), rng.randint(3, sz - 4)
            if cz - 3 <= oz <= cz + 2:
                continue
            v.set(ox, 2, oz, rng.choice(["stone", "gravel", "cobbled_deepslate"]))
    elif center == "sumo_ring":
        # Floating disc over the void: no floor, and the bedrock base is cleared
        # away outside the disc + border rim, so falling off the ring is a
        # genuine ring-out (plugin sumo/void-death rules end the round).
        R = 9
        for x in range(cx - R, cx + R + 1):
            for z in range(cz - R, cz + R + 1):
                d2 = (x - cx) ** 2 + (z - cz) ** 2
                if d2 <= R * R:
                    v.set(x, 1, z, s["accent"] if d2 > (R - 1) * (R - 1) else s["floor"])
        v.set(cx - 6, 1, cz, "glowstone")
        v.set(cx + 6, 1, cz, "glowstone")
        for x in range(sx):
            for z in range(sz):
                rim = x < 2 or z < 2 or x > sx - 3 or z > sz - 3
                if not rim and (x - cx) ** 2 + (z - cz) ** 2 > (R + 1) ** 2:
                    v.set(x, 0, z, None)
    elif center == "boxing_ring":
        # Raised square canvas with an accent trim ring and corner posts.
        v.box(cx - 10, 2, cz - 10, cx + 10, 2, cz + 10, s["accent"])
        v.box(cx - 9, 2, cz - 9, cx + 9, 2, cz + 9, s["floor"])
        for (px, pz) in [(cx - 10, cz - 10), (cx + 10, cz - 10), (cx - 10, cz + 10), (cx + 10, cz + 10)]:
            v.column(px, pz, 3, 5, s["accent"])
            v.set(px, 6, pz, "glowstone")
    elif center == "nether":
        v.box(cx - 5, 2, cz - 5, cx + 5, 2, cz + 5, "netherrack")
        for (dx, dz) in [(-5, -5), (5, -5), (-5, 5), (5, 5)]:
            v.set(cx + dx, 2, cz + dz, "glowstone")
        pillars([(-12, -12), (12, -12), (-12, 12), (12, 12)], 8, block="basalt")
    elif center in ("wind_pillars", "wind_tall"):
        h = 12 if center == "wind_tall" else 8
        offs = []
        r = min(sx, sz) // 4
        for dx, dz in [(-r, -r), (r, -r), (-r, r), (r, r), (0, -r), (0, r), (-r, 0), (r, 0)]:
            offs.append((dx, dz))
        pillars(offs, h, size=1)
        v.box(cx - 1, 2, cz - 1, cx + 1, 5, cz + 1, s["accent"])         # centre block
        v.set(cx, 6, cz, "glowstone")
    elif center == "pillars":
        r = min(sx, sz) // 4
        pillars([(-r, -r), (r, -r), (-r, r), (r, r)], 7)
    elif center == "towers":
        for (tx, tz) in [(8, 8), (sx - 9, 8), (8, sz - 9), (sx - 9, sz - 9)]:
            v.box(tx, 2, tz, tx + 2, 10, tz + 2, s["accent"])
            v.box(tx, 11, tz, tx + 2, 11, tz + 2, "glowstone")
    elif center == "boss":
        v.box(cx - 7, 2, cz - 7, cx + 7, 2, cz + 7, s["accent"])
        for (tx, tz) in [(10, 10), (sx - 11, 10), (10, sz - 11), (sx - 11, sz - 11)]:
            v.box(tx, 2, tz, tx + 2, 9, tz + 2, s["accent"])
            v.set(tx + 1, 10, tz + 1, "glowstone")
    elif center == "pot_cross":
        v.box(cx - 1, 2, 2, cx + 1, 2, sz - 3, s["accent"])
        v.box(2, 2, cz - 1, sx - 3, 2, cz + 1, s["accent"])
        v.box(cx - 2, 2, cz - 2, cx + 2, 2, cz + 2, "sea_lantern")
    elif center == "cart_cross":
        v.box(cx - 1, 2, 2, cx + 1, 2, sz - 3, s["accent"])
        v.box(2, 2, cz - 1, sx - 3, 2, cz + 1, s["accent"])
        pillars([(-14, -14), (14, -14), (-14, 14), (14, 14)], 6)
    elif center == "cover":
        for (dx, dz, horiz) in [(-10, -10, True), (10, 10, True), (-10, 10, False), (10, -10, False)]:
            for i in range(-2, 3):
                x, z = (cx + dx + i, cz + dz) if horiz else (cx + dx, cz + dz + i)
                for y in range(2, 5):
                    v.set(x, y, z, s["floor"])
    elif center == "end_platforms":
        for px in (2, sx - 12):
            v.box(px, 2, 3, px + 9, 4, sz - 4, s["floor"])
            v.box(px, 5, 3, px + 9, 5, sz - 4, s["accent"])
        pillars([(0, -8), (0, 8)], 4)
    elif center == "fortress":
        inset = 10
        x1, x2, z1, z2 = inset, sx - 1 - inset, inset, sz - 1 - inset
        for x in range(x1, x2 + 1):
            for z in (z1, z2):
                if abs(x - cx) <= 1:
                    continue
                for y in range(2, 8):
                    v.set(x, y, z, s["wall"])
        for z in range(z1, z2 + 1):
            for x in (x1, x2):
                if abs(z - cz) <= 1:
                    continue
                for y in range(2, 8):
                    v.set(x, y, z, s["wall"])
        for (tx, tz) in [(x1, z1), (x2 - 2, z1), (x1, z2 - 2), (x2 - 2, z2 - 2)]:
            v.box(tx, 2, tz, tx + 2, 10, tz + 2, s["accent"])
            v.set(tx + 1, 11, tz + 1, "glowstone")
    elif center == "cells":
        for fx in (sx // 3, 2 * sx // 3):
            for z in range(2, sz - 2):
                if abs(z - cz) <= 1 or abs(z - sz // 4) <= 1 or abs(z - 3 * sz // 4) <= 1:
                    continue
                for y in range(2, 7):
                    v.set(fx, y, z, s["wall"])
        for fz in (sz // 2,):
            for x in range(2, sx - 2):
                if abs(x - cx) <= 1:
                    continue
                for y in range(2, 7):
                    v.set(x, y, fz, s["wall"])
        pillars([(-16, -16), (16, -16), (-16, 16), (16, 16)], 6, size=1)
    elif center == "town":
        v.box(cx - 6, 2, cz - 6, cx + 6, 2, cz + 6, "smooth_stone")
        v.set(cx, 3, cz, s["accent"])
        spots = [(-18, -14), (14, -16), (-16, 12), (16, 14), (-20, 0), (20, -2)]
        for (dx, dz) in spots:
            px, pz = cx + dx, cz + dz
            if not (4 <= px < sx - 8 and 4 <= pz < sz - 8):
                continue
            for x in range(px, px + 5):
                for z in range(pz, pz + 4):
                    v.set(x, 2, z, s["accent"])
                    v.set(x, 5, z, s["accent"])      # flat roof block
            for x in range(px, px + 5):
                for y in (3, 4):
                    v.set(x, y, pz, s["wall"]); v.set(x, y, pz + 3, s["wall"])
            for z in range(pz, pz + 4):
                for y in (3, 4):
                    v.set(px, y, z, s["wall"]); v.set(px + 4, y, z, s["wall"])
    elif center == "platforms":
        # Sky arena: floating islands over the void, tall border ring still applies.
        def island(ix, iz, half, y):
            v.box(ix - half, y, iz - half, ix + half, y, iz + half, s["floor"])
            v.set(ix, y + 1, iz, "glowstone")
        island(cx, cz, 7, 1)
        island(8, cz, 4, 1); island(sx - 9, cz, 4, 1)
        island(cx, 8, 4, 3); island(cx, sz - 9, 4, 3)
        island(cx - 16, cz - 16, 3, 5); island(cx + 16, cz - 16, 3, 5)
        island(cx - 16, cz + 16, 3, 5); island(cx + 16, cz + 16, 3, 5)
        v.box(cx - 1, 2, cz - 1, cx + 1, 6, cz + 1, s["accent"])         # centre tower stub
    elif center == "forest":
        v.box(cx - 3, 1, cz - 3, cx + 3, 1, cz + 3, "sand")              # pond bed
        v.box(cx - 3, 2, cz - 3, cx + 3, 2, cz + 3, "water")
    elif center == "mixed":
        for _ in range(3):                                               # low hills
            hx, hz = rng.randint(10, sx - 12), rng.randint(10, sz - 12)
            v.box(hx, 2, hz, hx + 3, 2, hz + 3, "stone")
            v.set(hx + 1, 3, hz + 1, "stone")
    # trees (all maps with trees>0)
    placed = 0
    tries = 0
    while placed < s["trees"] and tries < 300:
        tries += 1
        tx, tz = rng.randint(4, sx - 5), rng.randint(4, sz - 5)
        if abs(tx - cx) < 7 and abs(tz - cz) < 7:
            continue
        if any(abs(tx - px) < 5 and abs(tz - pz) < 5 for (px, pz) in spawns):
            continue
        h = rng.randint(4, 6)
        for y in range(2, 2 + h):
            v.set(tx, y, tz, "oak_log")
        for dx in (-1, 0, 1):
            for dz in (-1, 0, 1):
                v.set(tx + dx, 1 + h, tz + dz, "oak_leaves")
                v.set(tx + dx, 2 + h, tz + dz, "oak_leaves")
        v.set(tx, 3 + h, tz, "oak_leaves")
        placed += 1
    depth = s.get("depth", 0)
    if depth:
        # Lift everything above the bedrock base by `depth` and fill the gap
        # with dirt: surface dirt row + `depth` buried rows = depth+1 dirt layers.
        v.blocks = {(x, y + depth if y >= 1 else y, z): block
                    for (x, y, z), block in v.blocks.items()}
        v.box(0, 1, 0, sx - 1, depth, sz - 1, "dirt")
    return v, spawns

# ---------------------------------------------------------------- .nbt writer
def _nbt_string(s):
    b = s.encode("utf-8")
    return struct.pack(">H", len(b)) + b

class NbtWriter:
    def __init__(self):
        self.buf = bytearray()
    def compound_begin(self):
        self.buf.append(10)
    def named(self, tag_type, name, payload):
        self.buf.append(tag_type)
        self.buf += _nbt_string(name)
        self.buf += payload
    def end(self):
        self.buf.append(0)
    def int_payload(self, val):
        return struct.pack(">i", val)
    def string_payload(self, s):
        return _nbt_string(s)
    def int_list_payload(self, vals):
        out = bytearray()
        out.append(3)
        out += struct.pack(">i", len(vals))
        for v in vals:
            out += struct.pack(">i", v)
        return bytes(out)
    def compound_list_payload(self, items):
        out = bytearray()
        out.append(10)
        out += struct.pack(">i", len(items))
        for payload in items:
            out += payload
        return bytes(out)

def write_structure(path, voxels, sx, sz):
    keys = sorted(voxels, key=lambda p: (p[1], p[2], p[0]))
    max_y = max(p[1] for p in voxels)
    palette_names = []
    index = {}
    for p in keys:
        name = voxels[p]
        if name not in index:
            index[name] = len(palette_names)
            palette_names.append(name)
    w = NbtWriter()
    w.compound_begin()
    w.buf += _nbt_string("")  # root name
    w.named(3, "DataVersion", w.int_payload(3953))
    w.named(9, "size", w.int_list_payload([sx, max_y + 1, sz]))
    pal_items = []
    for name in palette_names:
        sub = NbtWriter()
        sub.named(8, "Name", sub.string_payload(name))
        sub.end()
        pal_items.append(bytes(sub.buf))
    w.named(9, "palette", w.compound_list_payload(pal_items))
    block_items = []
    for p in keys:
        sub = NbtWriter()
        sub.named(9, "pos", sub.int_list_payload(list(p)))
        sub.named(3, "state", sub.int_payload(index[voxels[p]]))
        sub.end()
        block_items.append(bytes(sub.buf))
    w.named(9, "blocks", w.compound_list_payload(block_items))
    # entities: empty list of compounds
    empty = bytes([10]) + struct.pack(">i", 0)
    w.named(9, "entities", empty)
    w.end()
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(gzip.compress(bytes(w.buf), mtime=0))

# ---------------------------------------------------------------- mcfunction
def mcfunction_lines(voxels, map_id, s, spawns):
    sx, sz = s["size"]
    spawn_y = 2 + s.get("depth", 0)
    lines = [
        f"# ApexPvP v2 map: {map_id}",
        f"# Size {sx}x{sz}, border wall {s['wall']} height {s['border_h']} + glowstone cap ring.",
        f"# Run this standing at the map origin corner (build_all.mcfunction spaces maps 256 apart).",
        f"# Spawn A offset: ~{spawns[0][0]} ~{spawn_y} ~{spawns[0][1]}   Spawn B offset: ~{spawns[1][0]} ~{spawn_y} ~{spawns[1][1]}",
    ]
    by_y_block = {}
    for (x, y, z), block in voxels.items():
        if block == "air":
            continue
        by_y_block.setdefault((y, block), set()).add((x, z))
    fills = []
    for (y, block), cells in sorted(by_y_block.items()):
        rows = {}
        for (x, z) in cells:
            rows.setdefault(z, []).append(x)
        runs = {}  # (x1,x2) -> [z1,z2]
        for z in sorted(rows):
            xs = sorted(rows[z])
            start = prev = xs[0]
            row_runs = []
            for x in xs[1:]:
                if x == prev + 1:
                    prev = x
                else:
                    row_runs.append((start, prev)); start = prev = x
            row_runs.append((start, prev))
            for (x1, x2) in row_runs:
                key = (x1, x2)
                if key in runs and runs[key][1] == z - 1:
                    runs[key][1] = z
                else:
                    runs[key] = [z, z]
        for (x1, x2), (z1, z2) in runs.items():
            fills.append((y, z1, x1, x2, z2, block))
    fills.sort()
    def t(v):
        return "~" if v == 0 else f"~{v}"
    for (y, z1, x1, x2, z2, block) in fills:
        lines.append(f"fill {t(x1)} {t(y)} {t(z1)} {t(x2)} {t(y)} {t(z2)} {block}")
    lines.append(f'tellraw @s {{"text":"[ApexPvP] {map_id} built ({sx}x{sz}, border {s["border_h"]})","color":"gold"}}')
    return lines

# ---------------------------------------------------------------- main
def main():
    # Real borders everywhere: walls at least 12 high (sumo keeps its low rim - the disc is its border).
    for sp in MAP_SPECS.values():
        if sp["center"] != "sumo_ring":
            sp["border_h"] = max(sp["border_h"], 12)
    STRUCT_DIR.mkdir(parents=True, exist_ok=True)
    FUNC_DIR.mkdir(parents=True, exist_ok=True)
    (DPACK / "function").mkdir(parents=True, exist_ok=True)
    (DPACK / "structure").mkdir(parents=True, exist_ok=True)
    maps_yaml = ["# ApexPvP v2 maps - generated by tools/build_maps.py",
                 "# Coordinates are offsets from the map origin corner (the corner you stand on",
                 "# when running the build function). Spawn offsets are per-map (flat-bedrock maps bury 100 dirt layers over bedrock).",
                 "maps:"]
    gamemodes_yaml = ["# ApexPvP v2 gamemodes - generated by tools/build_maps.py",
                      "# kit = slot-JSON file from kits/ (same format as KIts.zip).",
                      "# map = structure/function id from maps/. border_size = worldborder diameter",
                      "# (for rectangular bow/crossbow arenas the physical border walls are the hard limit).",
                      "gamemodes:"]
    build_all = ["# ApexPvP v2: builds every map in a row, 256 blocks apart, from your position.",
                 "# Stand at the first map origin (clear/flat area), then run: /function apex:build_all"]
    for idx, (mode_id, display, source, profile, map_id, players, status) in enumerate(MODES):
        s = MAP_SPECS.get(map_id, DEFAULT_SPEC)
        sx, sz = s["size"]
        voxels, spawns = build_voxels(map_id, s)
        # structure template
        write_structure(STRUCT_DIR / f"{map_id}.nbt", voxels.blocks, sx, sz)
        (DPACK / "structure" / f"{map_id}.nbt").write_bytes(
            (STRUCT_DIR / f"{map_id}.nbt").read_bytes())
        # mcfunction (standalone + datapack copy)
        lines = mcfunction_lines(voxels.blocks, map_id, s, spawns)
        text = "\n".join(lines) + "\n"
        (FUNC_DIR / f"build_{map_id}.mcfunction").write_text(text)
        (DPACK / "function" / f"build_{map_id}.mcfunction").write_text(text)
        build_all.append(f"execute positioned ~{idx * 256} ~ ~ run function apex:build_{map_id}")
        # maps.yml entry
        spawn_y = 2 + s.get("depth", 0)
        maps_yaml += [
            f"  {map_id}:",
            f"    gamemode: {mode_id}",
            f"    display: \"{display}\"",
            f"    size: \"{sx}x{sz}\"",
            f"    border_size: {max(sx, sz)}",
            f"    border_height: {s['border_h']}",
            f"    border_wall: {s['wall']}",
            f"    floor: {s['floor']}",
            f"    center_feature: {s['center']}",
            f"    spawn_a: \"~{spawns[0][0]} ~{spawn_y} ~{spawns[0][1]}\"",
            f"    spawn_b: \"~{spawns[1][0]} ~{spawn_y} ~{spawns[1][1]}\"",
            f"    structure: apex:{map_id}",
            f"    build_function: apex:build_{map_id}",
        ]
        # gamemodes.yml entry
        prof = PROFILES[profile]
        caps = dict(BASE_CAPS); caps.update(prof.get("caps", {}))
        pot_note = ", ".join(f"{k}x{v}" for k, v in sorted(prof.get("pots_exact", {}).items())) or "source-capped"
        gamemodes_yaml += [
            f"  {mode_id}:",
            f"    display: \"{display}\"",
            f"    status: {status}",
            f"    players: \"{players}\"",
            f"    kit: kits/{mode_id}.json",
            f"    source_kit: \"{source}\"",
            f"    map: {map_id}",
            f"    border_size: {max(sx, sz)}",
            f"    border_height: {s['border_h']}",
            "    rules:",
            "      egaps: none",
            f"      totem_cap: {prof.get('totem_cap', 2)}",
            f"      golden_apple_cap: {caps.get('minecraft:golden_apple', 32)}",
            f"      ender_pearl_cap: {caps.get('minecraft:ender_pearl', 32)}",
            f"      wind_charge_cap: {caps.get('minecraft:wind_charge', 32)}",
            f"      splash_pots: \"{pot_note}\"",
        ]
        print(f"{map_id:22s} {sx}x{sz:<3d} border_h={s['border_h']:<2d} blocks={len(voxels.blocks):6d} fills={len(lines)-5}")
    (FUNC_DIR / "build_all.mcfunction").write_text("\n".join(build_all) + "\n")
    (DPACK / "function" / "build_all.mcfunction").write_text("\n".join(build_all) + "\n")
    load_lines = [
        "# ApexPvP v2 datapack loaded.",
        'tellraw @s {"text":"[ApexPvP v2] Maps datapack loaded. Run /function apex:build_all (stand on flat ground at the first map origin) or /function apex:build_<map>. Structures: /place template apex:<map> ~ ~ ~","color":"gold"}',
    ]
    (DPACK / "function" / "load.mcfunction").write_text("\n".join(load_lines) + "\n")
    (ROOT / "datapack" / "pack.mcmeta").write_text(
        '{"pack":{"pack_format":48,"description":"ApexPvP v2 maps (%d bordered arenas, crystal rebuilt)"}}' % len(MODES) + "\n")
    (ROOT / "maps.yml").write_text("\n".join(maps_yaml) + "\n")
    (ROOT / "gamemodes.yml").write_text("\n".join(gamemodes_yaml) + "\n")
    print(f"\nWrote {len(MODES)} maps (structures + functions + datapack), maps.yml, gamemodes.yml")
    return 0

if __name__ == "__main__":
    raise SystemExit(main())
