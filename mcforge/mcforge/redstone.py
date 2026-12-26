"""Redstone intelligence for mcforge: signal simulation, validation, machines.

mcforge used to place redstone-looking blocks decoratively. This module makes
it *understand* redstone:

* **Signal simulation** — seeds power sources (redstone blocks, torches with
  inversion, levers, observers, repeaters refreshing to 15, comparators in
  compare/subtract mode, container reads), propagates dust with -1 per step
  (including step-up/step-down rules), tracks strong vs weak power, and
  iterates torches/repeaters/comparators to a fixed point.
* **Validation rules** (structured diagnostics with repair suggestions):
  A. support/attachment integrity (dust, repeaters, torches, levers pop off
     without a valid support),
  B. signal decay (wires dying before reaching a mechanism),
  C. piston push-limit + slime/honey adhesion graph (immovable blocks,
     >12 block chains, fragile blocks in the path),
  D. Java quasi-connectivity audit (floating BUD states),
  E. tileable-slice cross-talk (parallel wires above strength 3 bleeding
     into neighbours).
* **Machine library** — coordinate-mapped sub-circuit primitives with named
  input/output ports (NOT/AND/OR/XOR gates, RS NOR latch, copper-bulb
  T flip-flop, repeater clock, observer clock, Etho hopper clock, impulse
  item sorter, auto-crafter, dropper elevator, 2-way flying machine) and
  composite machines assembled from them (multi-sorter storage factory).

Static-analysis simplifications (documented, deterministic): momentary
sources (buttons, observers) are treated as on; comparator container reads
assume a nominal filter fill (signal 2, switchable per block name);
repeater locking is not modelled; the crafter's disabled slots and hopper
filter contents are recorded in machine metadata (schematics from mcforge
carry no tile-entity item data).
"""

from __future__ import annotations

from collections import deque
from typing import Dict, List, Optional, Tuple

from .core.blockstates import DIRS as DIRS2, is_full_cube
from .core.grid import BS, BuildCanvas, Region, bs

Pos = Tuple[int, int, int]

DIRS3: Dict[str, Pos] = {
    "north": (0, 0, -1), "south": (0, 0, 1), "east": (1, 0, 0), "west": (-1, 0, 0),
    "up": (0, 1, 0), "down": (0, -1, 0),
}
OPP3 = {"north": "south", "south": "north", "east": "west", "west": "east",
        "up": "down", "down": "up"}
CW = {"north": "east", "east": "south", "south": "west", "west": "north"}
NB6 = [(1, 0, 0), (-1, 0, 0), (0, 1, 0), (0, -1, 0), (0, 0, 1), (0, 0, -1)]
H4 = [(1, 0), (-1, 0), (0, 1), (0, -1)]

def _short(name: str) -> str:
    return name.rsplit(":", 1)[-1]

def _add(p: Pos, d: Pos) -> Pos:
    return (p[0] + d[0], p[1] + d[1], p[2] + d[2])

def _at(p: Pos, d: Pos, k: int = 1) -> Pos:
    return (p[0] + d[0] * k, p[1] + d[1] * k, p[2] + d[2] * k)

# --------------------------------------------------------------------- knowledge

KNOWLEDGE = {
    "signal_range": "0 (off) to 15 (full); dust loses 1 per step; repeaters/comparators refresh to 15",
    "redstone_tick": "1 redstone tick = 2 game ticks = 0.1s at 20 TPS",
    "strong_vs_weak": "sources/repeaters/comparators/torches strongly power solid blocks (which then power adjacent dust at 15); dust only weakly powers blocks (powers mechanisms but cannot re-power dust)",
    "repeater": "one-way diode, refreshes to 15, delay 1-4 redstone ticks, lockable by a powered side repeater",
    "comparator": "compare mode: output rear if rear>=max(side) else 0; subtract mode (lit front torch): rear-max(side); reads containers (fill 1-15)",
    "hopper_rate": "1 item per 4 game ticks (2.5/s); any power locks it",
    "sorter_filter": "41 target items + 4 renamed/non-stackable placeholders in the filter hopper -> comparator baseline 2, one target item -> 3 unlocks the hopper below",
    "piston_limit": "max 12 blocks pushed/pulled; obsidian/bedrock/block entities immovable; slime<->honey do not stick to each other",
    "quasi_connectivity": "Java: pistons/droppers/dispensers also react to power above them (BUD); a 1-tick sticky-piston pulse spits its block",
    "observer": "emits a 1-redstone-tick pulse when the block in front changes state",
    "copper_bulb": "toggles lit on each rising edge; comparator reads lit as a strong signal",
    "crafter": "crafts on pulse from its 3x3 grid; comparator output = occupied or disabled slots",
    "clock_periods": "repeater loop 1-16 rt; observer face-to-face ~2 gt pulse; Etho hopper clock 0.8s per item in the stack",
}

# --------------------------------------------------------------------- block classes

IMMovable = {
    "obsidian", "bedrock", "crying_obsidian", "reinforced_deepslate", "barrier",
    "chest", "trapped_chest", "barrel", "hopper", "furnace", "blast_furnace",
    "smoker", "dispenser", "dropper", "crafter", "brewing_stand", "lectern",
    "enchanting_table", "moving_piston", "piston_head", "end_portal_frame",
    "anvil", "chipped_anvil", "damaged_anvil", "ender_chest", "shulker_box",
}
CONTAINERS = {
    "chest", "trapped_chest", "barrel", "hopper", "furnace", "blast_furnace",
    "smoker", "dispenser", "dropper", "crafter", "brewing_stand", "lectern",
    "composter", "smoker", "chiseled_bookshelf", "shulker_box", "ender_chest",
}
QC_SENSITIVE = {"piston", "sticky_piston", "dropper", "dispenser"}
ACTUATORS = QC_SENSITIVE | {"redstone_lamp", "crafter", "note_block"}
FRAGILE = {"redstone_wire", "redstone_torch", "redstone_wall_torch", "lever",
           "repeater", "comparator", "rail", "powered_rail",
           "detector_rail", "activator_rail", "stone_pressure_plate",
           "oak_pressure_plate", "light_weighted_pressure_plate",
           "heavy_weighted_pressure_plate", "stone_button", "oak_button"}
FLOOR_COMPONENTS = {"redstone_wire", "repeater", "comparator",
                    "stone_pressure_plate", "oak_pressure_plate",
                    "light_weighted_pressure_plate", "heavy_weighted_pressure_plate",
                    "rail", "powered_rail", "detector_rail", "activator_rail"}
UPDATE_SOURCES = {"redstone_wire", "repeater", "comparator", "observer",
                  "note_block", "piston", "sticky_piston", "moving_piston"}
_TRANSPARENT_ALWAYS = {"glowstone", "sea_lantern", "leaves", "oak_leaves"}


def _is_transparent(state: Optional[BS]) -> bool:
    if state is None:
        return True
    s = _short(state.name)
    if s in _TRANSPARENT_ALWAYS or s.endswith("_leaves") or s.endswith("_glass"):
        return True
    if s.endswith("_slab") and state.prop("type") == "top":
        return True
    return not is_full_cube(state)


def _is_support(state: Optional[BS]) -> bool:
    if state is None:
        return False
    s = _short(state.name)
    if is_full_cube(state):
        return True
    if s.endswith("_slab") and state.prop("type") == "top":
        return True
    if s.endswith("_stairs") and state.prop("half") == "top":
        return True
    return False


