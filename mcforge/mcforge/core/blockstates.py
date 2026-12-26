"""Directional blockstate solver.

Inspects each block's neighbours and fills in connection/facing properties
that builders usually leave to chance:

* walls         — north/south/east/west (none|low|tall) + up
* fences, panes, iron bars — boolean N/S/E/W connections
* stairs        — corner shape (straight|inner_left|...) from side neighbours
* logs/pillars/chains — axis
* lanterns      — hanging under ceilings

Run solve_blockstates(region) after geometry+passes, before export.
check_blockstate() re-derives expectations so the validator can audit.
"""

from __future__ import annotations

from typing import Dict, Optional, Tuple

from .grid import BS, Region, bs
from .palette import short

DIRS: Dict[str, Tuple[int, int]] = {
    "north": (0, -1),
    "south": (0, 1),
    "east": (1, 0),
    "west": (-1, 0),
}
OPPOSITE = {"north": "south", "south": "north", "east": "west", "west": "east"}
_CW = {"north": "east", "east": "south", "south": "west", "west": "north"}
_CCW = {"north": "west", "west": "south", "south": "east", "east": "north"}

_NON_FULL_SUFFIXES = (
    "_stairs", "_slab", "_wall", "_fence", "_pane", "_gate", "_door",
    "_trapdoor", "_pressure_plate", "_button", "_carpet", "_sign",
    "_banner", "_bed", "_ladder", "_rail", "_chain", "_torch",
)
_NON_FULL_NAMES = {
    "lantern", "soul_lantern", "chain", "torch", "soul_torch", "vine",
    "weeping_vines", "weeping_vines_plant", "twisting_vines", "glow_lichen",
    "redstone_wire", "lever", "tripwire_hook", "string", "flower_pot",
    "campfire", "soul_campfire", "enchanting_table", "brewing_stand",
    "cauldron", "composter", "daylight_detector", "observer", "hopper",
    "iron_bars", "glass_pane", "scaffolding", "kelp", "seagrass",
    "short_grass", "tall_grass", "fern", "large_fern", "dead_bush",
    "cactus", "sugar_cane", "bamboo", "crimson_roots", "warped_roots",
    "nether_sprouts", "spore_blossom", "moss_carpet",
}


def full_name(material: str) -> str:
    s = short(material)
    return s


def is_full_cube(state: Optional[BS]) -> bool:
    """Approximate 'full solid cube' for connection purposes (air is not solid)."""
    if state is None:
        return False
    s = full_name(state.name)
    if s in _NON_FULL_NAMES:
        return False
    return not s.endswith(_NON_FULL_SUFFIXES)


def _connectable(state: BS) -> bool:
    """Blocks that walls/fences/panes connect to sideways."""
    s = full_name(state.name)
    return (
        is_full_cube(state)
        or s.endswith(("_wall", "_fence", "_pane", "_gate", "_stairs", "_slab"))
        or s in ("iron_bars",)
    )


def wall_props(region: Region, x: int, y: int, z: int, state: BS) -> Dict[str, str]:
    mine = full_name(state.name)
    props: Dict[str, str] = {}
    for dname, (dx, dz) in DIRS.items():
        n = region.get(x + dx, y, z + dz)
        if n is None:
            props[dname] = "none"
            continue
        ns = full_name(n.name)
        if ns == mine or is_full_cube(n):
            props[dname] = "low"
        elif ns.endswith("_slab"):
            props[dname] = "tall"
        elif _connectable(n):
            props[dname] = "low"
        else:
            props[dname] = "none"
    above = region.get(x, y + 1, z)
    props["up"] = "false" if is_full_cube(above) else "true"
    return props


def fence_props(region: Region, x: int, y: int, z: int) -> Dict[str, str]:
    props: Dict[str, str] = {}
    for dname, (dx, dz) in DIRS.items():
        n = region.get(x + dx, y, z + dz)
        props[dname] = "true" if (n is not None and _connectable(n)) else "false"
    return props


def _is_stair(state: Optional[BS]) -> bool:
    return state is not None and full_name(state.name).endswith("_stairs")


