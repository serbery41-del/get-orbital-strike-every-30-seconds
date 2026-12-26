"""Place a built canvas into a live Minecraft world over RCON.

The design/build half of mcforge runs offline; this module is the
second half that runs *on the server machine*: it turns a canvas into
``/fill`` + ``/setblock`` commands (identical material+blockstate cells
are greedily merged into cuboids, capped at the vanilla fill volume)
and streams them to a local dedicated server through the RCON
protocol. The RCON password is only ever read from the local
environment -- it is never sent anywhere else.

Typical flow (on the server machine)::

    MCFORGE_RCON_PASSWORD=... mcforge place build.schem --at-player Steve --dry-run
    MCFORGE_RCON_PASSWORD=... mcforge place build.schem --at-player Steve
"""

from __future__ import annotations

import time
from pathlib import Path
from typing import Dict, Iterable, List, Optional, Sequence, Tuple

from .core.grid import BS, BuildCanvas, Region
from .rcon import RconClient

Pos = Tuple[int, int, int]
Cuboid = Tuple[Pos, Pos, BS]

DEFAULT_MAX_FILL_VOLUME = 32768  # vanilla /fill hard cap (blocks per command)
_ERROR_HINTS = ("unknown", "invalid", "failed", "cannot", "not found",
                "no player", "no such")


def canvas_blocks(canvas) -> Dict[Pos, BS]:
    """Flatten a canvas (or single Region) into one {pos: BlockState} dict."""
    if isinstance(canvas, Region):
        return dict(canvas.blocks)
    out: Dict[Pos, BS] = {}
    for region in canvas.regions.values():
        out.update(region.blocks)
    return out


def _state_key(state: BS):
    return (state.name, tuple(sorted(dict(state.props).items())))


def format_state(state: BS) -> str:
    """`name[k=v,...]` command syntax (bare name when no properties)."""
    name = state.name
    if name.startswith("minecraft:"):
        name = name[len("minecraft:"):]
    props = dict(state.props)
    if not props:
        return name
    inner = ",".join(f"{k}={props[k]}" for k in sorted(props))
    return f"{name}[{inner}]"


def group_cuboids(blocks: Dict[Pos, BS],
                  max_volume: int = DEFAULT_MAX_FILL_VOLUME) -> List[Cuboid]:
    """Partition blocks into same-state cuboids (greedy maximal growth).

    Every block ends up in exactly one cuboid; cuboids never exceed
    `max_volume` cells so each maps to a single legal /fill (or a
    /setblock when the cuboid is one cell).
    """
    groups: Dict[object, List[Pos]] = {}
    states: Dict[object, BS] = {}
    for pos, state in blocks.items():
        key = _state_key(state)
        groups.setdefault(key, []).append(pos)
        states[key] = state

    cuboids: List[Cuboid] = []
    for key, positions in groups.items():
        remaining = set(positions)
        state = states[key]
        while remaining:
            x0, y0, z0 = min(remaining, key=lambda p: (p[1], p[2], p[0]))
            x1, y1, z1 = x0, y0, z0

            def fits(nx1: int, ny1: int, nz1: int) -> bool:
                return (nx1 - x0 + 1) * (ny1 - y0 + 1) * (nz1 - z0 + 1) <= max_volume

            while (x1 + 1, y0, z0) in remaining and fits(x1 + 1, y1, z1):
                x1 += 1
            while fits(x1, y1, z1 + 1) and all(
                    (x, y0, z1 + 1) in remaining for x in range(x0, x1 + 1)):
                z1 += 1
            while fits(x1, y1 + 1, z1) and all(
                    (x, y1 + 1, z) in remaining
                    for x in range(x0, x1 + 1) for z in range(z0, z1 + 1)):
                y1 += 1
            for x in range(x0, x1 + 1):
                for y in range(y0, y1 + 1):
                    for z in range(z0, z1 + 1):
                        remaining.discard((x, y, z))
            cuboids.append(((x0, y0, z0), (x1, y1, z1), state))
    cuboids.sort(key=lambda c: (c[0][1], c[0][2], c[0][0]))
    return cuboids


def _fmt_coord(value: int, relative: bool) -> str:
    return f"~{value}" if relative else str(value)