def _solid(state: Optional[BS]) -> bool:
    """Full opaque cube that can hold strong/weak power."""
    if state is None:
        return False
    s = _short(state.name)
    if s in _TRANSPARENT_ALWAYS or s.endswith("_leaves") or s.endswith("_glass"):
        return False
    if s.endswith("_slab"):
        return False
    return is_full_cube(state)


# --------------------------------------------------------------------- signal sim

class _Sim:
    def __init__(self, grid: Dict[Pos, BS]):
        self.grid = grid
        self.wire: Dict[Pos, int] = {}
        self.weak: Dict[Pos, int] = {}
        self.strong: set = set()
        self.torch_on: Dict[Pos, bool] = {}
        for p, b in grid.items():
            if _short(b.name) in ("redstone_torch", "redstone_wall_torch"):
                self.torch_on[p] = True

    # -- helpers ------------------------------------------------------------
    def _name(self, p: Pos) -> str:
        b = self.grid.get(p)
        return _short(b.name) if b else ""

    def _dust_seed_below(self, p: Pos) -> bool:
        return self._name((p[0], p[1] - 1, p[2])) == "redstone_wire"

    def read_cell(self, p: Pos) -> int:
        """Signal a device reads from cell p (dust/strong/weak/source).
        During a pass this merges current-pass seeds with last-pass state so
        repeaters/comparators downstream of dust can fire."""
        b = self.grid.get(p)
        if b is None:
            return 0
        s = _short(b.name)
        if s == "redstone_wire":
            return max(self.wire.get(p, 0), getattr(self, "_pw", {}).get(p, 0))
        if s == "redstone_block":
            return 15
        if s in ("redstone_torch", "redstone_wall_torch") and self.torch_on.get(p):
            return 15
        if p in self.strong or p in getattr(self, "_ps", set()):
            return 15
        return max(self.weak.get(p, 0), getattr(self, "_pwk", {}).get(p, 0))

    def _rear_side(self, p: Pos, b: BS):
        facing = b.prop("facing", "north") or "north"
        f = DIRS3.get(facing, (0, 0, -1))
        rear = _at(p, f, -1)
        sides = []
        for name, d in DIRS3.items():
            if d[0] != 0 or d[2] != 0:
                if name not in (facing, OPP3[facing]):
                    sides.append(_add(p, d))
        return rear, sides, f

    def _comparator_out(self, p: Pos, b: BS) -> int:
        rear, sides, _ = self._rear_side(p, b)
        rb = self.grid.get(rear)
        if rb is not None and _short(rb.name) == "copper_bulb":
            rear_v = 15 if rb.prop("lit") == "true" else 0
        elif rb is not None and _short(rb.name) in CONTAINERS:
            rear_v = 2  # nominal fill (sorter filter baseline) — documented
        else:
            rear_v = self.read_cell(rear)
        side_v = max([self.read_cell(s) for s in sides], default=0)
        if (b.prop("mode") or "compare") == "subtract":
            return max(0, rear_v - side_v)
        return rear_v if rear_v >= side_v else 0

    def _dust_neighbours(self, p: Pos):
        """Dust cells reachable from p with the step rules (strength -1)."""
        x, y, z = p
        out = []
        for dx, dz in H4:
            n = (x + dx, y, z + dz)
            if self._name(n) == "redstone_wire":
                out.append(n)
            up = (x + dx, y + 1, z + dz)
            if self._name(up) == "redstone_wire" and _is_support(self.grid.get(n)):
                out.append(up)
            dn = (x + dx, y - 1, z + dz)
            if self._name(dn) == "redstone_wire" and _is_transparent(self.grid.get(n)):
                out.append(dn)
        return out

    def _propagate(self):
        # relax wire strengths
        for _ in range(18):
            changed = False
            for p, s in list(self.wire.items()):
                if s <= 0:
                    continue
                for n in self._dust_neighbours(p):
                    if self.wire.get(n, 0) < s - 1:
                        self.wire[n] = s - 1
                        changed = True
            if not changed:
                break
        # dust weak-powers blocks: below, same-level, diagonal-below
        for (x, y, z), s in self.wire.items():
            if s <= 0:
                continue
            targets = [(x, y - 1, z)]
            for dx, dz in H4:
                targets.append((x + dx, y, z + dz))
                targets.append((x + dx, y - 1, z + dz))
            for t in targets:
                b = self.grid.get(t)
                if b is not None and _short(b.name) != "redstone_wire":
                    if self.weak.get(t, 0) < s:
                        self.weak[t] = s

    # -- one relaxation pass --------------------------------------------------
    def _pass(self):
        self._pw = dict(self.wire)
        self._ps = set(self.strong)
        self._pwk = dict(self.weak)
        self.wire = {}
        self.weak = {}
        self.strong = set()
        src_strong: set = set()   # strong from non-torch sources
        torch_strong: set = set()
        dust_seeds: Dict[Pos, int] = {}

        def feed(target: Pos, value: int, *, torch: bool = False):
            if value <= 0:
                return
            b = self.grid.get(target)
            if b is None:
                return
            s = _short(b.name)
            if s == "redstone_wire":
                if dust_seeds.get(target, 0) < value:
                    dust_seeds[target] = value
            elif _solid(b):
                if torch:
                    torch_strong.add(target)
                else:
                    src_strong.add(target)
                self.strong.add(target)

        for p, b in self.grid.items():
            s = _short(b.name)
            if s == "redstone_block":
                for d in DIRS3.values():
                    feed(_add(p, d), 15)
            elif s in ("redstone_torch", "redstone_wall_torch"):
                if not self.torch_on.get(p):
                    continue
                f = DIRS3.get(b.prop("facing", "up") or "up", (0, 1, 0))
                if s == "redstone_torch":
                    support = (p[0], p[1] - 1, p[2])
                    if b.prop("facing") in (None, "up"):
                        targets = [_add(p, d) for d in DIRS3.values()
                                   if d != (0, -1, 0)]
                    else:  # wall-style stored on floor torch: facing = out dir
                        targets = [_add(p, d) for d in DIRS3.values() if d != _at((0, 0, 0), f, -1)]
                        targets.append((p[0], p[1] + 1, p[2]))
                else:
                    support = _at(p, f, -1)
                    targets = [_add(p, d) for d in DIRS3.values()
                               if d != _at((0, 0, 0), f, -1)]
                    targets.append(support)  # wall torch strongly powers its support
                above_cell = (p[0], p[1] + 1, p[2])
                for t in targets:
                    # a torch strongly powers adjacent SOLID blocks; dust only
                    # directly above it (dust elsewhere reads those blocks).
                    # Feeding same-level dust would back-power the support and
                    # oscillate every torch NOT gate.
                    tb = self.grid.get(t)
                    if tb is not None and _short(tb.name) == "redstone_wire" and t != above_cell:
                        continue
                    feed(t, 15, torch=True)
            elif s == "lever" or s.endswith("_button"):
                if b.prop("powered") == "true":
                    for d in NB6:
                        feed(_add(p, d), 15)
            elif s == "observer":
                f = DIRS3.get(b.prop("facing", "north") or "north", (0, 0, -1))
                feed(_at(p, f, -1), 15)
            elif s == "repeater":
                rear, _, f = self._rear_side(p, b)
                if self.read_cell(rear) > 0:
                    feed(_add(p, f), 15)
            elif s == "comparator":
                rear, sides, f = self._rear_side(p, b)
                # read with current-pass wire from seeds so far + last pass state
                out = self._comparator_out_live(p, b, dust_seeds)
                if out > 0:
                    feed(_add(p, f), out)
            elif s == "daylight_detector":
                if b.prop("inverted") == "false":
                    feed((p[0], p[1] - 1, p[2]), 15)

        self.strong = src_strong | torch_strong
        self.wire = dict(dust_seeds)
        # dust sitting on / beside a strong block receives full 15
        for p, b in self.grid.items():
            if _short(b.name) != "redstone_wire":
                continue
            x, y, z = p
            neigh = [(x, y - 1, z), (x, y, z)]
            for dx, dz in H4:
                neigh.append((x + dx, y, z + dz))
                neigh.append((x + dx, y - 1, z + dz))
            if any(n in self.strong for n in neigh):
                self.wire[p] = max(self.wire.get(p, 0), 15)
        self._propagate()
        # dust_weak (weak from dust only) for torch support checks
        dust_weak = dict(self.weak)
        self._src_strong = src_strong
        # update torch states: off iff support receives power from others
        for p in list(self.torch_on):
            b = self.grid[p]
            s = _short(b.name)
            if s == "redstone_torch" and b.prop("facing") in (None, "up"):
                support = (p[0], p[1] - 1, p[2])
            else:
                f = DIRS3.get(b.prop("facing", "north") or "north", (0, 0, -1))
                support = _at(p, f, -1) if s == "redstone_wall_torch" else (p[0], p[1] - 1, p[2])
            inp = dust_weak.get(support, 0)
            if support in src_strong:
                inp = 15
            if self._name(support) == "redstone_block":
                inp = 15
            self.torch_on[p] = inp == 0

    def _comparator_out_live(self, p: Pos, b: BS, dust_seeds: Dict[Pos, int]) -> int:
        rear, sides, _ = self._rear_side(p, b)
        def read(cell):
            rb = self.grid.get(cell)
            if rb is None:
                return 0
            s = _short(rb.name)
            if s == "redstone_wire":
                return max(dust_seeds.get(cell, 0), self.wire.get(cell, 0), self._pw.get(cell, 0))
            if s == "redstone_block":
                return 15
            if cell in self.strong or cell in self._ps:
                return 15
            return max(self.weak.get(cell, 0), self._pwk.get(cell, 0))
        rb = self.grid.get(rear)
        if rb is not None and _short(rb.name) == "copper_bulb":
            rear_v = 15 if rb.prop("lit") == "true" else 0
        elif rb is not None and _short(rb.name) in CONTAINERS:
            rear_v = 2
        else:
            rear_v = read(rear)
        side_v = max([read(s) for s in sides], default=0)
        if (b.prop("mode") or "compare") == "subtract":
            return max(0, rear_v - side_v)
        return rear_v if rear_v >= side_v else 0

    def run(self, max_passes: int = 32) -> None:
        prev = None
        for _ in range(max_passes):
            self._pass()
            key = (tuple(sorted(self.torch_on.items())),
                   tuple(sorted(self.wire.items())),
                   tuple(sorted(self.strong)))
            if key == prev:
                break
            prev = key

    def power_at(self, p: Pos) -> int:
        """Power reaching a mechanism cell: direct read, or from an adjacent
        strongly/weakly powered solid block (weak blocks do power pistons)."""
        v = self.read_cell(p)
        if v > 0:
            return v
        for d in NB6:
            n = _add(p, d)
            if n in self.strong or n in getattr(self, "_ps", set()):
                return 15
            v = max(v, self.weak.get(n, 0), getattr(self, "_pwk", {}).get(n, 0))
        return v


