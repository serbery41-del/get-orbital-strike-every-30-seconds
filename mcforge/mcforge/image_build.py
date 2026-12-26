"""Build voxel art from an image (pixel art + extruded "statue" relief).

Two modes, both driven by Pillow with no ML dependency:

* ``pixelart`` -- a flat wall: each image pixel becomes one block,
  colour-matched to the nearest wool/concrete/terracotta block.
* ``statue`` -- a relief extrusion: the subject (everything unlike the
  corner background colour) is extruded toward the viewer by a depth
  map derived from image luminance (dark = protruding), smoothed so
  the surface reads as one carved piece rather than spikes.

This is the offline, deterministic cousin of AI-Builder-Minecraft's
``!statue``/``!pixelart``: no image-to-3D model, just colour+depth
voxelisation you can preview and validate before placing.
"""

from __future__ import annotations

from pathlib import Path
from typing import Dict, List, Optional, Sequence, Tuple

from PIL import Image

from .core.grid import BuildCanvas, Region

# (block, approx in-game average RGB) -- wool/concrete/terracotta + accents
PALETTE: List[Tuple[str, Tuple[int, int, int]]] = [
    ("white_wool", (232, 232, 232)), ("light_gray_wool", (160, 160, 160)),
    ("gray_wool", (95, 95, 95)), ("black_wool", (30, 30, 34)),
    ("brown_wool", (110, 74, 50)), ("red_wool", (165, 52, 44)),
    ("orange_wool", (216, 110, 36)), ("yellow_wool", (228, 186, 44)),
    ("lime_wool", (140, 200, 60)), ("green_wool", (70, 140, 60)),
    ("cyan_wool", (60, 160, 180)), ("light_blue_wool", (110, 170, 220)),
    ("blue_wool", (52, 76, 190)), ("purple_wool", (130, 60, 180)),
    ("magenta_wool", (190, 80, 180)), ("pink_wool", (230, 160, 180)),
    ("white_concrete", (235, 235, 235)), ("gray_concrete", (105, 105, 105)),
    ("black_concrete", (35, 35, 38)), ("red_concrete", (170, 50, 45)),
    ("orange_concrete", (215, 115, 40)), ("yellow_concrete", (230, 190, 45)),
    ("green_concrete", (80, 150, 75)), ("blue_concrete", (60, 85, 200)),
    ("purple_concrete", (120, 65, 175)),
    ("terracotta", (150, 95, 75)), ("white_terracotta", (210, 180, 165)),
    ("light_gray_terracotta", (180, 175, 170)), ("gray_terracotta", (110, 105, 100)),
    ("black_terracotta", (60, 45, 40)), ("brown_terracotta", (110, 70, 50)),
    ("red_terracotta", (145, 75, 60)), ("orange_terracotta", (200, 115, 65)),
    ("yellow_terracotta", (215, 175, 95)), ("lime_terracotta", (130, 170, 85)),
    ("green_terracotta", (95, 125, 75)), ("cyan_terracotta", (85, 130, 130)),
    ("blue_terracotta", (80, 95, 140)), ("purple_terracotta", (115, 85, 125)),
    ("magenta_terracotta", (160, 95, 120)), ("pink_terracotta", (190, 130, 120)),
    ("oak_planks", (170, 140, 92)), ("spruce_planks", (104, 82, 56)),
    ("dark_oak_planks", (88, 68, 48)), ("dirt", (134, 96, 67)),
    ("sand", (219, 207, 163)), ("gravel", (136, 130, 128)),
    ("stone", (128, 128, 128)), ("cobblestone", (118, 118, 118)),
    ("deepslate", (88, 88, 98)), ("snow_block", (240, 248, 250)),
    ("pumpkin", (206, 130, 44)), ("melon", (170, 190, 70)),
    ("hay_block", (214, 182, 92)), ("glowstone", (255, 214, 120)),
    ("sea_lantern", (200, 230, 220)), ("shroomlight", (255, 176, 84)),
]


def nearest_block(rgb: Sequence[int]) -> str:
    """Palette block with the closest colour (luminance-weighted)."""
    r, g, b = (int(v) for v in rgb[:3])
    best_name, best_d = None, None
    for name, (pr, pg, pb) in PALETTE:
        d = 0.30 * (r - pr) ** 2 + 0.59 * (g - pg) ** 2 + 0.11 * (b - pb) ** 2
        if best_d is None or d < best_d:
            best_name, best_d = name, d
    return best_name  # type: ignore[return-value]


def _corner_bg(img: Image.Image) -> Tuple[int, int, int]:
    w, h = img.size
    pts = [img.getpixel((x, y))[:3] for x in (0, w - 1) for y in (0, h - 1)]
    return tuple(sorted(c[i] for c in pts)[1] for i in range(3))  # type: ignore[return-value]


def _smooth_depth(depth: List[List[float]], passes: int = 2) -> List[List[float]]:
    h = len(depth)
    w = len(depth[0]) if h else 0
    cur = depth
    for _ in range(passes):
        nxt = [[0.0] * w for _ in range(h)]
        for y in range(h):
            for x in range(w):
                total = count = 0
                for dy in (-1, 0, 1):
                    for dx in (-1, 0, 1):
                        xx, yy = x + dx, y + dy
                        if 0 <= xx < w and 0 <= yy < h:
                            total += cur[yy][xx]
                            count += 1
                nxt[y][x] = total / count
        cur = nxt
    return cur


def build_from_image(path, *, mode: str = "statue", height: int = 48,
                     max_depth: Optional[int] = None,
                     bg_threshold: float = 28.0,
                     region_name: str = "image") -> BuildCanvas:
    """Voxelize an image file into a BuildCanvas (one region).

    `height` is the build height in blocks; width follows the image
    aspect ratio (capped at 4x height). Pixels matching the corner
    background colour (or transparent) are skipped. In statue mode,
    darker pixels extrude further toward +z (front), up to
    `max_depth` (default: height//3, min 2).
    """
    if mode not in ("statue", "pixelart"):
        raise ValueError(f"unknown mode {mode!r} (statue|pixelart)")
    src = Image.open(path).convert("RGBA")
    height = max(4, int(height))
    w0, h0 = src.size
    width = max(1, min(4 * height, round(w0 * height / max(1, h0))))
    img = src.resize((width, height), Image.LANCZOS)
    px = img.load()
    bg = _corner_bg(img)
    maxd = 1 if mode == "pixelart" else max(2, int(max_depth or height // 3))

    depth: List[List[float]] = []
    lum: List[List[float]] = []
    mask: List[List[bool]] = []
    for y in range(height):
        drow, lrow, mrow = [], [], []
        for x in range(width):
            r, g, b, a = px[x, y]
            dist = ((r - bg[0]) ** 2 + (g - bg[1]) ** 2 + (b - bg[2]) ** 2) ** 0.5
            m = a > 128 and dist > bg_threshold
            mrow.append(m)
            l = (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255.0
            lrow.append(l)
            drow.append((1.0 - l) if m else 0.0)
        depth.append(drow)
        lum.append(lrow)
        mask.append(mrow)
    if mode == "statue":
        depth = _smooth_depth(depth, passes=2)

    region = Region(region_name)
    x_off = -(width // 2)
    for row in range(height):
        y = height - 1 - row  # image top -> highest block
        for col in range(width):
            if not mask[row][col]:
                continue
            x = x_off + col
            d = 1 if mode == "pixelart" else max(1, round(depth[row][col] * maxd))
            mat = nearest_block(px[col, row][:3])
            for z in range(d):
                region.set(x, y, z, mat)
    canvas = BuildCanvas()
    canvas.add(region)
    return canvas
