"""Core voxel storage: immutable blockstates, Regions and the multi-region BuildCanvas.

A Region stores blocks in a dict keyed by absolute (x, y, z) integer tuples.
Absence of a key means air — exporters trim each region to its tight bounding box.
"""

from __future__ import annotations

from dataclasses import dataclass, field
from typing import Dict, Iterable, Iterator, Optional, Tuple

Pos = Tuple[int, int, int]
BBox = Tuple[Pos, Pos]  # inclusive (min, max)


@dataclass(frozen=True)
class BS:
    """One immutable blockstate: namespaced material name plus sorted properties."""

    name: str
    props: Tuple[Tuple[str, str], ...] = ()

    @property
    def material(self) -> str:
        return self.name

    def with_props(self, **kw: str) -> "BS":
        d = dict(self.props)
        d.update(kw)
        return BS(self.name, tuple(sorted(d.items())))

    def prop(self, key: str, default: Optional[str] = None) -> Optional[str]:
        for k, v in self.props:
            if k == key:
                return v
        return default

    def __str__(self) -> str:
        if not self.props:
            return self.name
        inner = ",".join(f"{k}={v}" for k, v in self.props)
        return f"{self.name}[{inner}]"


def bs(name: str, **props: str) -> BS:
    """Build a BS, adding the minecraft: namespace when omitted."""
    if ":" not in name:
        name = f"minecraft:{name}"
    return BS(name, tuple(sorted((k, str(v)) for k, v in props.items())))


def parse_bs(text: str) -> BS:
    """Parse 'minecraft:oak_stairs[facing=east,half=top]' back into a BS."""
    text = text.strip()
    if "[" in text:
        base, rest = text.split("[", 1)
        inner = rest.rstrip("]")
        props: Dict[str, str] = {}
        if inner:
            for part in inner.split(","):
                k, v = part.split("=", 1)
                props[k] = v
        return bs(base, **props)
    return bs(text)


AIR = bs("air")


def _coerce(value) -> Optional[BS]:
    if value is None:
        return None
    if isinstance(value, BS):
        return None if value.name == "minecraft:air" else value
    if isinstance(value, str):
        parsed = parse_bs(value)
        return None if parsed.name == "minecraft:air" else parsed
    raise TypeError(f"expected BS, str or None, got {type(value)!r}")