# --------------------------------------------------------------------- piston graph

def _push_chain(grid: Dict[Pos, BS], piston: Pos, facing: str, *, pull: bool) -> List[Pos]:
    """Blocks moved when the piston at `piston` extends (or sticky-retracts)."""
    f = DIRS3[facing]
    start = _add(piston, f)
    visited: List[Pos] = []
    seen = set()
    queue = deque([start])
    while queue:
        cur = queue.popleft()
        if cur == piston or cur in seen:
            continue
        seen.add(cur)
        b = grid.get(cur)
        if b is None:
            continue
        visited.append(cur)
        nxt = _add(cur, f)
        if grid.get(nxt) is not None:
            queue.append(nxt)
        s = _short(b.name)
        if s in ("slime_block", "honey_block"):
            for d in NB6:
                nb = _add(cur, d)
                if nb == piston:
                    continue
                nbs = _short(grid[nb].name) if nb in grid else ""
                if not nbs:
                    continue
                if s == "slime_block" and nbs == "honey_block":
                    continue
                if s == "honey_block" and nbs == "slime_block":
                    continue
                queue.append(nb)
    return visited


# --------------------------------------------------------------------- validation

def validate_redstone(canvas: BuildCanvas) -> dict:
    """Run redstone rules A-E over a canvas. Returns structured diagnostics."""
    grid: Dict[Pos, BS] = {}
    for _, pos, state in canvas.iter_blocks():
        grid[pos] = state
    errors: List[dict] = []
    warnings: List[dict] = []

    def err(code, pos, detail, suggestion=""):
        errors.append({"code": code, "pos": list(pos), "detail": detail, "suggestion": suggestion})

    def warn(code, pos, detail, suggestion=""):
        warnings.append({"code": code, "pos": list(pos), "detail": detail, "suggestion": suggestion})

    # Rule A: support integrity
    for p in sorted(grid):
        b = grid[p]
        s = _short(b.name)
        x, y, z = p
        if s in FLOOR_COMPONENTS:
            if not _is_support(grid.get((x, y - 1, z))):
                err("ERR_UNSUPPORTED", p, f"{s} at {p} has no valid support below",
                    "place a solid block (or top slab / upside-down stair) under it")
        elif s == "redstone_torch" and b.prop("facing") in (None, "up"):
            if not _is_support(grid.get((x, y - 1, z))):
                err("ERR_UNSUPPORTED", p, f"redstone torch at {p} is not standing on a solid block",
                    "stand the torch on a full solid block")
        elif s == "redstone_wall_torch":
            f = DIRS3.get(b.prop("facing", "north") or "north", (0, 0, -1))
            if not _solid(grid.get(_at(p, f, -1))):
                err("ERR_UNSUPPORTED", p, f"wall torch at {p} is not attached to a solid block",
                    "attach it to the side of a solid block")
        elif s in ("lever",) or s.endswith("_button"):
            face = b.prop("face", "floor")
            f = DIRS3.get(b.prop("facing", "north") or "north", (0, 0, -1))
            sup = (x, y - 1, z) if face == "floor" else (x, y + 1, z) if face == "ceiling" \
                else _at(p, f, -1)
            need = _solid(grid.get(sup)) if face == "wall" else _is_support(grid.get(sup))
            if not need:
                err("ERR_UNSUPPORTED", p, f"{s} at {p} (face={face}) has no attachment block",
                    "mount it on a solid block")

    sim = _Sim(grid)
    sim.run()

    # Rule B: signal decay — zero-strength dust in a powered run touching a mechanism
    wire_cells = [p for p, b in grid.items() if _short(b.name) == "redstone_wire"]
    powered_wire = [p for p in wire_cells if sim.wire.get(p, 0) > 0]
    # dust components over sim neighbour graph
    seen_comp: set = set()
    for start in wire_cells:
        if start in seen_comp:
            continue
        comp = []
        dq = deque([start])
        seen_comp.add(start)
        while dq:
            cur = dq.popleft()
            comp.append(cur)
            for n in sim._dust_neighbours(cur):
                if n not in seen_comp:
                    seen_comp.add(n)
                    dq.append(n)
            # undirected: also any dust that can reach cur
            for dx, dy, dz in NB6:
                n = (cur[0] + dx, cur[1] + dy, cur[2] + dz)
                if _short(grid[n].name) == "redstone_wire" if n in grid else False:
                    if n not in seen_comp:
                        seen_comp.add(n)
                        dq.append(n)
        if any(sim.wire.get(c, 0) > 0 for c in comp):
            for c in comp:
                if sim.wire.get(c, 0) > 0:
                    continue
                mech_adj = None
                for d in NB6:
                    nb = _add(c, d)
                    if nb in grid and _short(grid[nb].name) in ACTUATORS | {"repeater", "comparator"}:
                        mech_adj = nb
                        break
                if mech_adj is not None:
                    near = None
                    for d in NB6:
                        nb = _add(c, d)
                        if sim.wire.get(nb, 0) > 0:
                            near = nb
                            break
                    err("ERR_SIGNAL_DECAY", c,
                        f"dust at {c} has strength 0 in a powered run next to {_short(grid[mech_adj].name)} at {mech_adj}",
                        f"insert a repeater facing the mechanism near {near or c} to refresh the signal to 15")

    # unpowered actuators adjacent to powered dust -> warning (off-state is legal)
    for p in sorted(grid):
        s = _short(grid[p].name)
        if s in ACTUATORS and sim.power_at(p) == 0:
            for d in NB6:
                if sim.wire.get(_add(p, d), 0) > 0:
                    warn("WARN_UNPOWERED_ACTUATOR", p,
                         f"{s} at {p} receives no power in the simulated steady state",
                         "check the input signal strength/type reaching it")
                    break

    # Rule C: piston push graph
    piston_count = 0
    fragile_warned: set = set()
    for p in sorted(grid):
        b = grid[p]
        s = _short(b.name)
        if s not in ("piston", "sticky_piston"):
            continue
        piston_count += 1
        facing = b.prop("facing", "north") or "north"
        for pull in ([False, True] if s == "sticky_piston" else [False]):
            chain = _push_chain(grid, p, facing, pull=pull)
            bad = None
            for c in chain:
                cs = _short(grid[c].name)
                if cs in IMMovable:
                    bad = (c, cs)
                    break
            if bad:
                err("ERR_IMMOVABLE_BLOCK", p,
                    f"{s} at {p} {'retracting' if pull else 'extending'} hits immovable {bad[1]} at {bad[0]}",
                    "remove the immovable block from the push path (obsidian/block entities cannot be pushed)")
                continue
            if len(chain) > 12:
                err("ERR_PUSH_LIMIT_EXCEEDED", p,
                    f"{s} at {p} {'retracting' if pull else 'extending'} moves {len(chain)} blocks (>12)",
                    "shorten the pushed structure to 12 blocks or less")
            for c in chain:
                cs = _short(grid[c].name)
                if (cs in FRAGILE or cs.endswith("_carpet") or cs.endswith("_pressure_plate")) \
                        and (p, c) not in fragile_warned:
                    fragile_warned.add((p, c))
                    warn("WARN_FRAGILE_PUSHED", c,
                         f"fragile {cs} at {c} is in the push path of {s} at {p} and will pop off",
                         "move fragile components out of the moving structure")

    # Rule D: quasi-connectivity audit
    for p in sorted(grid):
        s = _short(grid[p].name)
        if s not in QC_SENSITIVE:
            continue
        x, y, z = p
        if sim.power_at(p) > 0:
            continue  # directly powered — quasi-connectivity is irrelevant
        above = (x, y + 1, z)
        qc_powered = above in sim.strong or (x, y + 2, z) in sim.strong \
            or sim.weak.get(above, 0) > 0 or sim.read_cell((x, y + 2, z)) >= 15
        if not qc_powered:
            for dx, dz in H4:
                side = (x + dx, y + 1, z + dz)
                if side in sim.strong or sim.read_cell(side) >= 15:
                    qc_powered = True
                    break
        if not qc_powered:
            continue
        has_update = any(_short(grid[_add(p, d)].name) in UPDATE_SOURCES
                         for d in NB6 if _add(p, d) in grid)
        if not has_update:
            warn("WARN_FLOATING_BUD", p,
                f"{s} at {p} is quasi-powered from above but has no neighbouring update source; it will stay frozen until a random block update",
                "add an adjacent dust/repeater/observer, or remove the power above it")
        else:
            warnings.append({"code": "INFO_QC_POWERED", "pos": list(p),
                             "detail": f"{s} at {p} is quasi-powered (BUD) with an adjacent update source — intentional QC will work",
                             "suggestion": ""})

    # Rule E: cross-talk between parallel runs above strength 3
    wire_set = set(wire_cells)
    for p in sorted(wire_cells):
        if sim.wire.get(p, 0) <= 3:
            continue
        x, y, z = p
        for dx, dz in ((1, 0), (0, 1)):
            n = (x + dx, y, z + dz)
            if n not in wire_set or sim.wire.get(n, 0) <= 3:
                continue
            # parallel if both continue along the perpendicular axis
            perp = (0, 1) if dx else (1, 0)
            def continues(q):
                return any((q[0] + perp[0] * k, q[1], q[2] + perp[1] * k) in wire_set
                           for k in (1, -1))
            if continues(p) and continues(n):
                warn("WARN_CROSSTALK", p,
                     f"parallel dust runs at {p} and {n} both carry strength >3 and will bleed into each other",
                     "separate tileable slices by a block, or keep slice signals ≤3 (sorter-style)")

    return {
        "redstone_blocks": sum(1 for b in grid.values()
                               if _short(b.name) in ACTUATORS | FLOOR_COMPONENTS
                               | {"redstone_torch", "redstone_wall_torch", "redstone_block", "observer"}),
        "wire_cells": len(wire_cells),
        "powered_wire_cells": len(powered_wire),
        "pistons_checked": piston_count,
        "errors": errors,
        "warnings": warnings,
        "error_count": len(errors),
        "warning_count": len(warnings),
        "knowledge": KNOWLEDGE,
    }


