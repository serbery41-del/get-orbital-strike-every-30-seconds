"""Build voxel art from an image (pixel art + extruded "statue" relief).

Two modes, both driven by Pillow with no ML dependency:

* ``pixelart`` -- a flat wall: each image pixel becomes one block,
  colour-matched to the nearest wool/concrete/terracotta block.
* ``statue`` -- a free-standing relief with a shaped back: the subject
  is extruded around a centre plane by a depth map. Depth modes:

  - ``combined`` (default): silhouette distance transform modulated
    by luminance -- thick/rounded in the middle, dark areas prouder.
  - ``luminance``: darker pixel = further forward (classic relief).
  - ``distance``: pure inflated-silhouette rounding.

  The back bulges by `back_factor` x the front depth, so the piece
  reads as a carved statue from behind too, and `hollow` keeps only a
  shell (front/back skins) to save blocks on big pieces. Optional
  Floyd-Steinberg dithering smooths colour gradients across the
  limited block palette.

Close inspection (the "smart" path): before voxelizing, the image is
analyzed pixel-by-pixel — background removed via border-touching color clusters,
colors segmented into clusters, local texture variance and edges
measured, and left-right symmetry detected. Materials are then
classified per voxel with texture/context rules (smooth saturated ->
flat concrete/wool, noisy gray -> stone family, noisy green ->
foliage), optionally biased by a researched brief (see research.py:
preferred blocks for the subject win). Symmetry completion mirrors
the better half onto a noisy/occluded side, and support pillars grow
under overhangs so the result passes floating-cluster validation.
"""

from __future__ import annotations

from collections import deque
from typing import List, Optional, Sequence, Tuple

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
    # inspection-pass additions: realistic/photo subjects need stone/metal/foliage reads
    ("oak_leaves", (62, 116, 44)), ("moss_block", (94, 116, 66)),
    ("grass_block", (124, 172, 84)), ("stone_bricks", (122, 122, 122)),
    ("cracked_stone_bricks", (104, 104, 104)), ("smooth_stone", (150, 150, 150)),
    ("calcite", (224, 222, 216)), ("quartz_block", (232, 226, 218)),
    ("sandstone", (216, 202, 158)), ("clay", (160, 164, 178)),
    ("copper_block", (180, 110, 80)), ("oxidized_copper", (95, 165, 140)),
    ("gold_block", (250, 220, 90)), ("iron_block", (220, 220, 224)),
    ("bone_block", (226, 220, 200)),
]

# Rocky read by luminance once texture says "noisy gray, not flat paint".
_ROCKY = [(0.35, "deepslate"), (0.55, "cobblestone"), (0.75, "stone_bricks"), (2.0, "smooth_stone")]


def nearest_block(rgb: Sequence[int], preferred=None) -> Tuple[str, Tuple[int, int, int]]:
    """Palette (block, rgb) closest to the given colour (luminance-weighted).

    `preferred` (a container of block names, e.g. from a researched brief)
    restricts the match to those blocks when any are in the palette — a
    copper statue should actually be copper, not the nearest gray wool.
    """
    r, g, b = (int(v) for v in rgb[:3])
    pool = [(n, c) for n, c in PALETTE if not preferred or n in preferred] or PALETTE
    best_name, best_rgb, best_d = pool[0][0], pool[0][1], None
    for name, (pr, pg, pb) in pool:
        d = 0.30 * (r - pr) ** 2 + 0.59 * (g - pg) ** 2 + 0.11 * (b - pb) ** 2
        if best_d is None or d < best_d:
            best_name, best_rgb, best_d = name, (pr, pg, pb), d
    return best_name, best_rgb


def classify_block(rgb, *, variance: float, edge: bool, preferred=None) -> str:
    """One voxel's material from close inspection: color + texture + context.

    Researched preferences win outright. Otherwise texture rules read the
    pixel like a human would: noisy desaturated mid-gray is rock (shaded by
    luminance), noisy green is foliage, a hard edge gets a darker outline
    tone, and everything smooth falls back to nearest-color.
    """
    r, g, b = (float(v) for v in rgb[:3])
    lum = (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255.0
    mx, mn = max(r, g, b), min(r, g, b)
    sat = (mx - mn) / mx if mx > 0 else 0.0
    if preferred:
        return nearest_block((r, g, b), preferred=preferred)[0]
    if g > r and g > b and sat > 0.22:
        if variance > 0.04:
            return "oak_leaves" if lum < 0.45 else "moss_block"
        return nearest_block((r, g, b))[0]
    if sat < 0.22 and 0.12 < lum < 0.92 and variance > 0.03:
        for limit, name in _ROCKY:
            if lum <= limit:
                return name
    if edge:
        return nearest_block((r * 0.72, g * 0.72, b * 0.72))[0]
    return nearest_block((r, g, b))[0]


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


def _distance_transform(mask: List[List[bool]]) -> List[List[int]]:
    """Manhattan distance (in cells) from each masked pixel to the
    nearest unmasked/out-of-bounds neighbour. BFS multi-source."""
    h = len(mask)
    w = len(mask[0]) if h else 0
    dist = [[0] * w for _ in range(h)]
    queue = deque()
    for y in range(h):
        for x in range(w):
            if not mask[y][x]:
                continue
            edge = any(not (0 <= x + dx < w and 0 <= y + dy < h)
                       or not mask[y + dy][x + dx]
                       for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1)))
            if edge:
                dist[y][x] = 1
                queue.append((x, y))
    while queue:
        x, y = queue.popleft()
        for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1)):
            xx, yy = x + dx, y + dy
            if 0 <= xx < w and 0 <= yy < h and mask[yy][xx] and dist[yy][xx] == 0:
                dist[yy][xx] = dist[y][x] + 1
                queue.append((xx, yy))
    return dist


