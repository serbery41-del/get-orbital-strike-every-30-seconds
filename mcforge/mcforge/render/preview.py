"""Orthographic contact-sheet previews rendered with Pillow.

Panels: Front elevation, Side elevation, Top-down plan, depth-sorted
isometric 3/4 view with face shading, and a horizontal cutaway slice at
ground+2 for inspecting doorways and interiors.
"""

from __future__ import annotations

import hashlib
from pathlib import Path
from typing import Dict, Optional, Tuple

from PIL import Image, ImageDraw, ImageFont

from ..core.grid import BuildCanvas, Region
from ..core.palette import short

RGB = Tuple[int, int, int]

_EXACT: Dict[str, RGB] = {
    "obsidian": (26, 18, 48),
    "crying_obsidian": (38, 28, 74),
    "bedrock": (85, 85, 85),
    "stone": (128, 128, 128),
    "stone_bricks": (126, 126, 126),
    "cracked_stone_bricks": (108, 108, 108),
    "mossy_stone_bricks": (110, 122, 102),
    "cobblestone": (118, 118, 118),
    "mossy_cobblestone": (104, 116, 96),
    "deepslate": (84, 84, 92),
    "cobbled_deepslate": (96, 96, 106),
    "deepslate_bricks": (92, 92, 104),
    "cracked_deepslate_bricks": (78, 78, 90),
    "cracked_deepslate_tiles": (64, 64, 74),
    "chiseled_deepslate": (90, 90, 102),
    "deepslate_tiles": (72, 72, 82),
    "polished_deepslate": (88, 88, 98),
    "blackstone": (66, 56, 66),
    "polished_blackstone": (78, 66, 80),
    "polished_blackstone_bricks": (84, 72, 86),
    "chiseled_polished_blackstone": (92, 80, 94),
    "blackstone_bricks": (76, 68, 80),
    "grass_block": (106, 176, 84),
    "dirt": (134, 96, 67),
    "coarse_dirt": (122, 98, 76),
    "podzol": (108, 84, 60),
    "moss_block": (94, 140, 84),
    "moss_carpet": (96, 142, 82),
    "sand": (219, 207, 163),
    "red_sand": (190, 120, 84),
    "sandstone": (216, 204, 158),
    "oak_log": (104, 82, 52),
    "oak_planks": (168, 136, 84),
    "oak_leaves": (72, 140, 62),
    "spruce_log": (84, 64, 44),
    "spruce_planks": (118, 94, 66),
    "spruce_leaves": (56, 104, 66),
    "birch_log": (206, 198, 180),
    "birch_planks": (190, 176, 142),
    "birch_leaves": (96, 150, 74),
    "jungle_log": (122, 98, 64),
    "jungle_planks": (170, 128, 84),
    "dark_oak_log": (72, 56, 40),
    "dark_oak_planks": (106, 90, 68),
    "glass": (196, 232, 238),
    "tinted_glass": (52, 54, 66),
    "glass_pane": (200, 234, 240),
    "iron_bars": (168, 172, 178),
    "lantern": (255, 196, 96),
    "soul_lantern": (120, 220, 230),
    "torch": (255, 190, 90),
    "glowstone": (255, 214, 120),
    "gold_block": (250, 210, 80),
    "diamond_block": (110, 230, 220),
    "emerald_block": (84, 220, 120),
    "iron_block": (216, 218, 220),
    "coal_block": (40, 40, 40),
    "netherrack": (112, 52, 52),
    "nether_bricks": (88, 46, 52),
    "soul_sand": (84, 66, 54),
    "magma_block": (196, 96, 44),
    "end_stone": (218, 224, 170),
    "end_stone_bricks": (200, 208, 156),
    "purpur_block": (168, 136, 178),
    "quartz_block": (232, 228, 220),
    "prismarine": (128, 188, 176),
    "dark_prismarine": (64, 128, 116),
    "ice": (170, 210, 240),
    "packed_ice": (150, 190, 230),
    "snow_block": (240, 248, 250),
    "terracotta": (164, 108, 84),
    "red_terracotta": (150, 84, 66),
    "white_concrete": (230, 230, 230),
    "gray_concrete": (120, 120, 120),
    "black_concrete": (44, 44, 48),
    "red_concrete": (170, 52, 48),
    "white_wool": (232, 232, 232),
    "red_wool": (170, 50, 46),
    "black_wool": (44, 44, 48),
    "cactus": (62, 128, 62),
    "gravel": (136, 130, 128),
    "calcite": (232, 230, 212),
    "diorite": (172, 172, 162),
    "polished_diorite": (192, 192, 182),
    "smooth_stone": (152, 152, 152),
    "shroomlight": (255, 176, 84),
    "bone_block": (232, 226, 204),
    "clay": (152, 160, 178),
    "bookshelf": (140, 118, 84),
    "crafting_table": (170, 140, 92),
    "furnace": (130, 130, 130),
    "tnt": (206, 96, 56),
    "hay_block": (214, 182, 92),
    "water": (52, 95, 220),
    "campfire": (160, 120, 80),
    "cauldron": (96, 96, 104),
    "pumpkin": (206, 130, 44),
    "melon": (170, 190, 70),
    "slime_block": (120, 200, 130),
    "honey_block": (224, 164, 56),
    "dripstone_block": (148, 116, 92),
    "pointed_dripstone": (160, 128, 102),
}