# --------------------------------------------------------------------- building blocks

STONE = "minecraft:stone"

def _wire_run(region: Region, points, support: str = STONE):
    pts = list(points)
    for (x, y, z) in pts:
        region.set(x, y, z, "minecraft:redstone_wire")
    for (x, y, z) in pts:
        if region.get(x, y - 1, z) is None:
            region.set(x, y - 1, z, support)

def _put(region: Region, x, y, z, mat):
    region.set(x, y, z, mat)

def _rotate_pos(p: Pos, k: int) -> Pos:
    x, y, z = p
    for _ in range(k % 4):
        x, z = -z, x
    return (x, y, z)

def _rotate_bs(state: BS, k: int) -> BS:
    k %= 4
    if k == 0:
        return state
    props = dict(state.props)
    if "facing" in props:
        f = props["facing"]
        if f in CW:
            for _ in range(k):
                f = CW[f]
            props["facing"] = f
    if k % 2 == 1 and props.get("axis") in ("x", "z"):
        props["axis"] = "z" if props["axis"] == "x" else "x"
    return BS(state.name, tuple(sorted(props.items())))

class Primitive:
    """A sub-circuit: temp region + named ports (relative coords) + meta."""

    def __init__(self, name: str):
        self.name = name
        self.region = Region(name)
        self.ports: Dict[str, Pos] = {}
        self.notes: List[str] = []

    def set(self, x, y, z, s):
        self.region.set(x, y, z, s)

    def wire(self, points, support=STONE):
        _wire_run(self.region, points, support)

    def rotated(self, k: int) -> "Primitive":
        k %= 4
        if k == 0:
            return self
        out = Primitive(self.name)
        for (x, y, z), st in self.region.blocks.items():
            nx, ny, nz = _rotate_pos((x, y, z), k)
            out.region.set(nx, ny, nz, _rotate_bs(st, k))
        out.ports = {n: _rotate_pos(p, k) for n, p in self.ports.items()}
        out.notes = list(self.notes)
        return out