def stair_shape(region: Region, x: int, y: int, z: int, state: BS) -> str:
    facing = state.prop("facing", "north") or "north"
    half = state.prop("half", "bottom")
    left_dir = _CCW[facing]
    right_dir = _CW[facing]
    back = OPPOSITE[facing]

    def neighbor_shape(side_dir: str) -> Optional[str]:
        dx, dz = DIRS[side_dir]
        n = region.get(x + dx, y, z + dz)
        if not _is_stair(n) or (n.prop("half", "bottom") != half):
            return None
        nf = n.prop("facing", "north")
        if nf == facing:
            return None  # parallel run: no corner
        return nf

    left_facing = neighbor_shape(left_dir)
    if left_facing == left_dir:
        return "inner_left"
    if left_facing == back:
        return "outer_left"
    right_facing = neighbor_shape(right_dir)
    if right_facing == right_dir:
        return "inner_right"
    if right_facing == back:
        return "outer_right"
    return "straight"


LOG_LIKE_NAMES = {
    "quartz_pillar", "purpur_pillar", "polished_blackstone_pillar",
    "basalt", "smooth_basalt", "bone_block",
}


def is_log_like(state: BS) -> bool:
    s = full_name(state.name)
    return s.endswith(("_log", "_wood", "_stem")) or s in LOG_LIKE_NAMES


def is_chain(state: BS) -> bool:
    s = full_name(state.name)
    return s == "chain" or s.endswith("_chain")


def is_lantern(state: BS) -> bool:
    return full_name(state.name) in ("lantern", "soul_lantern")


def _supports_lantern(state: BS) -> bool:
    """Blocks a hanging lantern can attach to from below (full cubes,
    chains, other lanterns, and slab/stair/wall/fence undersides)."""
    s = full_name(state.name)
    return (
        is_full_cube(state)
        or is_chain(state)
        or is_lantern(state)
        or s.endswith(("_slab", "_stairs", "_wall", "_fence"))
    )

def expected_props(region: Region, x: int, y: int, z: int, state: BS) -> Dict[str, str]:
    """The properties the solver manages for this block (empty for unmanaged types)."""
    s = full_name(state.name)
    if s.endswith("_wall") and not s.endswith("_sign"):
        return wall_props(region, x, y, z, state)
    if (s.endswith("_fence") and not s.endswith("_gate")) or s.endswith("_pane") or s == "iron_bars":
        return fence_props(region, x, y, z)
    if s.endswith("_stairs"):
        return {"shape": stair_shape(region, x, y, z, state)}
    if is_log_like(state) or is_chain(state):
        return {"axis": state.prop("axis", "y")}
    if is_lantern(state):
        above = region.get(x, y + 1, z)
        hanging = above is not None and _supports_lantern(above)
        return {"hanging": "true" if hanging else "false"}
    return {}


def solve_blockstates(region: Region) -> int:
    """Rewrite solver-managed properties in place; returns how many blocks changed."""
    changed = 0
    for (x, y, z), state in list(region.blocks.items()):
        want = expected_props(region, x, y, z, state)
        if not want:
            continue
        fixed = state.with_props(**want)
        if fixed != state:
            region.blocks[(x, y, z)] = fixed
            changed += 1
    return changed


def check_blockstate(region: Region, x: int, y: int, z: int, state: BS) -> list[str]:
    """Violations for one block (empty list = valid / unmanaged)."""
    want = expected_props(region, x, y, z, state)
    out: list[str] = []
    for k, v in want.items():
        got = state.prop(k)
        if got is None:
            out.append(f"{state} at {(x, y, z)} missing {k} (want {k}={v})")
        elif got != v:
            out.append(f"{state} at {(x, y, z)} has {k}={got} (want {k}={v})")
    return out


def is_managed(state: BS) -> bool:
    s = full_name(state.name)
    return (
        s.endswith("_wall") or (s.endswith("_fence") and not s.endswith("_gate"))
        or s.endswith("_pane") or s == "iron_bars" or s.endswith("_stairs")
        or is_log_like(state) or is_chain(state) or is_lantern(state)
    )


__all__ = [
    "DIRS", "OPPOSITE", "is_full_cube", "wall_props", "fence_props",
    "stair_shape", "is_log_like", "is_chain", "is_lantern", "is_managed",
    "expected_props", "solve_blockstates", "check_blockstate", "bs",
]