def _dithered_materials(img: Image.Image) -> List[List[str]]:
    """Floyd-Steinberg dithering of the whole image into palette blocks."""
    w, h = img.size
    px = img.load()
    buf = [[[float(px[x, y][i]) for i in range(3)] for x in range(w)] for y in range(h)]
    out: List[List[str]] = []
    for y in range(h):
        row = []
        for x in range(w):
            cur = [max(0.0, min(255.0, v)) for v in buf[y][x]]
            name, prgb = nearest_block(cur)
            row.append(name)
            err = [cur[i] - prgb[i] for i in range(3)]
            for dx, dy, f in ((1, 0, 7 / 16), (-1, 1, 3 / 16), (0, 1, 5 / 16), (1, 1, 1 / 16)):
                xx, yy = x + dx, y + dy
                if 0 <= xx < w and 0 <= yy < h:
                    for i in range(3):
                        buf[yy][xx][i] += err[i] * f
        out.append(row)
    return out


# --------------------------------------------------------------------- inspection

def _border_cluster_mask(cluster_grid, alpha):
    """Subject mask from segmentation: clusters touching 2+ image sides are
    background (gradient sky bands touch left+right; a pedestal touching
    only the bottom stays subject). Robust where pixel flood-fill leaks
    through anti-aliased edge blends."""
    h = len(cluster_grid)
    w = len(cluster_grid[0]) if h else 0
    sides: dict = {}
    def note(cid, side):
        sides.setdefault(cid, set()).add(side)
    for x in range(w):
        note(cluster_grid[0][x], "t")
        note(cluster_grid[h - 1][x], "b")
    for y in range(h):
        note(cluster_grid[y][0], "l")
        note(cluster_grid[y][w - 1], "r")
    bg_clusters = {c for c, s in sides.items() if len(s) >= 2}
    return [[cluster_grid[y][x] not in bg_clusters and alpha[y][x] > 128
             for x in range(w)] for y in range(h)]


def _flood_background_mask(rgb, alpha, step_tol: float = 26.0):
    """Background = everything reachable from the borders through similar
    colors (handles gradients/vignettes a single corner color cannot)."""
    h = len(rgb)
    w = len(rgb[0]) if h else 0
    bg = [[False] * w for _ in range(h)]
    queue = deque()
    for x in range(w):
        for y in (0, h - 1):
            if not bg[y][x]:
                bg[y][x] = True
                queue.append((x, y))
    for y in range(h):
        for x in (0, w - 1):
            if not bg[y][x]:
                bg[y][x] = True
                queue.append((x, y))
    while queue:
        x, y = queue.popleft()
        cr, cg, cb = rgb[y][x]
        for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1)):
            xx, yy = x + dx, y + dy
            if 0 <= xx < w and 0 <= yy < h and not bg[yy][xx]:
                nr, ng, nb = rgb[yy][xx]
                if ((nr - cr) ** 2 + (ng - cg) ** 2 + (nb - cb) ** 2) ** 0.5 <= step_tol:
                    bg[yy][xx] = True
                    queue.append((xx, yy))
    return [[(not bg[y][x]) and alpha[y][x] > 128 for x in range(w)] for y in range(h)]