class Assembler:
    """Places primitives into one machine region with offsets/rotations."""

    def __init__(self):
        self.region = Region("machine")
        self.ports: Dict[str, Pos] = {}

    def set(self, x, y, z, s):
        self.region.set(x, y, z, s)

    def get(self, x, y, z):
        return self.region.get(x, y, z)

    def wire(self, points, support=STONE):
        _wire_run(self.region, points, support)

    def place(self, prim: Primitive, dx=0, dy=0, dz=0, rot=0, prefix=""):
        prim = prim.rotated(rot)
        for (x, y, z), st in prim.region.blocks.items():
            self.region.set(x + dx, y + dy, z + dz, st)
        for name, p in prim.ports.items():
            self.ports[prefix + name] = (p[0] + dx, p[1] + dy, p[2] + dz)
        return prim

    def canvas(self) -> BuildCanvas:
        from .core.blockstates import solve_blockstates
        solve_blockstates(self.region)
        c = BuildCanvas()
        c.add(self.region)
        return c


# --------------------------------------------------------------------- primitives

def _not_gate() -> Primitive:
    p = Primitive("not_gate")
    p.wire([(-2, 1, 0), (-1, 1, 0)])
    _put(p.region, 0, 0, 0, STONE)
    p.set(0, 1, 0, "minecraft:redstone_torch")
    _put(p.region, 0, 2, 0, STONE)
    p.wire([(0, 3, 0), (1, 3, 0)])
    p.ports = {"input": (-2, 1, 0), "output": (1, 3, 0)}
    p.notes = ["canonical torch inverter: input weak-powers the torch block (off=on)"]
    return p


def _and_gate() -> Primitive:
    p = Primitive("and_gate")
    _put(p.region, 0, 0, 0, STONE)
    p.set(0, 1, 0, "minecraft:redstone_torch")
    _put(p.region, 0, 2, 0, STONE)
    p.wire([(0, 3, 0), (1, 3, 0)])
    p.wire([(-1, 1, 0)])                    # input A (west)
    p.wire([(0, 1, -1)])                    # input B (north)
    p.ports = {"input_a": (-1, 1, 0), "input_b": (0, 1, -1), "output": (1, 3, 0)}
    p.notes = ["NOR of two inverted inputs = AND"]
    return p


def _or_gate() -> Primitive:
    p = Primitive("or_gate")
    _put(p.region, 0, 0, 0, STONE)
    p.wire([(0, 1, 0), (-1, 1, 0), (0, 1, -1), (1, 1, 0), (2, 1, 0)])
    p.ports = {"input_a": (-1, 1, 0), "input_b": (0, 1, -1), "output": (2, 1, 0)}
    p.notes = ["merged dust junction"]
    return p


def _xor_gate() -> Primitive:
    p = Primitive("xor_gate")
    # comparator A (rear A, subtract B), comparator B (rear B, subtract A), outputs merged
    p.wire([(-2, 1, 0), (-1, 1, 0)])
    _put(p.region, 0, 0, 0, STONE)
    _put(p.region, 0, 0, -3, STONE)
    p.set(0, 1, 0, "minecraft:comparator[facing=east,mode=subtract]")
    p.wire([(-2, 1, -3), (-1, 1, -3)])
    p.set(0, 1, -3, "minecraft:comparator[facing=east,mode=subtract]")
    # side feeds: A -> B's south side (0,1,-2); B -> A's north side (0,1,-1)
    p.wire([(-1, 1, -1), (0, 1, -1)])
    p.wire([(-1, 1, -2), (0, 1, -2)])
    # outputs merged along x=1
    p.wire([(1, 1, -3), (1, 1, -2), (1, 1, -1), (1, 1, 0), (2, 1, 0)])
    p.ports = {"input_a": (-2, 1, 0), "input_b": (-2, 1, -3), "output": (2, 1, 0)}
    p.notes = ["dual comparator-subtraction XOR: |A-B| merged via OR dust"]
    return p


def _rs_latch() -> Primitive:
    p = Primitive("rs_latch")
    _put(p.region, 0, 0, 0, STONE)
    p.set(0, 1, 0, "minecraft:redstone_torch")
    _put(p.region, 0, 2, 0, STONE)
    _put(p.region, 4, 0, 0, STONE)
    p.set(4, 1, 0, "minecraft:redstone_torch")
    _put(p.region, 4, 2, 0, STONE)
    # Q (on A2) cross-couples south route down into B's support
    p.wire([(0, 3, 0), (0, 3, 1), (1, 3, 1), (2, 3, 1), (3, 2, 1), (2, 1, 1), (2, 1, 0), (3, 1, 0)])
    # QB (on B2) cross-couples north route down into A's support
    _put(p.region, -1, 1, -1, STONE)
    p.wire([(4, 3, 0), (4, 3, -1), (3, 3, -1), (2, 3, -1), (1, 3, -1), (0, 3, -1),
            (-1, 2, -1), (-1, 1, 0)])
    # set input weak-powers B (east side); reset taps the B->A feed wire
    p.wire([(5, 1, 0)])
    p.ports = {"set": (5, 1, 0), "reset": (-1, 1, 0), "output_q": (0, 3, 1), "output_qbar": (4, 3, -1)}
    p.notes = ["two cross-coupled torch inverters (RS NOR latch): pulse set to latch Q, pulse reset to clear"]
    return p


def _t_flipflop() -> Primitive:
    p = Primitive("t_flipflop")
    _put(p.region, 0, 0, 0, STONE)
    p.set(0, 1, 0, "minecraft:copper_bulb[lit=false]")
    p.wire([(-1, 1, 0), (-2, 1, 0)])
    _put(p.region, 1, 0, 0, STONE)
    p.set(1, 1, 0, "minecraft:comparator[facing=east,mode=compare]")
    p.wire([(2, 1, 0), (3, 1, 0)])
    p.ports = {"input_pulse": (-2, 1, 0), "output": (3, 1, 0)}
    p.notes = ["copper bulb toggles on each rising edge; comparator reads lit state tileably (1x2)"]
    return p


def _repeater_clock(delay: int = 2) -> Primitive:
    p = Primitive("repeater_clock")
    rep = f"minecraft:repeater[delay={max(1, min(4, delay))},facing={{}}]"
    # dust at the four corners, repeaters driving clockwise along each edge
    p.wire([(0, 1, 0), (2, 1, 0), (2, 1, 2), (0, 1, 2)])
    p.set(1, 1, 0, rep.format("east"))
    p.set(2, 1, 1, rep.format("south"))
    p.set(1, 1, 2, rep.format("west"))
    p.set(0, 1, 1, rep.format("north"))
    for (rx, rz) in [(1, 0), (2, 1), (1, 2), (0, 1)]:
        _put(p.region, rx, 0, rz, STONE)
    _put(p.region, -1, 0, 0, STONE)
    p.set(-1, 1, 0, "minecraft:lever[face=floor,facing=north,powered=true]")
    p.wire([(2, 1, -1)])
    p.ports = {"output": (2, 1, -1), "lever": (-1, 1, 0)}
    p.notes = ["4-repeater loop started by lever; period scales with repeater delays; tap the output dust"]
    return p