def build_commands(blocks: Dict[Pos, BS], *,
                   at_player: Optional[str] = None,
                   at: Optional[Sequence[int]] = None,
                   offset: Sequence[int] = (0, 0, 0),
                   clear: bool = False,
                   max_volume: int = DEFAULT_MAX_FILL_VOLUME) -> List[str]:
    """Build the RCON command list for `blocks`.

    The schematic's minimum corner lands at the anchor: in front of /
    under `at_player` (relative coords via `execute at`), or at the
    absolute `at` (x, y, z). `offset` shifts the minimum corner.
    With `clear`, the bounding box is first filled with air (chunked
    under the fill volume cap).
    """
    if bool(at_player) == bool(at):
        raise ValueError("give exactly one anchor: at_player or at")
    if not blocks:
        raise ValueError("nothing to place (empty build)")
    xs = [p[0] for p in blocks]; ys = [p[1] for p in blocks]; zs = [p[2] for p in blocks]
    x0, y0, z0 = min(xs), min(ys), min(zs)
    x1, y1, z1 = max(xs), max(ys), max(zs)
    dx, dy, dz = (int(v) for v in offset)
    relative = at_player is not None
    prefix = f"execute at {at_player} run " if at_player else ""
    base = [0, 0, 0] if at is None else [int(v) for v in at]

    def pt(x: int, y: int, z: int) -> str:
        rel = (x - x0 + dx, y - y0 + dy, z - z0 + dz)
        vals = rel if relative else (base[0] + rel[0], base[1] + rel[1], base[2] + rel[2])
        return " ".join(_fmt_coord(v, relative) for v in vals)

    commands: List[str] = []
    if clear:
        span_x, span_z = x1 - x0 + 1, z1 - z0 + 1
        band = max(1, max_volume // max(1, span_x * span_z))
        y = y0
        while y <= y1:
            yb = min(y1, y + band - 1)
            commands.append(prefix + f"fill {pt(x0, y, z0)} {pt(x1, yb, z1)} air")
            y = yb + 1
    for lo, hi, state in group_cuboids(blocks, max_volume=max_volume):
        text = format_state(state)
        if lo == hi:
            commands.append(prefix + f"setblock {pt(*lo)} {text}")
        else:
            commands.append(prefix + f"fill {pt(*lo)} {pt(*hi)} {text}")
    return commands


def summarize(blocks: Dict[Pos, BS], commands: Sequence[str]) -> Dict[str, object]:
    xs = [p[0] for p in blocks]; ys = [p[1] for p in blocks]; zs = [p[2] for p in blocks]
    return {
        "blocks": len(blocks),
        "commands": len(commands),
        "size": [max(xs) - min(xs) + 1, max(ys) - min(ys) + 1, max(zs) - min(zs) + 1],
        "materials": sorted({s.name for s in blocks.values()}),
    }


def place_commands(commands: Sequence[str], *, host: str = "127.0.0.1",
                   port: int = 25575, password: str, delay_s: float = 0.05,
                   verbose: bool = False, log=print) -> Dict[str, object]:
    """Stream commands to a local RCON server; return placement stats."""
    sent = failed = 0
    failures: List[str] = []
    with RconClient(host, port, password) as client:
        for cmd in commands:
            response = client.command(cmd)
            sent += 1
            lowered = response.lower()
            if any(hint in lowered for hint in _ERROR_HINTS) and "success" not in lowered:
                failed += 1
                if len(failures) < 10:
                    failures.append(f"{cmd}  ->  {response.strip()[:160]}")
            if verbose:
                log(f"[{sent}/{len(commands)}] {cmd}  ->  {response.strip()[:120]}")
            if delay_s > 0:
                time.sleep(delay_s)
    return {"sent": sent, "failed": failed, "failures": failures}


def load_canvas(path) -> BuildCanvas:
    """Load a .schem/.litematic/.mcforge source for placing."""
    from .io.litematic_io import load_litematic
    from .io.schem_io import load_schem
    from .script import SCRIPT_SUFFIX, build_from_script, load_script

    p = Path(path)
    if p.suffix == ".schem":
        return load_schem(p)
    if p.suffix == ".litematic":
        return load_litematic(p)
    if p.suffix == SCRIPT_SUFFIX:
        canvas, _ = build_from_script(load_script(p))
        return canvas
    raise ValueError(f"unsupported build file {p} (use .schem, .litematic or .mcforge)")