_KEYWORD_RULES = [
    ("obsidian", (26, 18, 48)),
    ("deepslate", (92, 92, 104)),
    ("blackstone", (72, 62, 76)),
    ("mossy", (102, 118, 100)),
    ("cracked", (100, 100, 100)),
    ("cobble", (118, 118, 118)),
    ("stone", (128, 128, 128)),
    ("chiseled", (126, 126, 126)),
    ("polished", (132, 132, 132)),
    ("bricks", (120, 104, 92)),
    ("glass", (196, 232, 238)),
    ("lantern", (255, 196, 96)),
    ("torch", (255, 190, 90)),
    ("glowstone", (255, 214, 120)),
    ("leaves", (78, 144, 66)),
    ("vine", (84, 150, 78)),
    ("grass", (106, 176, 84)),
    ("dirt", (134, 96, 67)),
    ("sand", (219, 207, 163)),
    ("oak", (140, 112, 72)),
    ("spruce", (96, 76, 56)),
    ("birch", (192, 180, 150)),
    ("jungle", (140, 112, 74)),
    ("dark_oak", (92, 72, 52)),
    ("cherry", (216, 168, 182)),
    ("mangrove", (124, 84, 70)),
    ("crimson", (168, 72, 92)),
    ("warped", (66, 156, 160)),
    ("terracotta", (164, 108, 84)),
    ("concrete", (150, 150, 150)),
    ("wool", (210, 210, 210)),
    ("planks", (164, 134, 88)),
    ("log", (110, 88, 58)),
    ("quartz", (232, 228, 220)),
    ("prismarine", (128, 188, 176)),
    ("purpur", (168, 136, 178)),
    ("ice", (170, 210, 240)),
    ("snow", (240, 248, 250)),
    ("nether", (112, 60, 60)),
    ("end_stone", (218, 224, 170)),
    ("copper", (196, 128, 96)),
    ("iron", (180, 182, 186)),
    ("gold", (240, 200, 84)),
    ("diamond", (110, 220, 210)),
    ("emerald", (84, 210, 120)),
    ("redstone", (200, 40, 40)),
    ("lapis", (72, 100, 196)),
]


def color_for(material: str) -> RGB:
    s = short(material)
    if s in _EXACT:
        return _EXACT[s]
    for key, rgb in _KEYWORD_RULES:
        if key in s:
            return rgb
    if s.endswith("_stairs") or s.endswith("_slab"):
        base = s.rsplit("_", 1)[0]
        return color_for(base)
    if s.endswith(("_wall", "_fence", "_door", "_trapdoor", "_bars", "_pane")):
        base = s.rsplit("_", 1)[0]
        return color_for(base)
    h = int(hashlib.md5(s.encode()).hexdigest()[:6], 16)
    return (90 + (h & 0x3F), 90 + ((h >> 6) & 0x3F), 100 + ((h >> 12) & 0x3F))


def _shade(rgb: RGB, f: float) -> RGB:
    return tuple(max(0, min(255, int(c * f))) for c in rgb)  # type: ignore[return-value]


def _blocks_of(canvas) -> Dict[Tuple[int, int, int], str]:
    if isinstance(canvas, BuildCanvas):
        out: Dict[Tuple[int, int, int], str] = {}
        for r in canvas.regions.values():
            if r.bbox() is None:
                continue
            for pos, st in r.blocks.items():
                out[pos] = st.name
        return out
    if isinstance(canvas, Region):
        return {pos: st.name for pos, st in canvas.blocks.items()}
    raise TypeError("expected BuildCanvas or Region")


def _font(size: int):
    try:
        return ImageFont.load_default(size=size)
    except TypeError:
        return ImageFont.load_default()