def _observer_clock() -> Primitive:
    p = Primitive("observer_clock")
    _put(p.region, 0, 0, 0, STONE)
    _put(p.region, 1, 0, 0, STONE)
    p.set(0, 1, 0, "minecraft:observer[facing=east]")
    p.set(1, 1, 0, "minecraft:observer[facing=west]")
    p.wire([(-1, 1, 0), (2, 1, 0), (3, 1, 0)])
    p.ports = {"output": (3, 1, 0)}
    p.notes = ["face-to-face observers pulse each other every 2 game ticks (fast clock)"]
    return p


def _hopper_clock(items: int = 10) -> Primitive:
    p = Primitive("hopper_clock")
    # ground row
    for x in range(-3, 5):
        _put(p.region, x, 0, 1, STONE)
    p.set(0, 1, 1, "minecraft:hopper[facing=east]")
    p.set(1, 1, 1, "minecraft:hopper[facing=west]")
    p.set(-1, 1, 1, "minecraft:comparator[facing=west,mode=compare]")
    p.set(2, 1, 1, "minecraft:comparator[facing=east,mode=compare]")
    # comparator front blocks: strongly powered at the hopper signal (2 baseline)
    _put(p.region, -2, 1, 1, STONE)
    _put(p.region, 3, 1, 1, STONE)
    # sticky pistons ride on those blocks; the redstone block they shuttle locks a hopper
    p.set(-2, 2, 1, "minecraft:sticky_piston[facing=east,extended=false]")
    p.set(0, 2, 1, "minecraft:redstone_block")
    p.set(3, 2, 1, "minecraft:sticky_piston[facing=west,extended=false]")
    # output taps beside the driver blocks
    p.wire([(-3, 1, 1), (4, 1, 1)])
    p.ports = {"output_left": (-3, 1, 1), "output_right": (4, 1, 1)}
    p.notes = [f"Etho hopper clock: {items} items shuttle between the facing hoppers; period ~= 0.8s "
               "per item. Comparators read each hopper (baseline 2) and drive the sticky pistons that "
               "shuttle the redstone block — locking whichever hopper it hovers over"]
    return p


def _impulse_sorter() -> Primitive:
    p = Primitive("impulse_sorter")
    p.set(0, 0, 0, "minecraft:chest[facing=north]")
    p.set(0, 1, 0, "minecraft:hopper[facing=down]")
    p.set(0, 2, 0, "minecraft:hopper[facing=down]")
    _put(p.region, 1, 1, 0, STONE)
    p.set(1, 2, 0, "minecraft:comparator[facing=east,mode=compare]")
    p.wire([(2, 2, 0), (2, 2, -1)])
    p.ports = {"input_stream": (0, 3, 0), "output_chest": (0, 0, 0), "signal": (2, 2, 0)}
    p.notes = ["1-wide impulse sorter: filter hopper holds 41 target items + 4 single-item placeholders "
               "(comparator baseline 2, a 42nd target item reads 3); the short dust tap carries that "
               "2->3 edge to the lock wiring of the full circuit — filter contents are tile data"]
    return p


def _auto_crafter() -> Primitive:
    p = Primitive("auto_crafter")
    _put(p.region, 0, 0, 0, STONE)
    p.set(0, 1, 0, "minecraft:crafter[facing=north]")
    p.set(0, 2, 0, "minecraft:hopper[facing=down]")
    _put(p.region, 0, 3, 0, STONE)
    p.set(0, 1, -1, "minecraft:hopper[facing=south]")
    _put(p.region, 0, 2, -1, STONE)
    _put(p.region, 1, 0, 0, STONE)
    _put(p.region, 1, 0, 0, STONE)
    p.set(1, 1, 0, "minecraft:comparator[facing=east,mode=compare]")
    p.wire([(2, 1, 0), (3, 1, 0)])
    p.wire([(-1, 1, 0), (-2, 1, 0)])
    p.ports = {"input_pulse": (-2, 1, 0), "output_ready": (3, 1, 0), "input_top_hopper": (0, 3, 0)}
    p.notes = ["crafter fed from top+side hoppers; comparator reads occupied/disabled slots; "
               "pulse input to craft. Disabled-slot masks are tile data — set them in Litematica"]
    return p


def _dropper_elevator(height: int = 5) -> Primitive:
    p = Primitive("dropper_elevator")
    h = max(2, min(12, height))
    p.set(0, 0, 0, "minecraft:chest[facing=north]")
    p.set(0, 1, -1, "minecraft:hopper[facing=south]")
    _put(p.region, 0, 0, -1, STONE)
    for i in range(h):
        y = 1 + i
        p.set(0, y, 0, "minecraft:dropper[facing=up]")
        p.set(1, y, 0, "minecraft:observer[facing=west]")
        _put(p.region, 2, y - 1, 0, STONE)
        p.set(2, y, 0, "minecraft:redstone_wire")
    p.set(0, 1 + h, 0, "minecraft:hopper[facing=down]")
    p.set(0, 2 + h, 0, "minecraft:chest[facing=north]")
    p.set(1, 2 + h, 0, "minecraft:chest[facing=north]")
    p.ports = {"input_hopper": (0, 1, -1), "output_chest": (0, 2 + h, 0)}
    p.notes = [f"silent dropper elevator ({h} stages): chained up-facing droppers with an observer "
               "clock tap per stage; items rise without open-air entity lag"]
    return p


def _flying_machine() -> Primitive:
    p = Primitive("flying_machine")
    a = p.region
    for x in range(-4, 6):
        for z in (-1, 0, 1):
            a.set(x, 0, z, "minecraft:stone_slab[type=top]")
    _put(a, -4, 1, 0, "minecraft:obsidian")
    _put(a, 5, 1, 0, "minecraft:obsidian")
    a.set(-2, 1, 0, "minecraft:sticky_piston[facing=east,extended=false]")
    _put(a, -1, 1, 0, "minecraft:slime_block")
    _put(a, 0, 1, 0, "minecraft:redstone_block")
    _put(a, 1, 1, 0, "minecraft:slime_block")
    a.set(3, 1, 0, "minecraft:sticky_piston[facing=west,extended=false]")
    a.set(-1, 2, 0, "minecraft:observer[facing=down]")
    a.set(2, 2, 0, "minecraft:observer[facing=down]")
    _put(a, -1, 3, 0, STONE)
    _put(a, 2, 3, 0, STONE)
    a.set(-1, 4, 0, "minecraft:redstone_wire")
    a.set(2, 4, 0, "minecraft:redstone_wire")
    _put(a, 0, 2, 1, "minecraft:honey_block")   # cargo deck, clear of slime (no orthogonal contact)
    _put(a, 1, 2, 1, "minecraft:honey_block")
    _put(a, 0, 1, 1, STONE)
    _put(a, 1, 1, 1, STONE)
    p.ports = {"output_a": (-1, 4, 0), "output_b": (2, 4, 0)}
    p.notes = ["2-way flying machine core: opposing sticky pistons + slime frame + observers + redstone "
               "block between obsidian docks; honey cargo deck stays clear of the slime (they never stick)"]
    return p


