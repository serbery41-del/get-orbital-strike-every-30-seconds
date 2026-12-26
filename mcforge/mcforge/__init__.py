"""mcforge — deterministic procedural Minecraft schematic generation.

Compose high-level parametric architecture on a BuildCanvas, optionally run
weathering/ruin/foundation/foliage/lighting passes, solve directional
blockstates, validate playability, render orthographic previews and export
multi-region .litematic (Litematica) and Sponge .schem files.

Everything is seeded and reproducible; no network or engine is required.
Builds can be driven from ``.mcforge`` scripts (see :mod:`mcforge.script`).
"""

from .core.blockstates import check_blockstate, solve_blockstates
from .core.grid import BS, BuildCanvas, Region, bs, parse_bs
from .core.palette import FAMILIES, MaterialFamily
from .core.validator import validate
from .io.litematic_io import export_litematic, import_litematic
from .io.schem_io import export_schem, import_schem
from .image_build import build_from_image
from .mcp_server import McpServer
from .presets import build_naive_watchtower, build_preset, build_unstable_watchtower
from .render.preview import render_contact_sheet, render_diff
from .script import McforgeScript, build_from_script, load_script

__version__ = "1.0.0"
__all__ = [
    "BS", "bs", "parse_bs", "Region", "BuildCanvas",
    "MaterialFamily", "FAMILIES",
    "solve_blockstates", "check_blockstate", "validate",
    "export_litematic", "import_litematic", "export_schem", "import_schem",
    "build_preset", "build_unstable_watchtower", "build_naive_watchtower",
    "McforgeScript", "load_script", "build_from_script",
    "render_contact_sheet", "render_diff",
    "build_from_image", "McpServer", "__version__",
]