def _draw_grid(draw: ImageDraw.ImageDraw, cells, ox: int, oy: int, cell: float,
               default_bg=(52, 52, 60)):
    for (cx, cy), rgb in cells.items():
        x0 = ox + cx * cell
        y0 = oy + cy * cell
        draw.rectangle([x0, y0, x0 + cell - 0.5, y0 + cell - 0.5], fill=rgb if rgb else default_bg)


def render_contact_sheet(canvas, out_path) -> str:
    """Render Front/Side/Top/Isometric/Cutaway panels to one PNG."""
    blocks = _blocks_of(canvas)
    if not blocks:
        img = Image.new("RGB", (640, 200), (26, 26, 32))
        ImageDraw.Draw(img).text((20, 20), "empty canvas", fill=(220, 220, 220))
        img.save(out_path)
        return str(out_path)

    xs = [p[0] for p in blocks]; ys = [p[1] for p in blocks]; zs = [p[2] for p in blocks]
    x0, x1 = min(xs), max(xs); y0, y1 = min(ys), max(ys); z0, z1 = min(zs), max(zs)
    sx, sy, sz = x1 - x0 + 1, y1 - y0 + 1, z1 - z0 + 1

    # Front: max-z block per (x,y)
    front: Dict[Tuple[int, int], RGB] = {}
    for (x, y, z) in sorted(blocks.keys(), key=lambda p: -p[2]):
        front.setdefault((x - x0, y1 - y), color_for(blocks[(x, y, z)]))
    # Side: max-x block per (z,y)
    side: Dict[Tuple[int, int], RGB] = {}
    for (x, y, z) in sorted(blocks.keys(), key=lambda p: -p[0]):
        side.setdefault((z - z0, y1 - y), color_for(blocks[(x, y, z)]))
    # Top: max-y block per (x,z)
    top: Dict[Tuple[int, int], RGB] = {}
    for (x, y, z) in sorted(blocks.keys(), key=lambda p: -p[1]):
        top.setdefault((x - x0, z - z0), color_for(blocks[(x, y, z)]))
    # Cutaway a quarter of the height up (above foundations/underground):
    # block color, else darker under-block, else void
    cut_y = y0 + max(2, sy // 4)
    cutaway: Dict[Tuple[int, int], RGB] = {}
    for x in range(x0, x1 + 1):
        for z in range(z0, z1 + 1):
            here = blocks.get((x, cut_y, z))
            if here:
                cutaway[(x - x0, z - z0)] = color_for(here)
            else:
                under = blocks.get((x, cut_y - 1, z)) or blocks.get((x, cut_y - 2, z))
                cutaway[(x - x0, z - z0)] = _shade(color_for(under), 0.45) if under else (38, 38, 46)

    PANEL = 560
    GAP = 24
    LABEL = 34
    W = PANEL * 3 + GAP * 4
    H = (PANEL + LABEL) * 2 + GAP * 3
    img = Image.new("RGB", (W, H), (26, 26, 32))
    draw = ImageDraw.Draw(img)
    font = _font(26)

    def panel(slot: int, title: str, grid: Dict[Tuple[int, int], RGB], gw: int, gh: int):
        col, row = slot % 3, slot // 3
        ox = GAP + col * (PANEL + GAP)
        oy = GAP + row * (PANEL + LABEL + GAP)
        draw.rectangle([ox - 6, oy - 6, ox + PANEL + 6, oy + PANEL + 6], outline=(90, 90, 104), width=2)
        draw.text((ox, oy - LABEL + 4), title, fill=(230, 230, 235), font=font)
        cell = min(PANEL / max(gw, 1), PANEL / max(gh, 1))
        gx = ox + (PANEL - gw * cell) / 2
        gy = oy + (PANEL - gh * cell) / 2
        _draw_grid(draw, grid, gx, gy, cell)

    panel(0, "Front Elevation", front, sx, sy)
    panel(1, "Side Elevation", side, sz, sy)
    panel(2, "Top Plan", top, sx, sz)

    # Isometric panel (slot 3): painter-sorted dimetric blocks
    slot = 3
    col, row = slot % 3, slot // 3
    ox = GAP + col * (PANEL + GAP)
    oy = GAP + row * (PANEL + LABEL + GAP)
    draw.rectangle([ox - 6, oy - 6, ox + PANEL + 6, oy + PANEL + 6], outline=(90, 90, 104), width=2)
    draw.text((ox, oy - LABEL + 4), "Isometric", fill=(230, 230, 235), font=font)
    span = sx + sz
    # fit both the projected width (span * tw/2) and height (span * tw/4 + sy * tw)
    tw = max(2.0, min(2 * PANEL / max(span, 1), PANEL / max(span / 4.0 + sy, 1)))
    a = tw / 2.0
    b = tw / 4.0
    iso_ox = ox + PANEL / 2
    iso_oy = oy + PANEL - (span * b) - 10
    ordered = sorted(blocks.keys(), key=lambda p: (p[0] + p[2], p[1]))
    for (x, y, z) in ordered:
        rgb = color_for(blocks[(x, y, z)])
        cxp = iso_ox + (x - z) * a
        cyp = iso_oy + (x + z) * b - (y - y0) * tw
        top_pt = [(cxp, cyp - b), (cxp + a, cyp), (cxp, cyp + b), (cxp - a, cyp)]
        left_pt = [(cxp - a, cyp), (cxp, cyp + b), (cxp, cyp + b + tw), (cxp - a, cyp + tw)]
        right_pt = [(cxp, cyp + b), (cxp + a, cyp), (cxp + a, cyp + tw), (cxp, cyp + b + tw)]
        if (x, y + 1, z) not in blocks:
            draw.polygon(top_pt, fill=_shade(rgb, 1.05))
        if (x, y, z + 1) not in blocks:
            draw.polygon(left_pt, fill=_shade(rgb, 0.78))
        if (x + 1, y, z) not in blocks:
            draw.polygon(right_pt, fill=_shade(rgb, 0.6))

    panel(4, f"Cutaway y={cut_y}", cutaway, sx, sz)

    Path(out_path).parent.mkdir(parents=True, exist_ok=True)
    img.save(out_path)
    return str(out_path)


def render_diff(old_canvas, new_canvas, out_path) -> Dict[str, int]:
    """Front-elevation diff sheet: green=added, red=removed, orange=changed,
    material colours dimmed=unchanged. Returns per-category counts."""
    old_blocks = _blocks_of(old_canvas)
    new_blocks = _blocks_of(new_canvas)
    all_pos = set(old_blocks) | set(new_blocks)
    if not all_pos:
        Image.new("RGB", (320, 200), (26, 26, 32)).save(out_path)
        return {"added": 0, "removed": 0, "changed": 0, "unchanged": 0}
    xs = [p[0] for p in all_pos]; ys = [p[1] for p in all_pos]
    x0, x1 = min(xs), max(xs); y0, y1 = min(ys), max(ys)
    sw, sh = x1 - x0 + 1, y1 - y0 + 1

    def front(blocks):
        grid = {}
        for (x, y, z) in sorted(blocks, key=lambda p: -p[2]):
            grid.setdefault((x, y), blocks[(x, y, z)])
        return grid

    old_f, new_f = front(old_blocks), front(new_blocks)
    counts = {"added": 0, "removed": 0, "changed": 0, "unchanged": 0}
    for (x, y, z), name in new_blocks.items():
        if (x, y, z) not in old_blocks:
            counts["added"] += 1
        elif short(old_blocks[(x, y, z)]) != short(name):
            counts["changed"] += 1
        else:
            counts["unchanged"] += 1
    for pos in old_blocks:
        if pos not in new_blocks:
            counts["removed"] += 1

    cell = max(6, min(28, 900 // max(sw, 1), 900 // max(sh, 1)))
    W, H = sw * cell + 40, sh * cell + 80
    img = Image.new("RGB", (W, H), (26, 26, 32))
    draw = ImageDraw.Draw(img)
    draw.text((16, 10), f"DIFF  +{counts['added']} added  -{counts['removed']} removed  "
                         f"~{counts['changed']} changed  ={counts['unchanged']} same",
              fill=(230, 230, 235))
    for (x, y) in set(old_f) | set(new_f):
        o, n = old_f.get((x, y)), new_f.get((x, y))
        if o is not None and n is not None and short(o) == short(n):
            rgb = _shade(color_for(n), 0.5)
        elif o is not None and n is not None:
            rgb = (255, 160, 40)      # changed material
        elif n is not None:
            rgb = (70, 220, 90)       # added
        else:
            rgb = (230, 60, 60)       # removed
        cx, cy = 20 + (x - x0) * cell, 50 + (y1 - y) * cell
        draw.rectangle([cx, cy, cx + cell - 1, cy + cell - 1], fill=rgb)
    Path(out_path).parent.mkdir(parents=True, exist_ok=True)
    img.save(out_path)
    return counts