def _piston_door_3x3() -> Primitive:
    p = Primitive("piston_door_3x3")
    a = p.region
    # doorway floor (obsidian seal) one below the piston line
    for x in (-1, 0, 1):
        _put(a, x, -1, 0, "minecraft:obsidian")
    # frame pillars set back with an air gap so they are NOT glued into the push chain
    for sx in (-3, 3):
        for y in (0, 1, 2, 3, 4):
            _put(a, sx, y, 0, "minecraft:stone_bricks")
        _put(a, sx, 5, 0, "minecraft:deepslate_tiles")
    for x in (-2, 2):
        for y in (0, 1, 2, 3):
            _put(a, x, y, 1, "minecraft:stone_bricks")  # front jambs (z=1, clear of panels)
    # slime door panels (9 blocks, glued — one piston moves all)
    for x in (-1, 0, 1):
        for y in (1, 2, 3):
            _put(a, x, y, 0, "minecraft:slime_block")
    # sticky pistons under the outer panels, powered by redstone blocks in front
    a.set(-1, 0, 0, "minecraft:sticky_piston[facing=up,extended=false]")
    a.set(1, 0, 0, "minecraft:sticky_piston[facing=up,extended=false]")
    _put(a, -1, 0, 1, "minecraft:redstone_block")
    _put(a, 1, 0, 1, "minecraft:redstone_block")
    # floor trim + lever pad set clear of the moving panels
    for x in range(-3, 4):
        a.set(x, 0, 2, "minecraft:deepslate_tiles")
    _put(a, 0, 0, 2, "minecraft:stone_bricks")
    a.set(0, 1, 3, "minecraft:lever[face=floor,facing=north,powered=true]")
    _put(a, 0, 0, 3, "minecraft:stone_bricks")
    p.wire([(0, 1, 2)])
    p.ports = {"input_lever": (0, 1, 3)}
    p.notes = ["3x3 flush slime piston door: two sticky pistons lift the whole 9-block glued panel "
               "(within the 12-block limit); frame stands clear in an air gap so only the panel moves; "
               "redstone blocks drive the pistons, lever pad fronts the door"]
    return p



def _piston_door_8x8() -> Primitive:
    """8-wide x 8-tall vault door with a working button toggle (shown open/idle).

    Segments rest in side pockets; each of the 16 rows is a slime/honey segment
    driven by a sticky piston at the jamb. Alternating materials mean segments
    never glue vertically or across the centre seam, so every stroke moves
    5 blocks (limit 12). A stone button pulses a copper-bulb T flip-flop; its
    output is refreshed by a repeater and distributed up dust buses in both
    jambs to every piston: lit = pistons extend (segments into pockets, door
    open), unlit = retract (segments drawn across, door closed)."""
    p = Primitive("piston_door_8x8")
    a = p.region
    # --- door segments resting in pockets: left x=-8..-5, right x=4..7, rows y=1..8
    for y in range(1, 9):
        for x in range(-8, -4):
            mat = "minecraft:slime_block" if y % 2 == 1 else "minecraft:honey_block"
            _put(a, x, y, 0, mat)
        for x in range(4, 8):
            mat = "minecraft:honey_block" if y % 2 == 1 else "minecraft:slime_block"
            _put(a, x, y, 0, mat)
    # --- sticky pistons at the inner doorway edges
    for y in range(1, 9):
        a.set(-4, y, 0, "minecraft:sticky_piston[facing=west,extended=false]")
        a.set(3, y, 0, "minecraft:sticky_piston[facing=east,extended=false]")
    # --- jamb power buses: zigzag dust/stone columns (each dust weakly powers
    # the stone beside it, which powers the neighbouring piston row)
    for bx, ix in ((-3, -2), (2, 1)):
        for y in range(1, 9):
            if y % 2 == 1:
                a.set(bx, y, 0, "minecraft:redstone_wire")
                _put(a, ix, y, 0, STONE)
            else:
                a.set(ix, y, 0, "minecraft:redstone_wire")
                _put(a, bx, y, 0, STONE)
    # --- frame: end pillars + corner jambs (pocket fronts/backs stay open air)
    for sx in (-9, 8):
        for y in range(0, 10):
            _put(a, sx, y, 0, "minecraft:stone_bricks")
            if y >= 1:
                _put(a, sx, y, 1, "minecraft:stone_bricks")
                _put(a, sx, y, -1, "minecraft:stone_bricks")
    # lintel over the opening (y=9) + deepslate cap (y=10); air gap above pocket segments
    for x in range(-4, 4):
        _put(a, x, 9, 0, "minecraft:stone_bricks")
    for x in range(-9, 9):
        a.set(x, 10, 0, "minecraft:deepslate_tiles")
        a.set(x, 10, 1, "minecraft:deepslate_tiles")
        a.set(x, 10, -1, "minecraft:deepslate_tiles")
    for x in (-6, -1, 3, 6):
        a.set(x, 9, 1, "minecraft:glowstone")  # lintel insets, front face only
    # threshold + front/back aprons (clear of segment adhesion: z != 0 or y == 0 outside pockets)
    for x in range(-4, 4):
        _put(a, x, 0, 0, "minecraft:obsidian")
    for x in range(-9, 9):
        a.set(x, 0, 1, "minecraft:stone_bricks")
        a.set(x, 0, 2, "minecraft:polished_deepslate")
        a.set(x, 0, -1, "minecraft:stone_bricks")
    # spruce corner posts with lanterns (detail beyond the plain frame)
    for sx in (-9, 8):
        _put(a, sx, 1, 2, "minecraft:spruce_log[axis=y]")
        _put(a, sx, 2, 2, "minecraft:spruce_log[axis=y]")
        a.set(sx, 3, 2, "minecraft:soul_lantern")
    # --- button station: stone button -> copper-bulb T flip-flop -> repeater -> buses
    _put(a, 0, 0, 3, "minecraft:stone_bricks")
    a.set(0, 1, 3, "minecraft:stone_button[face=floor,facing=north,powered=false]")
    tflip = _t_flipflop()
    for (x, y, z), st in tflip.region.blocks.items():
        a.set(x + 1, y, z + 5, st)
    for (x, y, z) in [(0, 0, 4), (-1, 0, 4), (4, 0, 4), (4, 0, 3)]:
        _put(a, x, y, z, STONE)
    p.wire([(0, 1, 4), (-1, 1, 4)])                       # button -> flip-flop input
    a.set(4, 1, 4, "minecraft:repeater[delay=1,facing=north]")  # refresh flipped output
    a.set(-2, 1, 2, "minecraft:repeater[delay=1,facing=west]")  # refresh west feed
    p.wire([(4, 1, 3), (4, 1, 2), (3, 1, 2), (2, 1, 2), (2, 1, 1), (2, 1, 0),   # to east bus
            (1, 1, 2), (0, 1, 2), (-1, 1, 2), (-3, 1, 2), (-3, 1, 1), (-3, 1, 0)])  # to west bus
    p.ports = {"input_button": (0, 1, 3), "opening": (-1, 4, 0)}
    p.notes = ["8x8 piston vault door with clickable button: stone button pulses a copper-bulb "
               "T flip-flop; when lit, its comparator output (refreshed by a repeater) powers both "
               "jamb buses and all 16 sticky pistons extend, driving the slime/honey segments into "
               "their pockets (open). Click again to retract and close. Segments alternate slime/honey "
               "(mirrored halves) so they never glue vertically or across the seam — each stroke moves "
               "5 blocks (limit 12). In-game, full 4-block travel per segment uses chained piston "
               "stages per row (observer-timed); this schematic is the single-stage drive geometry."]
    return p


# --------------------------------------------------------------------- composite: storage factory

