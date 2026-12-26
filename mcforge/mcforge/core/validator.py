"""Playability validation: blockstate validity, clearance, floating
clusters and lighting coverage. Returns plain JSON-serializable dicts."""

from __future__ import annotations

from collections import deque
from typing import Dict, List, Optional, Tuple

from .blockstates import DIRS, check_blockstate, is_full_cube, is_managed
from .grid import BS, BuildCanvas, Region
from .palette import short

LIGHT_MATERIALS = {
    "lantern", "soul_lantern", "torch", "soul_torch", "glowstone",
    "sea_lantern", "shroomlight", "end_rod", "candle", "campfire",
    "soul_campfire", "magma_block", "lit_furnace", "redstone_lamp",
    "end_crystal", "beacon", "conduit",
}

_NEIGHBORS6 = [(1, 0, 0), (-1, 0, 0), (0, 1, 0), (0, -1, 0), (0, 0, 1), (0, 0, -1)]


def _components(region: Region) -> List[List[Tuple[int, int, int]]]:
    """6-connected components of non-air blocks."""
    unvisited = set(region.blocks.keys())
    comps: List[List[Tuple[int, int, int]]] = []
    while unvisited:
        start = unvisited.pop()
        comp = [start]
        queue = deque([start])
        while queue:
            x, y, z = queue.popleft()
            for dx, dy, dz in _NEIGHBORS6:
                nb = (x + dx, y + dy, z + dz)
                if nb in unvisited:
                    unvisited.discard(nb)
                    comp.append(nb)
                    queue.append(nb)
        comps.append(comp)
    return comps


def floating_clusters(region: Region) -> List[Dict]:
    """Components that never reach the region's lowest layer (they float)."""
    bb = region.bbox()
    if bb is None:
        return []
    ground_y = bb[0][1]
    out: List[Dict] = []
    for comp in _components(region):
        min_y = min(p[1] for p in comp)
        if min_y > ground_y:
            out.append({
                "size": len(comp),
                "min_y": min_y,
                "example": list(comp[0]),
            })
    out.sort(key=lambda d: -d["size"])
    return out


def clearance_report(region: Region) -> Dict:
    """Stair headroom (>=2 air above) and doorway passability checks."""
    stair_failures: List[str] = []
    stair_total = 0
    door_total = 0
    door_failures: List[str] = []
    for (x, y, z), state in region.blocks.items():
        s = short(state.name)
        if s.endswith("_stairs"):
            stair_total += 1
            if region.get(x, y + 1, z) is not None or region.get(x, y + 2, z) is not None:
                stair_failures.append(f"stair at {(x, y, z)} lacks 2-block headroom")
        if s.endswith("_door"):
            door_total += 1
            facing = state.prop("facing", "north") or "north"
            dx, dz = DIRS.get(facing, (0, -1))
            blocked = False
            for dy in (0, 1):
                cell = region.get(x + dx, y + dy, z + dz)
                if cell is not None and short(cell.name) not in ("air",):
                    blocked = True
            back_facing_exists = region.get(x - dx, y, z - dz) is not None
            if blocked or not back_facing_exists:
                door_failures.append(f"door at {(x, y, z)} facing {facing} is blocked")
    return {
        "stairs_checked": stair_total,
        "stairs_without_headroom": len(stair_failures),
        "stair_failures_sample": stair_failures[:8],
        "doors_checked": door_total,
        "doors_blocked": len(door_failures),
        "door_failures_sample": door_failures[:8],
    }


def lighting_coverage(region: Region, radius: int = 7) -> float:
    """Fraction of walkable surface cells within Manhattan `radius` of a light."""
    lights = [p for p, st in region.blocks.items() if short(st.name) in LIGHT_MATERIALS]
    floors = [p for p, st in region.surface_cells() if is_full_cube(st)]
    if not floors:
        return 1.0
    if not lights:
        return 0.0
    lit = 0
    for (x, y, z) in floors:
        for (lx, ly, lz) in lights:
            if abs(x - lx) + abs(y - ly) + abs(z - lz) <= radius:
                lit += 1
                break
    return lit / len(floors)


def blockstate_validity(region: Region) -> Dict:
    managed = 0
    violations: List[str] = []
    for (x, y, z), state in region.blocks.items():
        if is_managed(state):
            managed += 1
            violations.extend(check_blockstate(region, x, y, z, state))
    invalid_blocks = len({v.split(" at ")[-1] for v in violations}) if violations else 0
    return {
        "managed_blocks": managed,
        "valid_blocks": managed - invalid_blocks,
        "invalid_blocks": invalid_blocks,
        "violation_count": len(violations),
        "violations_sample": violations[:10],
        "validity_ratio": (1.0 - invalid_blocks / managed) if managed else 1.0,
    }


def _region_report(region: Region) -> Dict:
    bb = region.bbox()
    floaters = floating_clusters(region)
    materials = sorted({short(st.name) for st in region.blocks.values()})
    return {
        "blocks": len(region.blocks),
        "unique_materials": len(materials),
        "bbox": {"min": list(bb[0]), "max": list(bb[1])} if bb else None,
        "size": list(region.size()),
        "blockstate_validity": blockstate_validity(region),
        "clearance": clearance_report(region),
        "floating_clusters": len(floaters),
        "floating_blocks": sum(f["size"] for f in floaters),
        "floating_sample": floaters[:5],
        "lighting_coverage": round(lighting_coverage(region), 4),
    }


def validate(canvas: BuildCanvas) -> Dict:
    """Full structural report for a canvas (JSON-serializable)."""
    per_region = {name: _region_report(r) for name, r in canvas.regions.items()}
    materials = sorted({short(st.name) for _, _, st in canvas.iter_blocks()})
    states = {str(st) for _, _, st in canvas.iter_blocks()}
    bb = canvas.bbox()
    total_validity = blockstate_validity_all(canvas)
    return {
        "total_blocks": canvas.total_blocks(),
        "unique_materials": len(materials),
        "materials": materials,
        "unique_blockstates": len(states),
        "bounding_box": {"min": list(bb[0]), "max": list(bb[1])} if bb else None,
        "blockstate_validity": total_validity,
        "regions": per_region,
    }


def blockstate_validity_all(canvas: BuildCanvas) -> Dict:
    managed = 0
    bad = 0
    samples: List[str] = []
    for name, region in canvas.regions.items():
        for (x, y, z), state in region.blocks.items():
            if is_managed(state):
                managed += 1
                v = check_blockstate(region, x, y, z, state)
                if v:
                    bad += 1
                    if len(samples) < 10:
                        samples.append(f"{name}:{v[0]}")
    return {
        "managed_blocks": managed,
        "valid_blocks": managed - bad,
        "invalid_blocks": bad,
        "validity_ratio": (1.0 - bad / managed) if managed else 1.0,
        "violations_sample": samples,
    }
