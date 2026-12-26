"""Custom ApexPvP trap arena: redstone contraptions you can play (and fall for).

Layout (96x96, FLAT_BEDROCK pool): solid base (bedrock + stone + dirt + grass),
a lava moat ring around a raised centre island, and four working traps:

* **Centre TNT plate** — stepping on the island's pressure plate sends a
  delayed signal down a hidden shaft and ignites the TNT ring under the
  island (two 4-tick repeaters ≈ 0.8 s fuse).
* **Crusher alcoves** (north/south) — a cobweb entry slows you onto a plate;
  sticky pistons slam stone blocks in from both walls while you stand there.
* **East lava pit** — a plate shifts a row of floor tiles one cell east with
  pistons, opening the west column over lava (one-way, per round).
* **West drawbridge** — a lever extends a plank piston across a lava channel
  (flip it back to retract).

Plus decor that plays: alcove warning lamps wired to the crusher plates,
beacon lamps on the watchtowers, cobweb pits in the island corners, and a
secret bunker room under the island (ladder by the NW rim, crafting corner).

All redstone blockstates (dust connections, piston facings, repeater facing/
delay) are set explicitly so the circuit is correct the moment the schematic
is pasted — no reliance on block updates. Block-entity features (dispenser
contents etc.) are deliberately avoided: they don't survive a paste.

Exported as a bundled ApexPvP template (``trap_arena`` / FLAT_BEDROCK) and
selectable via ``/map`` and the queue dialogs. Regenerate with
``mcforge/make_apexpvp_maps.py``.
"""

from __future__ import annotations

import random
from typing import Dict, List, Tuple

from .core.blockstates import solve_blockstates
from .core.grid import BS, BuildCanvas, Region, bs, parse_bs

_BS_CACHE: Dict[str, BS] = {}


def _B(text: str) -> BS:
    got = _BS_CACHE.get(text)
    if got is None:
        got = bs(text)
        _BS_CACHE[text] = got
    return got


N = 96
C = 48  # centre coordinate
SURFACE = 10

_DIR = {(1, 0): "east", (-1, 0): "west", (0, 1): "south", (0, -1): "north"}