def _storage_factory(sorters: int = 3) -> Primitive:
    asm = Assembler()
    n = max(1, min(6, sorters))
    xs = [3 * i for i in range(n)]
    sorter = _impulse_sorter()
    for x in xs:
        asm.place(sorter, x, 0, 0)
    a = asm.region
    x0, x1 = -3, 3 * (n - 1) + 3
    # base floor + border (detail: deepslate frame, stone-brick field)
    for x in range(x0, x1 + 1):
        for z in range(-2, 3):
            mat = "minecraft:deepslate_tiles" if z in (-2, 2) or x in (x0, x1) else "minecraft:stone_bricks"
            a.set(x, 0, z, mat)
    # stream channel: ice floor at y=2 (skip sorter columns), water at y=3
    taken = set(xs) | {x + 1 for x in xs} | {x + 2 for x in xs}  # columns + comparator + signal dust
    for x in range(x0 + 1, x1):
        if x not in taken:
            a.set(x, 2, 0, "minecraft:packed_ice")
        a.set(x, 3, 0, "minecraft:water[level=0]")
    a.set(x0 + 1, 4, 0, "minecraft:water[level=0]")  # source cap visual
    # channel walls: stone at y=3 (z=+-1), honey trim at y=4 — layered, not a plain box
    for x in range(x0 + 1, x1):
        for z in (-1, 1):
            a.set(x, 3, z, "minecraft:smooth_stone")
            a.set(x, 4, z, "minecraft:honey_block")
    # front casing with glowstone insets + lamp taps per sorter
    for x in range(x0, x1 + 1):
        if x == x1 - 1:
            continue  # gap: clock wire passes through the front casing here
        a.set(x, 1, 2, "minecraft:stone_bricks")
        a.set(x, 2, 2, "minecraft:glowstone" if x % 3 == 0 else "minecraft:stone_bricks")
    for fx in xs:
        # dust tap from the sorter signal (fx+2,2,0) south, lighting the lamp in the front casing
        a.set(fx + 2, 1, 1, STONE)
        a.set(fx + 2, 2, 1, "minecraft:redstone_wire")
        a.set(fx + 2, 2, 2, "minecraft:redstone_lamp")
    # back storage columns (bulk chests, visual mass)
    for fx in xs:
        for y in (1, 2):
            a.set(fx - 1, y, -2, "minecraft:barrel[facing=north]")
        a.set(fx - 1, 3, -2, "minecraft:spruce_slab[type=top]")
    for x in range(x0, x1 + 1):
        a.set(x, 3, -2, "minecraft:stone_bricks")
    # end-of-stream trash: dropper into lava, clocked by a repeater clock at the back
    a.set(x1 - 1, 3, 1, "minecraft:dropper[facing=east]")
    a.set(x1, 3, 1, "minecraft:lava[level=0]")
    a.set(x1, 2, 1, "minecraft:obsidian")
    _put(a, x1 - 1, 1, 1, STONE)  # stair supports for the clock feed
    _put(a, x1 - 1, 2, 0, STONE)
    clock = _repeater_clock(3)
    asm.place(clock, x1 - 3, 0, 3)
    asm.wire([(x1 - 1, 1, 2), (x1 - 1, 2, 1), (x1 - 1, 3, 0)])
    # corner lanterns on spruce posts (detail, not squares)
    for cx in (x0, x1):
        a.set(cx, 1, 2, "minecraft:spruce_log[axis=y]")
        a.set(cx, 2, 2, "minecraft:soul_lantern")
        a.set(cx, 1, -2, "minecraft:spruce_log[axis=y]")
    p = Primitive("storage_factory")
    p.region = a
    p.ports = {"input_stream_west": (x0 + 1, 3, 0), "trash_clock_out": (x1 - 1, 3, 0)}
    p.ports.update({f"sorter_{i+1}": (x, 0, 0) for i, x in enumerate(xs)})
    p.notes = [f"multi-item storage factory: {n} impulse sorters under an ice water stream, honey-lined "
               "channel, per-sorter lamp fill indicators, bulk barrel columns, end-of-line trash dropper "
               "clocked into lava — assembled from validated primitives, casing is layered stone/honey/trim"]
    return p


# --------------------------------------------------------------------- registry + builder

_PRIMITIVES = {
    "not_gate": _not_gate, "and_gate": _and_gate, "or_gate": _or_gate, "xor_gate": _xor_gate,
    "rs_latch": _rs_latch, "t_flipflop": _t_flipflop, "repeater_clock": _repeater_clock,
    "observer_clock": _observer_clock, "hopper_clock": _hopper_clock,
    "impulse_sorter": _impulse_sorter, "auto_crafter": _auto_crafter,
    "dropper_elevator": _dropper_elevator, "flying_machine": _flying_machine,
    "piston_door_3x3": _piston_door_3x3, "piston_door_8x8": _piston_door_8x8, "storage_factory": _storage_factory,
}

MACHINES: Dict[str, dict] = {
    "not_gate": {"fn": _not_gate, "params": {}, "desc": "torch inverter (NOT)"},
    "and_gate": {"fn": _and_gate, "params": {}, "desc": "two-input AND (dual-inverted NOR)"},
    "or_gate": {"fn": _or_gate, "params": {}, "desc": "merged-input OR junction"},
    "xor_gate": {"fn": _xor_gate, "params": {}, "desc": "comparator-subtraction XOR"},
    "rs_latch": {"fn": _rs_latch, "params": {}, "desc": "RS NOR latch (set/reset memory bit)"},
    "t_flipflop": {"fn": _t_flipflop, "params": {"items": 10}, "desc": "copper-bulb T flip-flop (toggle)"},
    "repeater_clock": {"fn": _repeater_clock, "params": {"delay": 2}, "desc": "repeater-loop clock (params: delay=1-4)"},
    "observer_clock": {"fn": _observer_clock, "params": {}, "desc": "observer face-to-face fast clock"},
    "hopper_clock": {"fn": _hopper_clock, "params": {"items": 10}, "desc": "Etho hopper clock (params: items=1-64)"},
    "impulse_sorter": {"fn": _impulse_sorter, "params": {}, "desc": "1-wide impulse item sorter (41+4 filter)"},
    "auto_crafter": {"fn": _auto_crafter, "params": {}, "desc": "auto-crafter module with ready signal"},
    "dropper_elevator": {"fn": _dropper_elevator, "params": {"height": 5}, "desc": "silent dropper elevator (params: height=2-12)"},
    "flying_machine": {"fn": _flying_machine, "params": {}, "desc": "2-way slime flying machine core"},
    "piston_door_3x3": {"fn": _piston_door_3x3, "params": {}, "desc": "3x3 flush slime piston door"},
    "piston_door_8x8": {"fn": _piston_door_8x8, "params": {}, "desc": "8x8 piston vault door with button + T-flip-flop toggle (16 row segments)"},
    "storage_factory": {"fn": _storage_factory, "params": {"sorters": 3}, "desc": "multi-sorter storage factory (params: sorters=1-6)"},
}


def build_machine(name: str, params: Optional[dict] = None, facing: str = "north") -> BuildCanvas:
    """Build a named redstone machine, optionally rotated to face a direction."""
    if name not in MACHINES:
        raise ValueError(f"unknown machine {name!r}; known: {sorted(MACHINES)}")
    merged = dict(MACHINES[name]["params"])
    if params:
        merged.update(params)
    prim = MACHINES[name]["fn"](**{k: v for k, v in merged.items()
                                   if k in MACHINES[name]["fn"].__code__.co_varnames}) \
        if MACHINES[name]["fn"].__code__.co_argcount else MACHINES[name]["fn"]()
    rot = {"north": 0, "east": 1, "south": 2, "west": 3}.get(facing, 0)
    prim = prim.rotated(rot)
    asm = Assembler()
    asm.place(prim)
    return asm.canvas()


def machine_notes(name: str, params: Optional[dict] = None) -> List[str]:
    if name not in MACHINES:
        return []
    merged = dict(MACHINES[name]["params"])
    if params:
        merged.update(params)
    fn = MACHINES[name]["fn"]
    prim = fn(**{k: v for k, v in merged.items() if k in fn.__code__.co_varnames}) \
        if fn.__code__.co_argcount else fn()
    return list(prim.notes)
