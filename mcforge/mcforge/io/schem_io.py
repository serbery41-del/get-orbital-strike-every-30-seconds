"""Sponge (.schem) export/import via nbtlib, schema v3.

Sponge schematics are a single volume, so a multi-region canvas is flattened
into its bounding box (gaps become air). Palette maps full blockstate strings
to indices; Data is the little-endian base-128 varint stream of palette
indices in (y, z, x) order — the Sponge convention. DataVersion 4671 (1.21.11).
"""

from __future__ import annotations

from datetime import datetime, timezone
from pathlib import Path
from typing import Union

import nbtlib
from nbtlib import ByteArray, Compound, Int, List, Short, String

from ..core.grid import BuildCanvas, Region, bs, parse_bs

MC_VERSION_1_21_11 = 4671


def _varint(n: int) -> bytes:
    out = bytearray()
    while True:
        b = n & 0x7F
        n >>= 7
        if n:
            out.append(b | 0x80)
        else:
            out.append(b)
            return bytes(out)


def _read_varints(data: bytes):
    vals = []
    cur = 0
    shift = 0
    for b in data:
        cur |= (b & 0x7F) << shift
        if b & 0x80:
            shift += 7
        else:
            vals.append(cur)
            cur = 0
            shift = 0
    return vals


def export_schem(target: Union[BuildCanvas, Region], path,
                 name: str = "mcforge-build", author: str = "mcforge") -> str:
    if isinstance(target, Region):
        blocks = dict(target.blocks)
        bb = target.bbox()
    else:
        blocks = {}
        for r in target.regions.values():
            blocks.update(r.blocks)
        bb = target.bbox()

    if bb is None:
        (x0, y0, z0), (x1, y1, z1) = (0, 0, 0), (0, 0, 0)
        blocks = {(0, 0, 0): bs("air")}
    else:
        (x0, y0, z0), (x1, y1, z1) = bb
    sx, sy, sz = x1 - x0 + 1, y1 - y0 + 1, z1 - z0 + 1

    air = bs("air")
    palette = {str(air): 0}
    data = bytearray()
    for y in range(sy):
        for z in range(sz):
            for x in range(sx):
                st = blocks.get((x0 + x, y0 + y, z0 + z), air)
                key = str(st)
                idx = palette.get(key)
                if idx is None:
                    idx = len(palette)
                    palette[key] = idx
                data += _varint(idx)

    pal = Compound({k: Int(v) for k, v in palette.items()})
    now = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    root = Compound({
        "Version": Short(3),
        "DataVersion": Int(MC_VERSION_1_21_11),
        "Metadata": Compound({
            "Name": String(name),
            "Author": String(author),
            "Date": String(now),
        }),
        "Offset": Compound({"X": Int(0), "Y": Int(0), "Z": Int(0)}),
        "SizeX": Int(sx), "SizeY": Int(sy), "SizeZ": Int(sz),
        "Palette": pal,
        "Data": ByteArray(list(data)),
    })
    Path(path).parent.mkdir(parents=True, exist_ok=True)
    nbtlib.File(root).save(str(path), gzipped=True)
    return str(path)


def load_schem(path) -> BuildCanvas:
    f = nbtlib.File.load(str(path), gzipped=True)
    palette_by_idx = {int(v): k for k, v in f["Palette"].items()}
    sx, sy, sz = int(f["SizeX"]), int(f["SizeY"]), int(f["SizeZ"])
    idxs = _read_varints(bytes(f["Data"]))
    r = Region("main")
    i = 0
    for y in range(sy):
        for z in range(sz):
            for x in range(sx):
                st_name = palette_by_idx[idxs[i]]
                i += 1
                if st_name != "minecraft:air":
                    r.set(x, y, z, parse_bs(st_name))
    canvas = BuildCanvas()
    canvas.add(r)
    return canvas


import_schem = load_schem