class _TrapBuilder:
    def __init__(self, region: Region, rng: random.Random):
        self.r = region
        self.rng = rng
        self.redstone: List[Tuple[Tuple[int, int, int], BS]] = []  # re-applied after the solver

    def set(self, x, y, z, mat):
        self.r.set(x, y, z, _B(mat))

    def put(self, x, y, z, state: BS):
        self.r.set(x, y, z, state)
        self.redstone.append(((x, y, z), state))

    # ------------------------------------------------------------- redstone kit

    def wire(self, items, taps=()):
        """Place a wire run. items: ('dust', x, y, z) or ('rep', x, y, z, facing, delay).

        Dust connections are computed from the run geometry (same-level = side,
        stepping down = down, stepping up = up) and merged with any dust already
        placed, so branching runs compose. ``taps`` adds side connections from a
        dust cell toward a mechanism block (piston rear, TNT, ...)."""
        pts = [(it[1], it[2], it[3]) for it in items]
        for idx, it in enumerate(items):
            if it[0] == "rep":
                _, x, y, z, facing, delay = it
                self.put(x, y, z, parse_bs(
                    f"minecraft:repeater[delay={delay},facing={facing},locked=false,powered=false]"))
                continue
            _, x, y, z = it
            props = {"north": "none", "south": "none", "east": "none", "west": "none", "power": "0"}
            existing = self.r.get(x, y, z)
            if existing is not None and existing.name.endswith(":redstone_wire"):
                props.update(dict(existing.props))
            for j in (idx - 1, idx + 1):
                if not (0 <= j < len(pts)):
                    continue
                dx, dy, dz = pts[j][0] - x, pts[j][1] - y, pts[j][2] - z
                d = _DIR.get((dx, dz))
                if d is None:
                    continue
                props[d] = "side" if dy == 0 else ("up" if dy > 0 else "down")
            arg = ",".join(f"{k}={v}" for k, v in sorted(props.items()))
            self.put(x, y, z, parse_bs(f"minecraft:redstone_wire[{arg}]"))
        for (x, y, z), d in taps:
            cur = self.r.get(x, y, z)
            props = dict(cur.props)
            props[d] = "side"
            arg = ",".join(f"{k}={v}" for k, v in sorted(props.items()))
            self.put(x, y, z, parse_bs(f"minecraft:redstone_wire[{arg}]"))

    def piston(self, x, y, z, facing, sticky=True):
        name = "sticky_piston" if sticky else "piston"
        self.put(x, y, z, parse_bs(f"minecraft:{name}[extended=false,facing={facing}]"))

    # ------------------------------------------------------------- base

    def base(self):
        r, rng = self.r, self.rng
        for z in range(N):
            for x in range(N):
                r.set(x, 0, z, _B("bedrock"))
                for y in range(1, 9):
                    r.set(x, y, z, _B("stone"))
                r.set(x, 9, z, _B("dirt"))
                r.set(x, SURFACE, z, _B("dirt" if rng.random() < 0.10 else "grass_block"))
        # stone-brick cross paths (carves/features overwrite where they land)
        for z in range(47, 50):
            for x in range(N):
                self.set(x, SURFACE, z, "stone_bricks")
        for x in range(47, 50):
            for z in range(N):
                self.set(x, SURFACE, z, "stone_bricks")

    def island_and_moat(self):
        r = self.r

        def cheb(x, z):
            return max(abs(x - C), abs(z - C))

        for z in range(N):
            for x in range(N):
                d = cheb(x, z)
                if 17 <= d <= 21:  # lava moat ring
                    r.set(x, SURFACE, z, _B("air"))
                    r.set(x, 9, z, _B("air"))
                    r.set(x, 8, z, _B("lava"))
                elif d <= 16:  # raised centre island
                    if d == 16:
                        for y in (11, 12):
                            r.set(x, y, z, _B("stone_bricks"))
                    else:
                        for y in (11, 12):
                            r.set(x, y, z, _B("air"))
                    r.set(x, 13, z, _B("stone_bricks"))
        for cx, cz in ((C - 16, C - 16), (C + 16, C - 16), (C - 16, C + 16), (C + 16, C + 16)):
            r.set(cx, 13, cz, _B("glowstone"))
        # bridges on the four sides (deck y12, one step at the outer end)
        for side in range(4):
            for across in (C - 1, C, C + 1):
                for d in range(17, 23):
                    y = 11 if d == 22 else 12
                    x, z = self._side_xy(side, d, across)
                    r.set(x, y, z, _B("oak_planks"))
            for d in range(17, 23):
                for across in (C - 2, C + 2):
                    x, z = self._side_xy(side, d, across)
                    r.set(x, 13, z, _B("oak_fence"))

    @staticmethod
    def _side_xy(side, d, across):
        if side == 0:    # west
            return C - d, across
        if side == 1:    # east
            return C + d, across
        if side == 2:    # north
            return across, C - d
        return across, C + d  # south

    # ------------------------------------------------------------- centre TNT trap

    def centre_trap(self):
        r = self.r
        # TNT ring (Chebyshev == 3) under the island at y9
        for dx in range(-3, 4):
            for dz in range(-3, 4):
                if max(abs(dx), abs(dz)) == 3:
                    r.set(C + dx, 9, C + dz, _B("tnt"))
        # supports for the descending shaft dust
        for pos in ((49, 12, 55), (49, 11, 56)):
            r.set(*pos, _B("stone"))
        # carve shaft cells through the island slab/interior
        for pos in ((49, 13, 55), (49, 10, 58), (49, 13, 56), (49, 10, 59)):
            r.set(*pos, _B("air"))
        # plate + top run south, repeater delay, shaft down, bottom run north
        self.put(C, 14, C, _B("stone_pressure_plate"))
        items = [("dust", 49, 14, C),
                 ("dust", 49, 14, 49),
                 ("rep", 49, 14, 50, "south", 4),
                 ("dust", 49, 14, 51), ("dust", 49, 14, 52), ("dust", 49, 14, 53), ("dust", 49, 14, 54),
                 ("dust", 49, 13, 55), ("dust", 49, 12, 56), ("dust", 49, 11, 57), ("dust", 49, 10, 58),
                 ("dust", 49, 9, 59), ("dust", 48, 9, 59), ("dust", 47, 9, 59),
                 ("dust", 47, 9, 58), ("dust", 47, 9, 57), ("dust", 47, 9, 56), ("dust", 47, 9, 55),
                 ("rep", 47, 9, 54, "north", 4),
                 ("dust", 47, 9, 53), ("dust", 47, 9, 52)]
        self.wire(items, taps=[((47, 9, 52), "north")])
        self.wire([("dust", 47, 9, 52), ("dust", 46, 9, 52)], taps=[((46, 9, 52), "north")])

    # ------------------------------------------------------------- crusher alcoves

    def alcove(self, north: bool):
        r = self.r
        mz = (lambda z: z) if north else (lambda z: 95 - z)
        back, opening = mz(6), mz(12)
        zlo, zhi = min(back, opening), max(back, opening)
        for x in range(43, 54):
            for y in (11, 12, 13):
                r.set(x, y, back, _B("stone_bricks"))
            r.set(x, 14, opening, _B("stone_bricks"))  # header over the opening
        for x in (43, 53):
            for z in range(zlo, zhi + 1):
                for y in (11, 12, 13):
                    r.set(x, y, z, _B("stone_bricks"))
        for x in range(43, 54):
            for z in range(zlo, zhi + 1):
                r.set(x, 14, z, _B("stone_bricks"))
        zrow, zplate = mz(9), mz(10)
        # pistons slamming in from both walls at floor level, blocks attached
        self.piston(44, 11, zplate, "east")
        r.set(45, 11, zplate, _B("stone"))
        self.piston(52, 11, zplate, "west")
        r.set(51, 11, zplate, _B("stone"))
        # cobweb entry mat + plate
        for x in range(46, 51):
            r.set(x, 11, mz(11), _B("cobweb"))
        r.set(C, 11, mz(12), _B("cobweb"))
        self.put(C, 11, zplate, _B("stone_pressure_plate"))
        # floor dust row behind the plate, tapped into both piston rears
        items = [("dust", x, 11, zrow) for x in range(44, 53)]
        self.wire(items, taps=[((44, 11, zrow), "south" if north else "north"),
                               ((52, 11, zrow), "south" if north else "north"),
                               ((C, 11, zrow), "south" if north else "north")])
        # warning lamp in the back wall, lit by the same plate circuit
        zstep, zlamp = mz(7), back
        r.set(C, 11, zstep, _B("stone"))
        self.wire([("dust", C, 11, zrow), ("dust", C, 11, mz(8)), ("dust", C, 12, zstep)],
                  taps=[((C, 12, zstep), "north" if north else "south")])
        r.set(C, 12, zlamp, _B("redstone_lamp"))

    # ------------------------------------------------------------- east lava pit

    def lava_pit(self):
        r = self.r
        # trench with the dust row (x73), pistons embedded at x74, tiles x75-78, open slot x79.
        # (Kept east of the moat ring — the bank starts at x70 — so plate/dust sit on solid ground.)
        for z in range(45, 52):
            for x in range(75, 80):
                r.set(x, SURFACE, z, _B("air"))
                r.set(x, 9, z, _B("air"))
                r.set(x, 8, z, _B("lava"))
            for x in range(75, 79):
                r.set(x, SURFACE, z, _B("stone_bricks"))
            self.piston(74, SURFACE, z, "east")
            r.set(73, 9, z, _B("stone"))
        r.set(73, SURFACE, 47, _B("air"))  # trench entry step-down
        r.set(73, SURFACE, 48, _B("air"))
        self.put(72, 11, 48, _B("stone_pressure_plate"))
        items = [("dust", 72, 11, 47), ("dust", 73, SURFACE, 47)]
        items += [("dust", 73, SURFACE, z) for z in range(47, 52)]
        self.wire(items, taps=[((73, SURFACE, z), "east") for z in range(47, 52)])
        self.wire([("dust", 73, SURFACE, 47), ("dust", 73, SURFACE, 46), ("dust", 73, SURFACE, 45)],
                  taps=[((73, SURFACE, 46), "east"), ((73, SURFACE, 45), "east")])

    # ------------------------------------------------------------- west drawbridge

    def drawbridge(self):
        r = self.r
        for z in range(44, 53):
            for x in range(16, 21):
                r.set(x, SURFACE, z, _B("air"))
                r.set(x, 9, z, _B("air"))
                r.set(x, 8, z, _B("lava"))
        for z in (47, 49):  # fixed side lanes
            for x in range(16, 21):
                r.set(x, SURFACE, z, _B("oak_planks"))
        for x in (16, 17):  # centre lane stubs; x18-19 stay open (the gap)
            r.set(x, SURFACE, 48, _B("oak_planks"))
        r.set(20, SURFACE, 48, _B("oak_planks"))  # plank attached to the piston
        self.piston(21, SURFACE, 48, "west")
        # lever trench south of the bridge
        for x in (21, 22, 23):
            r.set(x, SURFACE, 46, _B("air"))
            r.set(x, 9, 46, _B("stone"))
        r.set(21, SURFACE, 47, _B("air"))
        r.set(21, 9, 47, _B("stone"))
        r.set(24, SURFACE, 46, _B("stone_bricks"))
        self.put(24, 11, 46, parse_bs("minecraft:lever[face=floor,facing=west,powered=false]"))
        self.wire([("rep", 23, SURFACE, 46, "west", 1),
                   ("dust", 22, SURFACE, 46), ("dust", 21, SURFACE, 46),
                   ("rep", 21, SURFACE, 47, "south", 1)],
                  taps=[((21, SURFACE, 46), "south")] if False else [])

    # ------------------------------------------------------------- decor

    def decor(self):
        r = self.r
        # obsidian border with glowstone crest
        for i in range(1, 95):
            for x, z in ((1, i), (94, i), (i, 1), (i, 94)):
                for y in (11, 12, 13):
                    r.set(x, y, z, _B("obsidian"))
        for i in range(1, 95, 8):
            for x, z in ((1, i), (94, i), (i, 1), (i, 94)):
                r.set(x, 14, z, _B("glowstone"))
        for x, z in ((1, 1), (1, 94), (94, 1), (94, 94)):
            r.set(x, 14, z, _B("glowstone"))
        # corner watchtowers
        for cx, cz in ((8, 8), (87, 8), (8, 87), (87, 87)):
            for dx in range(-2, 3):
                for dz in range(-2, 3):
                    for y in range(11, 19):
                        r.set(cx + dx, y, cz + dz, _B("stone_bricks"))
                    if abs(dx) == 2 or abs(dz) == 2:
                        r.set(cx + dx, 19, cz + dz, _B("stone_bricks"))
            r.set(cx, 19, cz, parse_bs("minecraft:redstone_lamp[lit=true]"))
        # lamp posts on the island corners (over the flat glowstone caps)
        for cx, cz in ((C - 16, C - 16), (C + 16, C - 16), (C - 16, C + 16), (C + 16, C + 16)):
            r.set(cx, 14, cz, _B("spruce_log"))
            r.set(cx, 15, cz, _B("glowstone"))
        # spawn lamp posts
        for x in (12, 83):
            r.set(x, 11, 48, _B("spruce_log"))
            r.set(x, 12, 48, _B("spruce_log"))
            r.set(x, 13, 48, _B("glowstone"))


    # ------------------------------------------------------------- island secrets

    def island_secrets(self):
        r = self.r
        # cobweb pits in two island corners: slab carved out, cobweb over a stone floor
        for ox, oz in ((33, 33), (61, 61)):
            for dx in (0, 1):
                for dz in (0, 1):
                    r.set(ox + dx, 13, oz + dz, _B("air"))  # hole in the island slab
                    r.set(ox + dx, 12, oz + dz, _B("cobweb"))
                    r.set(ox + dx, 11, oz + dz, _B("stone"))  # 1-deep pit: jumpable, just slow
        # secret bunker under the island (NW interior): ladder shaft against the rim wall
        for y in (11, 12):
            r.set(33, y, 38, _B("stone_bricks"))
        for y in (11, 12, 13):
            r.set(34, y, 38, parse_bs("minecraft:ladder[facing=west,waterlogged=false]"))
        r.set(38, 11, 38, parse_bs("minecraft:redstone_lamp[lit=true]"))
        r.set(37, 11, 39, _B("crafting_table"))
        r.set(39, 11, 39, _B("furnace"))
        r.set(38, 11, 40, _B("spruce_planks"))


def build_trap_map(seed: int = 4242) -> BuildCanvas:
    """The trap arena: solid base, lava moat, island, and four working redstone traps."""
    region = Region("trap_arena")
    b = _TrapBuilder(region, random.Random(seed))
    b.base()
    b.island_and_moat()
    b.centre_trap()
    b.alcove(north=True)
    b.alcove(north=False)
    b.lava_pit()
    b.drawbridge()
    b.decor()
    b.island_secrets()
    solve_blockstates(region)
    for pos, state in b.redstone:  # solver must not clobber deliberate redstone states
        region.set(*pos, state)
    canvas = BuildCanvas()
    canvas.add(region)
    return canvas
