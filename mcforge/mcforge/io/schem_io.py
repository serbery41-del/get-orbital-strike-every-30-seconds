"""Sponge (.schem) export/import via nbtlib, schema v3.

Sponge schematics are a single volume, so a multi-region canvas is flattened
into its bounding box (gaps become air). Palette maps full blockstate strings
to indices; Data is the little-endian base-128 varint stream of palette
indices in (y, z, x) order — the Sponge convention. DataVersion 4671 (1.21.11).

Export is numpy-vectorized (index volume + per-layer varint encoding) so
massive builds (e.g. 1000x1000 capital cities, >100M cells) export in
seconds instead of a pure-Python per-cell loop.
"""

from __future__ import annotations

from datetime import datetime, timezone
from pathlib import Path
from typing import Union

import nbtlib
import numpy as np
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


def _encode_varints_np(arr: np.ndarray) -> np.ndarray:
    """Little-endian base-128 varints for a flat uint array, vectorized."""
    arr = np.asarray(arr).ravel().astype(np.uint32, copy=False)
    if arr.size == 0:
        return np.empty(0, dtype=np.uint8)
    nbytes = np.ones(arr.shape, dtype=np.int64)
    v = arr >> 7
    while v.any():
        nbytes += (v != 0)
        v >>= 7
    out = np.empty(int(nbytes.sum()), dtype=np.uint8)
    starts = np.cumsum(nbytes) - nbytes
    for lane in range(int(nbytes.max())):
        mask = nbytes > lane
        vals = ((arr[mask] >> (7 * lane)) & 0x7F).astype(np.uint8)
        cont = (nbytes[mask] > lane + 1).astype(np.uint8) << 7
        out[starts[mask] + lane] = vals | cont
    return out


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
    regions = [target] if isinstance(target, Region) else list(target.regions.values())
    bb = target.bbox()
    air = bs("air")
    if bb is None:
        (x0, y0, z0), (x1, y1, z1) = (0, 0, 0), (0, 0, 0)
        regions = []
    else:
        (x0, y0, z0), (x1, y1, z1) = bb
    sx, sy, sz = x1 - x0 + 1, y1 - y0 + 1, z1 - z0 + 1

    palette = {air: 0}
    for r in regions:
        for st in r.blocks.values():
            if st not in palette:
                palette[st] = len(palette)
    dtype = np.uint16 if len(palette) <= 65535 else np.uint32
    idx = np.zeros((sy, sz, sx), dtype=dtype)
    for r in regions:
        for (x, y, z), st in r.blocks.items():
            idx[y - y0, z - z0, x - x0] = palette[st]
    chunks = [_encode_varints_np(idx[y]) for y in range(sy)]
    data = np.concatenate(chunks) if chunks else np.empty(0, dtype=np.uint8)
    del idx, chunks

    pal = Compound({str(k): Int(v) for k, v in palette.items()})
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
        "Data": ByteArray(data),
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


# Friendly alias matching mcforge/__init__ exports.
import_schem = load_schem