def _segment(img: Image.Image, clusters: int):
    """Pillow median-cut quantization -> (cluster ids grid, cluster rgbs)."""
    q = img.convert("RGB").quantize(colors=max(2, int(clusters)))
    pal = q.getpalette() or []
    n_colors = len(q.getcolors() or [])
    rgbs = [tuple(pal[i * 3:i * 3 + 3]) for i in range(min(n_colors, len(pal) // 3))]
    w, h = q.size
    data = list(q.getdata())
    grid = [data[y * w:(y + 1) * w] for y in range(h)]
    return grid, rgbs


def _variance_grid(lum):
    h = len(lum)
    w = len(lum[0]) if h else 0
    out = [[0.0] * w for _ in range(h)]
    for y in range(h):
        for x in range(w):
            vals = [lum[yy][xx] for yy in range(max(0, y - 1), min(h, y + 2))
                    for xx in range(max(0, x - 1), min(w, x + 2))]
            mean = sum(vals) / len(vals)
            out[y][x] = (sum((v - mean) ** 2 for v in vals) / len(vals)) ** 0.5
    return out


def _symmetry_axis(mask, clusters_grid):
    """Best vertical mirror axis (column offset from center, in px) + score."""
    h = len(mask)
    w = len(mask[0]) if h else 0
    if w < 4:
        return 0.0, 0.0
    best = (0.0, -1.0)
    for off2 in range(-6, 7):  # axis offset in half-pixels
        axis = (w - 1) / 2 + off2 / 2
        match = total = 0
        for y in range(h):
            for x in range(w):
                if not mask[y][x]:
                    continue
                mx = int(round(2 * axis - x))
                if 0 <= mx < w:
                    total += 1
                    if mask[y][mx] and clusters_grid[y][mx] == clusters_grid[y][x]:
                        match += 1
        score = match / total if total else 0.0
        if score > best[1]:
            best = (axis, score)
    return best


def _mirror_complete(mask, clusters_grid, axis):
    """Fill missing mirrored cells from their counterpart (copies mask +
    cluster). Returns how many cells were completed."""
    h = len(mask)
    w = len(mask[0]) if h else 0
    added = 0
    for y in range(h):
        for x in range(w):
            mx = int(round(2 * axis - x))
            if 0 <= mx < w and mask[y][mx] and not mask[y][x]:
                mask[y][x] = True
                clusters_grid[y][x] = clusters_grid[y][mx]
                added += 1
    return added


def build_from_image(path, *, mode: str = "statue", height: int = 48,
                     max_depth: Optional[int] = None,
                     bg_threshold: float = 28.0,
                     region_name: str = "image",
                     depth_mode: str = "combined",
                     back_factor: float = 0.65,
                     dither: bool = False,
                     hollow: bool = False,
                     shell: int = 2,
                     brief: Optional[dict] = None,
                     symmetry="auto",
                     support: bool = True,
                     clusters: int = 20,
                     report: Optional[dict] = None) -> BuildCanvas:
    """Voxelize an image file into a BuildCanvas (one region).

    `height` is the build height in blocks; width follows the image
    aspect ratio (capped at 4x height). The subject is separated by
    border-touching color clusters (falling back to corner-color distance), colors
    are segmented into `clusters` groups for texture/edge inspection,
    and materials are classified per voxel (see classify_block).
    `brief` (research.py output) biases choices toward the subject's
    real materials. `symmetry`: "auto" detects a mirror axis and
    completes the occluded half, True forces it, False disables it.
    `support` grows pillars under overhangs down to y=0. `report`, if
    given, is filled with the inspection findings.
    """
    if mode not in ("statue", "pixelart"):
        raise ValueError(f"unknown mode {mode!r} (statue|pixelart)")
    if depth_mode not in ("combined", "luminance", "distance"):
        raise ValueError(f"unknown depth_mode {depth_mode!r} "
                         "(combined|luminance|distance)")
    from .research import foundation_block, preferred_blocks
    preferred = set(preferred_blocks(brief)) if brief else None
    foundation = foundation_block(brief) if brief else None

    src = Image.open(path).convert("RGBA")
    height = max(4, int(height))
    w0, h0 = src.size
    width = max(1, min(4 * height, round(w0 * height / max(1, h0))))
    img = src.resize((width, height), Image.LANCZOS)
    px = img.load()
    rgb = [[px[x, y][:3] for x in range(width)] for y in range(height)]
    alpha = [[px[x, y][3] for x in range(width)] for y in range(height)]
    lum = [[(0.2126 * r + 0.7152 * g + 0.0722 * b) / 255.0 for r, g, b in row] for row in rgb]

    cluster_grid, cluster_rgbs = _segment(img, clusters)
    mask = _border_cluster_mask(cluster_grid, alpha)
    subject_cells = sum(sum(row) for row in mask)
    bg_method = "border-clusters"
    if subject_cells == 0 or subject_cells > 0.92 * width * height:
        bgc = _corner_bg(img)
        mask = [[alpha[y][x] > 128 and ((rgb[y][x][0] - bgc[0]) ** 2 + (rgb[y][x][1] - bgc[1]) ** 2
                                        + (rgb[y][x][2] - bgc[2]) ** 2) ** 0.5 > bg_threshold
                 for x in range(width)] for y in range(height)]
        bg_method = "corner-color"
        subject_cells = sum(sum(row) for row in mask)
    if subject_cells == 0:  # last resort: everything opaque is subject
        mask = [[alpha[y][x] > 128 for x in range(width)] for y in range(height)]
        bg_method = "all-opaque"
        subject_cells = sum(sum(row) for row in mask)
    variance = _variance_grid(lum)

    def is_edge(x, y):
        c = cluster_grid[y][x]
        for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1)):
            xx, yy = x + dx, y + dy
            if 0 <= xx < width and 0 <= yy < height:
                if cluster_grid[yy][xx] != c or abs(lum[yy][xx] - lum[y][x]) > 0.18:
                    return True
        return False

    axis, sym_score = _symmetry_axis(mask, cluster_grid)
    sym_applied = bool(symmetry is True or (symmetry == "auto" and sym_score >= 0.86))
    sym_added = _mirror_complete(mask, cluster_grid, axis) if sym_applied else 0

    lum_depth = [[(1.0 - lum[y][x]) if mask[y][x] else 0.0 for x in range(width)] for y in range(height)]
    maxd = 1 if mode == "pixelart" else max(2, int(max_depth or height // 3))
    back_factor = 0.0 if mode == "pixelart" else max(0.0, float(back_factor))

    if mode == "pixelart":
        depth = [[1.0 if m else 0.0 for m in row] for row in mask]
    elif depth_mode == "luminance":
        depth = _smooth_depth(lum_depth, passes=2)
    else:
        raw = _distance_transform(mask)
        dmax = max((max(row) for row in raw), default=1) or 1
        depth = []
        for y in range(height):
            drow = []
            for x in range(width):
                if not mask[y][x]:
                    drow.append(0.0)
                    continue
                dn = raw[y][x] / dmax
                if depth_mode == "distance":
                    drow.append(dn)
                else:  # combined: rounded silhouette, dark areas prouder
                    drow.append(dn * (0.45 + 0.55 * lum_depth[y][x]))
            depth.append(drow)
        depth = _smooth_depth(depth, passes=2)

    dithered = _dithered_materials(img) if dither else None
    region = Region(region_name)
    x_off = -(width // 2)
    lowest = {}  # (x, z) -> (lowest y, material there) for support pillars
    used_materials = {}
    for row in range(height):
        y = height - 1 - row  # image top -> highest block
        for col in range(width):
            if not mask[row][col]:
                continue
            x = x_off + col
            front = max(1, round(depth[row][col] * maxd))
            back = int(round(front * back_factor))
            z_lo, z_hi = -back, front - 1
            if dithered is not None:
                mat = dithered[row][col]
            else:
                mat = classify_block(rgb[row][col], variance=variance[row][col],
                                     edge=is_edge(col, row), preferred=preferred)
            used_materials[mat] = used_materials.get(mat, 0) + 1
            for z in range(z_lo, z_hi + 1):
                if hollow and shell > 0 and z_lo + shell <= z <= z_hi - shell:
                    continue  # interior of thick columns stays empty
                region.set(x, y, z, mat)
                key = (x, z)
                if key not in lowest or y < lowest[key][0]:
                    lowest[key] = (y, mat)

    supports_added = 0
    if support and mode == "statue":
        for (x, z), (min_y, mat) in lowest.items():
            fill = foundation or mat
            for y in range(0, min_y):
                if region.get(x, y, z) is None:
                    region.set(x, y, z, fill)
                    supports_added += 1
                    used_materials[fill] = used_materials.get(fill, 0) + 1

    canvas = BuildCanvas()
    canvas.add(region)

    if report is not None:
        counts = {}
        for row in cluster_grid:
            for c in row:
                counts[c] = counts.get(c, 0) + 1
        report.update({
            "background_method": bg_method,
            "subject_fraction": round(subject_cells / max(1, width * height), 4),
            "symmetry": {"applied": sym_applied, "score": round(sym_score, 4),
                         "axis": axis, "cells_completed": sym_added},
            "supports_added": supports_added,
            "preferred_blocks": sorted(preferred) if preferred else [],
            "top_clusters": [
                {"rgb": list(cluster_rgbs[c]) if c < len(cluster_rgbs) else None,
                 "cells": n,
                 "block": classify_block(cluster_rgbs[c], variance=0.0, edge=False,
                                          preferred=preferred) if c < len(cluster_rgbs) else None}
                for c, n in sorted(counts.items(), key=lambda kv: -kv[1])[:8]
            ],
            "materials_used": dict(sorted(used_materials.items(), key=lambda kv: -kv[1])),
        })
    return canvas