class Region:
    """A named set of blocks. ``origin`` is metadata used as the export offset."""

    def __init__(self, name: str, origin: Pos = (0, 0, 0)) -> None:
        self.name = name
        self.origin: Pos = tuple(origin)
        self.blocks: Dict[Pos, BS] = {}

    # -- single-cell access -------------------------------------------------
    def set(self, x: int, y: int, z: int, value) -> None:
        v = _coerce(value)
        if v is None:
            self.blocks.pop((x, y, z), None)
        else:
            self.blocks[(x, y, z)] = v

    def get(self, x: int, y: int, z: int) -> Optional[BS]:
        return self.blocks.get((x, y, z))

    def __contains__(self, pos: Pos) -> bool:
        return pos in self.blocks

    def remove(self, x: int, y: int, z: int) -> None:
        self.blocks.pop((x, y, z), None)

    def clear(self) -> None:
        self.blocks.clear()

    def __len__(self) -> int:
        return len(self.blocks)

    # -- bulk helpers -------------------------------------------------------
    def fill_box(self, x0: int, y0: int, z0: int, x1: int, y1: int, z1: int, value) -> int:
        """Fill the inclusive box; returns blocks placed."""
        n = 0
        for x in range(min(x0, x1), max(x0, x1) + 1):
            for y in range(min(y0, y1), max(y0, y1) + 1):
                for z in range(min(z0, z1), max(z0, z1) + 1):
                    self.set(x, y, z, value)
                    n += 1
        return n

    def items(self) -> Iterator[Tuple[Pos, BS]]:
        return iter(self.blocks.items())

    def positions(self) -> Iterator[Pos]:
        return iter(self.blocks.keys())

    # -- measures -----------------------------------------------------------
    def bbox(self) -> Optional[BBox]:
        if not self.blocks:
            return None
        xs = [p[0] for p in self.blocks]
        ys = [p[1] for p in self.blocks]
        zs = [p[2] for p in self.blocks]
        return ((min(xs), min(ys), min(zs)), (max(xs), max(ys), max(zs)))

    def size(self) -> Pos:
        bb = self.bbox()
        if bb is None:
            return (0, 0, 0)
        (x0, y0, z0), (x1, y1, z1) = bb
        return (x1 - x0 + 1, y1 - y0 + 1, z1 - z0 + 1)

    def palette(self) -> list[BS]:
        return sorted(set(self.blocks.values()), key=str)

    def columns(self) -> Dict[Tuple[int, int], list[int]]:
        """Map (x, z) -> sorted list of occupied y values."""
        cols: Dict[Tuple[int, int], list[int]] = {}
        for (x, y, z) in self.blocks:
            cols.setdefault((x, z), []).append(y)
        for v in cols.values():
            v.sort()
        return cols

    def top_y(self, x: int, z: int) -> Optional[int]:
        top = None
        for (bx, by, bz) in self.blocks:
            if bx == x and bz == z and (top is None or by > top):
                top = by
        return top

    def bottom_y(self, x: int, z: int) -> Optional[int]:
        bot = None
        for (bx, by, bz) in self.blocks:
            if bx == x and bz == z and (bot is None or by < bot):
                bot = by
        return bot

    def surface_cells(self) -> Iterator[Tuple[Pos, BS]]:
        """Yield (pos, BS) for the topmost block of every column."""
        tops: Dict[Tuple[int, int], Pos] = {}
        for pos in self.blocks:
            key = (pos[0], pos[2])
            cur = tops.get(key)
            if cur is None or pos[1] > cur[1]:
                tops[key] = pos
        for pos in tops.values():
            yield pos, self.blocks[pos]

    def trimmed_copy(self, new_name: Optional[str] = None) -> "Region":
        """Copy shifted so the bounding-box minimum sits at the origin offset."""
        out = Region(new_name or self.name, self.origin)
        bb = self.bbox()
        if bb is None:
            return out
        (x0, y0, z0), _ = bb
        for (x, y, z), v in self.blocks.items():
            out.blocks[(x - x0, y - y0, z - z0)] = v
        return out

    def translated(self, dx: int, dy: int, dz: int, new_name: Optional[str] = None) -> "Region":
        out = Region(new_name or self.name, (self.origin[0] + dx, self.origin[1] + dy, self.origin[2] + dz))
        for (x, y, z), v in self.blocks.items():
            out.blocks[(x + dx, y + dy, z + dz)] = v
        return out


class BuildCanvas:
    """A named collection of Regions — the unit every helper builds on."""

    def __init__(self) -> None:
        self.regions: Dict[str, Region] = {}

    def region(self, name: str, origin: Pos = (0, 0, 0)) -> Region:
        existing = self.regions.get(name)
        if existing is None:
            existing = Region(name, origin)
            self.regions[name] = existing
        return existing

    def add(self, region: Region) -> Region:
        self.regions[region.name] = region
        return region

    def get(self, name: str) -> Optional[Region]:
        return self.regions.get(name)

    def __len__(self) -> int:
        return sum(len(r.blocks) for r in self.regions.values())

    def total_blocks(self) -> int:
        return len(self)

    def bbox(self) -> Optional[BBox]:
        mins, maxs = [], []
        for r in self.regions.values():
            bb = r.bbox()
            if bb:
                mins.append(bb[0])
                maxs.append(bb[1])
        if not mins:
            return None
        lo = tuple(min(p[i] for p in mins) for i in range(3))
        hi = tuple(max(p[i] for p in maxs) for i in range(3))
        return (lo, hi)  # type: ignore[return-value]

    def palette(self) -> list[BS]:
        seen: set[BS] = set()
        for r in self.regions.values():
            seen.update(r.blocks.values())
        return sorted(seen, key=str)

    def iter_blocks(self) -> Iterator[Tuple[str, Pos, BS]]:
        for name, r in self.regions.items():
            for pos, v in r.blocks.items():
                yield name, pos, v
