"""``.mcforge`` build scripts.

A ``.mcforge`` file is mcforge's own declarative script format: a JSON
document (full-line ``#`` comments allowed) describing one build — preset,
seed, material family and pipeline options. This is the file agents and
users author and share; the CLI compiles it into ``.litematic``/``.schem``.

Example (``watchtower.mcforge``)::

    # ruined watchtower, seed 42
    {
      "format": "mcforge/1",
      "name": "unstable_watchtower",
      "preset": "unstable_watchtower",
      "seed": 42,
      "family": "UNSTABLE_CASTLE",
      "options": {"ruin_strength": 0.5, "rubble_count": 36}
    }
"""

from __future__ import annotations

import json
from dataclasses import dataclass, field
from pathlib import Path
from typing import Dict, Optional, Tuple, Union

from .core.grid import BuildCanvas
from .core.palette import get_family
from .presets import DEFAULT_OPTIONS, build_preset

SCRIPT_FORMAT = "mcforge/1"
SCRIPT_SUFFIX = ".mcforge"
_ALLOWED_KEYS = {"format", "name", "preset", "seed", "family", "options",
                 "description", "author"}


@dataclass
class McforgeScript:
    """A parsed ``.mcforge`` build script."""

    path: Path
    name: str
    preset: str = "unstable_watchtower"
    seed: int = 42
    family: str = "UNSTABLE_CASTLE"
    options: Dict[str, object] = field(default_factory=dict)
    description: str = ""
    author: str = "mcforge"

    def to_dict(self) -> Dict[str, object]:
        return {
            "format": SCRIPT_FORMAT,
            "name": self.name,
            "preset": self.preset,
            "seed": self.seed,
            "family": self.family,
            "options": dict(self.options),
            "description": self.description,
            "author": self.author,
        }


def _strip_comment_lines(text: str) -> str:
    return "\n".join(
        line for line in text.splitlines() if not line.lstrip().startswith("#")
    )


def load_script(path: Union[str, Path]) -> McforgeScript:
    """Parse and validate a ``.mcforge`` script file."""
    p = Path(path)
    if p.suffix != SCRIPT_SUFFIX:
        raise ValueError(
            f"mcforge script must end in {SCRIPT_SUFFIX!r}, got {p.name!r}"
        )
    if not p.exists():
        raise FileNotFoundError(f"mcforge script not found: {p}")
    try:
        data = json.loads(_strip_comment_lines(p.read_text(encoding="utf-8")))
    except json.JSONDecodeError as exc:
        raise ValueError(f"invalid JSON in {p}: {exc}") from exc
    if not isinstance(data, dict):
        raise ValueError(f"{p}: top level must be a JSON object")

    unknown = sorted(set(data) - _ALLOWED_KEYS)
    if unknown:
        raise ValueError(
            f"{p}: unknown key(s): {', '.join(unknown)}; "
            f"allowed: {', '.join(sorted(_ALLOWED_KEYS))}"
        )
    fmt = data.get("format", SCRIPT_FORMAT)
    if fmt not in (SCRIPT_FORMAT, "mcforge"):
        raise ValueError(f"{p}: unsupported format {fmt!r} (expected {SCRIPT_FORMAT!r})")

    seed = data.get("seed", 42)
    if isinstance(seed, bool) or not isinstance(seed, int):
        raise ValueError(f"{p}: 'seed' must be an integer, got {seed!r}")

    family = str(data.get("family", "UNSTABLE_CASTLE"))
    get_family(family)  # validates eagerly

    options = data.get("options", {})
    if not isinstance(options, dict):
        raise ValueError(f"{p}: 'options' must be an object")
    bad_options = sorted(set(options) - set(DEFAULT_OPTIONS))
    if bad_options:
        raise ValueError(
            f"{p}: unknown option(s): {', '.join(bad_options)}; "
            f"known: {', '.join(sorted(DEFAULT_OPTIONS))}"
        )

    return McforgeScript(
        path=p,
        name=str(data.get("name") or p.stem),
        preset=str(data.get("preset", "unstable_watchtower")),
        seed=seed,
        family=family,
        options=dict(options),
        description=str(data.get("description", "")),
        author=str(data.get("author", "mcforge")),
    )


def write_script(path: Union[str, Path], script: McforgeScript) -> str:
    """Write a McforgeScript back to a ``.mcforge`` file (JSON, indent 2)."""
    p = Path(path)
    if p.suffix != SCRIPT_SUFFIX:
        raise ValueError(f"mcforge script must end in {SCRIPT_SUFFIX!r}, got {p.name!r}")
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(json.dumps(script.to_dict(), indent=2) + "\n", encoding="utf-8")
    return str(p)


def build_from_script(
    script: McforgeScript,
    seed_override: Optional[int] = None,
    family_override: Optional[str] = None,
) -> Tuple[BuildCanvas, Dict[str, object]]:
    """Compile a script to a BuildCanvas; returns (canvas, metadata)."""
    seed = script.seed if seed_override is None else int(seed_override)
    family = family_override or script.family
    canvas = build_preset(script.preset, seed=seed, family_name=family,
                          options=script.options)
    metadata = {
        "script": str(script.path),
        "name": script.name,
        "preset": script.preset,
        "seed": seed,
        "family": family,
        "options": dict(script.options),
    }
    return canvas, metadata


__all__ = [
    "SCRIPT_FORMAT",
    "SCRIPT_SUFFIX",
    "McforgeScript",
    "load_script",
    "write_script",
    "build_from_script",
]
