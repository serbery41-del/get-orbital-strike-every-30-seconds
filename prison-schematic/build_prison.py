#!/usr/bin/env python3
"""Generates sculk_prison.schem — a deepslate + sculk prison for Minecraft 1.21.11.

Sponge schematic v2 (gzipped NBT). Paste with WorldEdit/FAWE:  //schem load sculk_prison ; //paste
Entrance faces +Z (south). Origin (0,0,0) is the north-west-bottom corner of the bounds.
"""
import gzip
import struct

W, H, L = 35, 17, 52

# ---------------------------------------------------------------- palette / blocks
palette = {"minecraft:air": 0}
blocks = [None] * (W * H * L)  # blockstate strings, None = air


def idx(x, y, z):
    return (y * L + z) * W + x


def setb(x, y, z, bs):
    if 0 <= x < W and 0 <= y < H and 0 <= z < L:
        blocks[idx(x, y, z)] = bs
        if bs is not None and bs not in palette:
            palette[bs] = len(palette)


def box(x0, y0, z0, x1, y1, z1, bs):
    for y in range(min(y0, y1), max(y0, y1) + 1):
        for z in range(min(z0, z1), max(z0, z1) + 1):
            for x in range(min(x0, x1), max(x1, x1) + 1):
                setb(x, y, z, bs)


def plane_x(x, y0, y1, z0, z1, bs, skip=()):
    for y in range(y0, y1 + 1):
        for z in range(z0, z1 + 1):
            if (x, y, z) not in skip:
                setb(x, y, z, bs)


def plane_z(z, y0, y1, x0, x1, bs, skip=()):
    for y in range(y0, y1 + 1):
        for x in range(x0, x1 + 1):
            if (x, y, z) not in skip:
                setb(x, y, z, bs)


AIR = None
DB = "minecraft:deepslate_bricks"
DBC = "minecraft:cracked_deepslate_bricks"
DT = "minecraft:deepslate_tiles"
PD = "minecraft:polished_deepslate"
CD = "minecraft:cobbled_deepslate"
RAW = "minecraft:deepslate"
BARS = "minecraft:iron_bars"
SCULK = "minecraft:sculk"
CATALYST = "minecraft:sculk_catalyst"
SENSOR = "minecraft:sculk_sensor"
SHRIEKER = "minecraft:sculk_shrieker"
VEIN = "minecraft:sculk_vein"
SLANT = "minecraft:soul_lantern"
CHAIN = "minecraft:chain[axis=y]"
STORCH = "minecraft:soul_torch"
RLAMP = "minecraft:redstone_lamp"
SLAB_DB = "minecraft:deepslate_brick_slab[type=top]"
SLAB_PD = "minecraft:polished_deepslate_slab[type=top]"
WALL_DB = "minecraft:deepslate_brick_wall[up=true,north=low,south=low,east=low,west=low,waterlogged=false]"
FENCE_DB = "minecraft:deepslate_brick_fence"
HOPPER = "minecraft:hopper[facing=down,enabled=true]"
CHEST = "minecraft:chest[facing={f},waterlogged=false]"
TCHEST = "minecraft:trapped_chest[facing={f},waterlogged=false]"
BARREL = "minecraft:barrel[facing={f},open=false,powered=false]"
LECT = "minecraft:lectern[facing={f},has_book=false,powered=false]"
SPR_LOG = "minecraft:spruce_log[axis=y]"
STRIP_SPR = "minecraft:stripped_spruce_log[axis=y]"
SLAB_SPR = "minecraft:spruce_slab[type=top,waterlogged=false]"
CAULDRON = "minecraft:cauldron"
FURNACE = "minecraft:furnace[facing={f},lit=false]"
CTABLE = "minecraft:crafting_table"
BOOKSHELF = "minecraft:bookshelf"
ENDER_CHEST = "minecraft:ender_chest[facing={f},waterlogged=false]"
FRAME = "minecraft:item_frame[facing={f},filled=false,rotation=0]"
PLATE = "minecraft:light_weighted_pressure_plate[power=0]"
DRIP = "minecraft:pointed_dripstone[thickness=tip]"
SBS = "minecraft:stone_bricks"
STAIRS_DB = "minecraft:deepslate_brick_stairs[facing={f},half=bottom,shape=straight,waterlogged=false]"
STAIRS_SBS = "minecraft:stone_brick_stairs[facing={f},half=bottom,shape=straight,waterlogged=false]"


def door_bs(facing):
    return [
        f"minecraft:iron_door[facing={facing},half=lower,hinge=left,open=false,powered=false]",
        f"minecraft:iron_door[facing={facing},half=upper,hinge=left,open=false,powered=false]",
    ]


def bed_bs(color, facing):
    return [
        f"minecraft:{color}_bed[facing={facing},part=foot,occupied=false]",
        f"minecraft:{color}_bed[facing={facing},part=head,occupied=false]",
    ]


signs = []   # (x,y,z, kind, [4 texts])  kind: "sign" | "wall_sign"
chests = []  # (x,y,z, block_id, [(slot,item,count)])


def wall_sign(x, y, z, facing, line1, line2="", line3="", line4=""):
    setb(x, y, z, f"minecraft:oak_wall_sign[facing={facing},waterlogged=false]")
    pad = (line1, line2, line3, line4)
    signs.append((x, y, z, "wall_sign", [pad[i] if pad[i] else "" for i in range(4)]))


def stand_sign(x, y, z, rotation, line1, line2="", line3="", line4=""):
    setb(x, y, z, f"minecraft:oak_sign[rotation={rotation},waterlogged=false]")
    pad = (line1, line2, line3, line4)
    signs.append((x, y, z, "sign", [pad[i] if pad[i] else "" for i in range(4)]))


def chest_be(x, y, z, block_id, items):
    chests.append((x, y, z, block_id, items))


def scatter_sculk(x, y, z):
    """Deterministic pseudo-random sculk patch decisions."""
    h = (x * 73856093) ^ (z * 19349663) ^ (y * 83492791)
    return (h & 0xFF) < 26


# ---------------------------------------------------------------- ground & shell
box(0, 0, 0, W - 1, 0, L - 1, DB)                      # foundation slab
box(0, 1, 49, W - 1, 1, 51, CD)                        # forecourt tiles (outside south wall)
for x in range(10, 25):                                # entrance approach path on forecourt
    box(x, 1, 49, x, 1, 51, PD)

# outer walls (y1..11), towers handled after
plane_x(0, 1, 11, 3, 45, DB)
plane_x(W - 1, 1, 11, 3, 45, DB)
plane_z(0, 1, 11, 3, 31, DB)
# south wall with gate opening x15..19 y1..6
skip = {(x, y, 48) for x in range(15, 20) for y in range(1, 7)}
plane_z(48, 1, 11, 3, 31, DB, skip=skip)
# cracked bricks sprinkle on outer faces
for x in range(1, 34):
    for y in (3, 7, 10):
        if scatter_sculk(x, y, 48) and (x, y, 48) not in skip:
            setb(x, y, 48, DBC)
        if scatter_sculk(x + 40, y, 0):
            setb(x, y, 0, DBC)

# gate pillars protruding (south), with slab caps and shriekers
for px in (13, 14, 20, 21):
    box(px, 1, 48, px, 8, 49, DB)
    setb(px, 9, 48, SLAB_DB)
SH_X = (13, 21)
for sx in SH_X:
    setb(sx, 10, 48, SHRIEKER)
box(15, 9, 48, 19, 9, 48, SLAB_DB)                     # lintel slab over gate
for x in range(15, 20):                                # raised portcullis bars
    setb(x, 5, 48, BARS)
    setb(x, 6, 48, BARS)
setb(14, 4, 49, SENSOR)                                # alarm sensors on gate pillars
setb(20, 4, 49, SENSOR)
wall_sign(17, 9, 49, "south", "DEEPSLATE", "PENITENTIARY", "", "NO ESCAPE")

# entrance steps + torches + dripstone
for x in range(15, 20):
    setb(x, 1, 49, STAIRS_SBS.format(f="north"))
box(10, 1, 50, 10, 1, 50, FENCE_DB)
setb(10, 2, 50, STORCH)
box(24, 1, 50, 24, 1, 50, FENCE_DB)
setb(24, 2, 50, STORCH)
for dx, dz in ((3, 49), (4, 50), (31, 49), (30, 50)):
    setb(dx, 2, dz, DRIP)

# corner watchtowers
for tx, tz in ((0, 0), (32, 0), (0, 46), (32, 46)):
    box(tx, 1, tz, tx + 2, 13, tz + 2, DB)
    box(tx, 14, tz, tx + 2, 14, tz + 2, SLAB_DB)
    # merlons y15 alternating on perimeter
    for i in range(3):
        for j in range(3):
            if i == 1 and j == 1:
                continue
            if (i + j) % 2 == 0:
                setb(tx + i, 15, tz + j, DB)
    setb(tx + 1, 14, tz + 1, FENCE_DB)
    setb(tx + 1, 15, tz + 1, SLANT)
    # window slits with bars on outward faces
    setb(tx + 1, 9, tz + (0 if tz == 0 else 2), BARS)
    setb(tx + (0 if tx == 0 else 2), 9, tz + 1, BARS)
    # sculk veins creeping up the base
    setb(tx + 1, 1, tz + (0 if tz == 0 else 2), VEIN)
    setb(tx + (0 if tx == 0 else 2), 2, tz + 1, VEIN)

# roof across the footprint (y12), minus tower squares; merlons y13 on perimeter
tower_cells = {(x, z) for (tx, tz) in ((0, 0), (32, 0), (0, 46), (32, 46))
               for x in range(tx, tx + 3) for z in range(tz, tz + 3)}
for x in range(0, W):
    for z in range(0, 49):
        if (x, z) not in tower_cells:
            setb(x, 12, z, DT)
for x in range(0, W):
    if x % 2 == 0 and (x, 0) not in tower_cells:
        setb(x, 13, 0, DB)
    if x % 2 == 0 and (x, 48) not in tower_cells:
        setb(x, 13, 48, DB)
for z in range(0, 49):
    if z % 2 == 0 and (0, z) not in tower_cells:
        setb(0, 13, z, DB)
    if z % 2 == 0 and (W - 1, z) not in tower_cells:
        setb(W - 1, 13, z, DB)

# ---------------------------------------------------------------- floors
box(1, 1, 1, 33, 1, 47, PD)                            # main interior floor
for x in range(15, 20):                                # corridor centre strip: polished + sculk patches
    for z in range(1, 48):
        if scatter_sculk(x, 1, z):
            setb(x, 1, z, SCULK)
        elif (z % 6 == 0):
            setb(x, 1, z, CATALYST)

# ---------------------------------------------------------------- cell wings
BED_COLORS = ["red", "blue", "gray", "white", "green", "orange", "purple", "brown"]


def furnish_cell(ix0, ix1, z0, z1, front_x, door_facing, bed_head_x, bed_foot_x, chest_facing, label, color):
    cz_door = z0 + 2
    # bed along back wall (axis x)
    foot, head = bed_bs(color, "west" if bed_head_x < bed_foot_x else "east")
    setb(bed_foot_x, 2, z0 + 1, foot)
    setb(bed_head_x, 2, z0 + 1, head)
    # cauldron + chest
    setb(ix1 if bed_head_x < bed_foot_x else ix0, 2, z1 - 1, CAULDRON)
    setb(bed_head_x, 2, z1 - 1, CHEST.format(f=chest_facing))
    # ceiling lantern
    lz = (z0 + z1) // 2
    lx = (ix0 + ix1) // 2
    setb(lx, 4, lz, SLANT)
    # door + window in front wall (floor is y1, so door occupies y1..y2)
    lower, upper = door_bs(door_facing)
    setb(front_x, 1, cz_door, lower)
    setb(front_x, 2, cz_door, upper)
    setb(front_x, 3, z1 - 1, BARS)                     # barred window
    # wall sign next to door, outside
    sx = front_x + (1 if door_facing == "east" else -1)
    wall_sign(sx, 3, cz_door + 1, door_facing, label)


def cell_block(x0, x1, front_x, door_facing, interior_back, label_prefix, bed_color_offset):
    """One wing side: 4 cells along z (interiors z 7..12, 14..19, 21..26, 28..33)."""
    # front wall + wing ceiling slab (y5) over the cell depth.
    # (Back wall is the mid-wall or outer wall, built separately — no extra skin here.)
    plane_x(front_x, 1, 5, 6, 34, DB)
    box(min(x0, interior_back), 5, 6, max(x1, interior_back), 5, 34, SLAB_DB)
    # dividers
    for dz in (6, 13, 20, 27, 34):
        plane_x(front_x, 1, 5, dz, dz, DB)
        for x in range(min(x0, front_x), max(x1, front_x) + 1):
            setb(x, 2, dz, DB)
            setb(x, 3, dz, DB)
            setb(x, 4, dz, DB)
    ix0, ix1 = min(x0, x1), max(x0, x1)
    door_in = 1 if door_facing == "east" else -1
    bed_head_x = interior_back
    bed_foot_x = bed_head_x + door_in
    chest_facing = door_facing
    for i, z0 in enumerate((7, 14, 21, 28)):
        z1 = z0 + 5
        furnish_cell(ix0, ix1, z0, z1, front_x, door_facing, bed_head_x, bed_foot_x,
                     chest_facing, f"CELL {label_prefix}-{i + 1}", BED_COLORS[(i + bed_color_offset) % len(BED_COLORS)])


# west wing: back cells x1..5 (doors in x6 facing east into alley x7..8), front cells x10..13 (doors x14 facing east)
cell_block(1, 5, 6, "east", 1, "B", 0)
cell_block(10, 13, 14, "east", 10, "W", 0)
# east wing (mirrored): front cells x21..24 (doors x20 facing west), back cells x29..33 (doors x28 facing west)
cell_block(21, 24, 20, "west", 24, "E", 4)
cell_block(29, 33, 28, "west", 33, "B", 4)

# mid walls between alley and front cells (x9 west / x25 east), y1..5, z6..34 — with north/south alley gaps at ends handled by cross walls
plane_x(9, 1, 5, 6, 34, DB)
plane_x(25, 1, 5, 6, 34, DB)

# alley end openings (north strip z6, south cross wall z33) — carve doorways in mid walls ends
for x in (7, 8):
    setb(x, 2, 6, AIR)
    setb(x, 3, 6, AIR)
    setb(x, 2, 34, AIR)
    setb(x, 3, 34, AIR)
    mx = W - 1 - x
    setb(mx, 2, 6, AIR)
    setb(mx, 3, 6, AIR)
    setb(mx, 2, 34, AIR)
    setb(mx, 3, 34, AIR)

# ---------------------------------------------------------------- corridor features
# catwalks: slabs y7 along corridor walls (x14..15 west, x19..20 east) with railing bars y8
for z in range(7, 34):
    setb(15, 7, z, SLAB_DB)
    setb(19, 7, z, SLAB_DB)
    setb(15, 8, z, BARS)
    setb(19, 8, z, BARS)
# wing roof over front cells up to catwalk support height: front walls rise to y6
plane_x(14, 6, 6, 6, 34, DB)
plane_x(20, 6, 6, 6, 34, DB)
# catwalk stairs at south end (ascending northward to y7 landing) both sides
for i in range(4):
    setb(15, 4 + i, 37 - i, STAIRS_DB.format(f="north"))
    setb(19, 4 + i, 37 - i, STAIRS_DB.format(f="north"))
setb(15, 7, 33, SLAB_DB)
setb(19, 7, 33, SLAB_DB)
# ceiling beams + hanging lanterns down the corridor
for z in range(8, 47, 6):
    box(14, 11, z, 20, 11, z, DB)
    setb(17, 10, z, CHAIN)
    setb(17, 9, z, CHAIN)
    setb(17, 8, z, SLANT)
# wall sconces on cell front walls between doors
for z in (10, 17, 24, 31):
    setb(15, 5, z, WALL_DB)
    setb(15, 6, z, SLANT)
    setb(19, 5, z, WALL_DB)
    setb(19, 6, z, SLANT)

# ---------------------------------------------------------------- warden office (north)
# office occupies x10..24, z1..5; platform y2; front wall z6 with wide opening x14..20
plane_x(10, 1, 7, 1, 6, DB)
plane_x(24, 1, 7, 1, 6, DB)
skip_o = {(x, y, 6) for x in range(14, 21) for y in (1, 2, 3)}
plane_z(6, 1, 7, 10, 24, DB, skip=skip_o)
box(11, 2, 1, 23, 2, 5, PD)                            # raised platform floor
box(11, 1, 1, 23, 1, 5, DB)                            # platform base
for x in range(15, 20):                                # steps up at opening
    setb(x, 2, 6, STAIRS_DB.format(f="south"))
    setb(x, 1, 6, STAIRS_SBS.format(f="south"))
# desk
for x in range(15, 20):
    setb(x, 3, 2, STRIP_SPR)
    setb(x, 3, 3, STRIP_SPR)
    box(x, 4, 2, x, 4, 3, SLAB_SPR)
setb(17, 5, 2, LECT.format(f="south"))
setb(22, 3, 4, ENDER_CHEST.format(f="south"))
chest_be(22, 3, 4, "minecraft:ender_chest", [])
# bookshelves along north wall (two rows on platform)
for x in range(12, 23):
    setb(x, 3, 1, BOOKSHELF)
    setb(x, 4, 1, BOOKSHELF)
setb(12, 5, 1, SLANT)
setb(22, 5, 1, SLANT)
# shriekers flanking the desk ("alarm"), sensors on side walls
setb(13, 3, 1, SHRIEKER)
setb(21, 3, 1, SHRIEKER)
setb(11, 4, 3, SENSOR)
setb(23, 4, 3, SENSOR)
wall_sign(17, 5, 7, "south", "WARDEN", "", "OFFICE", "")
setb(17, 6, 3, SLANT)

# storage clutter in the north side rooms (west x1..9 / east x25..33, z1..5)
for sx_base in (1, 26):
    setb(sx_base + 1, 2, 2, BARREL.format(f="south"))
    setb(sx_base + 2, 2, 2, BARREL.format(f="south"))
    setb(sx_base + 1, 2, 3, CHEST.format(f="south"))
    setb(sx_base + 1, 3, 3, CHEST.format(f="south"))
    setb(sx_base + 2, 2, 4, BARREL.format(f="north"))
    setb(sx_base + 3, 2, 2, SPR_LOG)
    setb(sx_base + 3, 3, 2, SPR_LOG)
    # soul torch standing on the floor by the outer wall
    wx = 1 if sx_base == 1 else 33
    setb(wx, 2, 3, STORCH)

# ---------------------------------------------------------------- cross wall z33 (cells | item-check hall)
plane_z(33, 1, 7, 1, 33, DB, skip={(x, y, 33) for x in range(15, 20) for y in (1, 2, 3, 4)})
box(15, 5, 33, 19, 5, 33, SLAB_DB)                     # lintel over centre opening
# alley doors in cross wall
for dx in (7, 27):
    lo, up = door_bs("south" if dx == 7 else "south")
    setb(dx, 1, 33, lo)
    # door occupies y1(lower at floor1?) -> doors sit at y2 in our 2-high convention; keep consistent:
    setb(dx, 2, 33, up)
    setb(dx, 1, 33, lo)
wall_sign(17, 6, 34, "south", "CELL BLOCK", "", "A", "")

# ---------------------------------------------------------------- item check hall (z34..47)
# scan arch at z40 over centre lane
for ax in (14, 20):
    box(ax, 1, 40, ax, 5, 40, DB)
box(14, 6, 40, 20, 6, 40, DB)
setb(15, 3, 40, SENSOR)
setb(19, 3, 40, SENSOR)
setb(16, 7, 40, RLAMP)
setb(18, 7, 40, RLAMP)
for x in range(15, 20):
    setb(x, 1, 40, PLATE)
stand_sign(17, 2, 41, 0, "ITEM CHECK", "STEP THROUGH", "THE SCANNER", "")

# intake desk (east side, x22..27 z38..39) facing the lane
for x in range(22, 28):
    for z in (38, 39):
        setb(x, 2, z, SPR_LOG)
        setb(x, 3, z, SLAB_SPR)
setb(24, 4, 38, LECT.format(f="west"))
for x in range(22, 28):
    setb(x, 2, 38, BARS if x in (23, 25) else SPR_LOG)  # barred front slots (decorative)
setb(26, 4, 39, CHEST.format(f="west"))
chest_be(26, 4, 39, "minecraft:chest", [(0, "minecraft:paper", 3), (1, "minecraft:iron_sword", 1)])
wall_sign(33, 5, 38, "west", "ITEM CHECK", "NO CONTRABAND", "", "")
for fz in (37, 38, 39):
    setb(33, 4, fz, FRAME.format(f="west"))            # evidence frames on east wall

# staff booth behind desk (x28..33, z36..40)
plane_x(28, 1, 5, 36, 40, DB, skip={(28, 1, 37), (28, 2, 37)})
plane_z(35, 1, 5, 28, 33, DB)
lo, up = door_bs("west")
setb(28, 1, 37, lo)
setb(28, 2, 37, up)
setb(32, 2, 36, CHEST.format(f="south"))
chest_be(32, 2, 36, "minecraft:chest", [(0, "minecraft:shield", 1), (1, "minecraft:iron_pickaxe", 1)])
setb(29, 2, 39, BARREL.format(f="west"))
setb(30, 2, 39, BARREL.format(f="west"))
wall_sign(27, 4, 37, "west", "STAFF ONLY", "", "", "")
setb(31, 4, 38, SLANT)

# confiscation pit (west side): hopper floor x8..12 z38..40, trapped chest underneath
for x in range(8, 13):
    for z in range(38, 41):
        setb(x, 1, z, HOPPER)
setb(10, 0, 39, TCHEST.format(f="south"))
chest_be(10, 0, 39, "minecraft:trapped_chest",
         [(0, "minecraft:diamond_sword", 1), (1, "minecraft:bow", 1), (2, "minecraft:ender_pearl", 7)])
box(7, 1, 37, 13, 1, 37, CD)
box(7, 1, 41, 13, 1, 41, CD)
box(7, 1, 38, 7, 1, 40, CD)
box(13, 1, 38, 13, 1, 40, CD)
stand_sign(13, 2, 41, 0, "CONFISCATED", "ITEMS", "DROP HERE", "")

# waiting benches against west wall
for bz in (36, 40):
    setb(1, 2, bz, SPR_LOG)
    setb(2, 2, bz, SPR_LOG)
    setb(3, 2, bz, SPR_LOG)
    box(1, 3, bz, 3, 3, bz, SLAB_SPR)

# vestibule portcullis at z44 (raised bars) + frame
for ax in (15, 19):
    box(ax, 1, 44, ax, 6, 44, DB)
box(15, 7, 44, 19, 7, 44, DB)
for x in range(15, 20):
    setb(x, 4, 44, BARS)
    setb(x, 5, 44, BARS)
    setb(x, 6, 44, BARS)
setb(16, 8, 44, CHAIN)
setb(18, 8, 44, CHAIN)

# hall lighting sconces
for z in (36, 42, 46):
    setb(1, 4, z, WALL_DB)
    setb(1, 5, z, SLANT)
    setb(33, 4, z, WALL_DB)
    setb(33, 5, z, SLANT)

# sculk creeping through the hall + vestibule
for x in range(1, 34):
    for z in range(34, 48):
        if blocks[idx(x, 1, z)] == PD and scatter_sculk(x * 3, 7, z * 5):
            setb(x, 1, z, SCULK)

# ---------------------------------------------------------------- NBT writer
def varint(n):
    out = bytearray()
    while True:
        b = n & 0x7F
        n >>= 7
        if n:
            out.append(b | 0x80)
        else:
            out.append(b)
            return bytes(out)


def nbt_string(s):
    b = s.encode("utf-8")
    return struct.pack(">H", len(b)) + b


def tag_compound(items):
    out = bytearray()
    for name, payload in items:
        t, data = payload
        out.append(t)
        out += nbt_string(name)
        out += data
    out.append(0)
    return bytes(out)


def T_BYTE(v):
    return (1, bytes([v & 0xFF]))


def T_SHORT(v):
    return (2, struct.pack(">h", v))


def T_INT(v):
    return (3, struct.pack(">i", v))


def T_STRING(v):
    return (8, nbt_string(v))


def T_LIST(elem_type, payloads):
    body = struct.pack(">i", len(payloads)) + b"".join(p[1] for p in payloads)
    return (9, bytes([elem_type]) + body)


def T_COMPOUND(items):
    return (10, tag_compound(items))


def T_BYTE_ARRAY(data):
    return (7, struct.pack(">i", len(data)) + data)


def T_INT_ARRAY(vals):
    return (11, struct.pack(">i", len(vals)) + b"".join(struct.pack(">i", v) for v in vals))


def T_LONG(v):
    return (4, struct.pack(">q", v))


def T_LONG_ARRAY(vals):
    return (12, struct.pack(">i", len(vals)) + b"".join(struct.pack(">Q", v & 0xFFFFFFFFFFFFFFFF) for v in vals))


block_ids = [palette[b] if b else 0 for b in blocks]
block_data = bytearray()
for pid in block_ids:
    block_data += varint(pid)

bes = []
for (x, y, z, kind, texts) in signs:
    bid = "minecraft:sign" if kind == "sign" else "minecraft:wall_sign"
    msgs = [T_STRING(t) for t in texts]
    front = ("front_text", T_COMPOUND([
        ("messages", T_LIST(8, msgs)),
        ("color", T_STRING("black")),
        ("has_glowing_text", T_BYTE(0)),
    ]))
    bes.append(T_COMPOUND([
        ("x", T_INT(x)), ("y", T_INT(y)), ("z", T_INT(z)),
        ("id", T_STRING(bid)),
        front,
    ]))
for (x, y, z, bid, items) in chests:
    item_tags = []
    for slot, iid, cnt in items:
        item_tags.append(T_COMPOUND([
            ("Slot", T_BYTE(slot)),
            ("id", T_STRING(iid)),
            ("count", T_INT(cnt)),
        ]))
    bes.append(T_COMPOUND([
        ("x", T_INT(x)), ("y", T_INT(y)), ("z", T_INT(z)),
        ("id", T_STRING(bid)),
        ("items", T_LIST(10, item_tags)),
    ]))

palette_items = [(name, T_INT(i)) for name, i in sorted(palette.items(), key=lambda kv: kv[1])]
root_items = [
    ("Version", T_INT(2)),
    ("DataVersion", T_INT(4671)),
    ("Width", T_SHORT(W)),
    ("Height", T_SHORT(H)),
    ("Length", T_SHORT(L)),
    ("Offset", T_INT_ARRAY([0, 0, 0])),
    ("Palette", T_COMPOUND(palette_items)),
    ("BlockData", T_BYTE_ARRAY(bytes(block_data))),
    ("BlockEntities", T_LIST(10, bes)),
    ("Entities", T_LIST(10, [])),
]
nbt = bytes([10]) + nbt_string("Schematic") + tag_compound(root_items)

out_path = "sculk_prison.schem"
with open(out_path, "wb") as fh:
    fh.write(gzip.compress(nbt, compresslevel=9))
print(f"wrote {out_path}: {W}x{H}x{L}, {len(palette)} palette entries, {len(signs)} signs, {len(chests)} item containers")

# ---------------------------------------------------------------- Litematica (.litematic)
import math
import time

bits = max(2, math.ceil(math.log2(len(palette))))
packed = [0] * ((len(block_ids) * bits + 63) // 64)
for i, pid in enumerate(block_ids):
    bitpos = i * bits
    li, off = divmod(bitpos, 64)
    packed[li] |= pid << off
    if off + bits > 64 and li + 1 < len(packed):
        packed[li + 1] |= pid >> (64 - off)

now_ms = int(time.time() * 1000)
non_air = sum(1 for b in blocks if b)
region = T_COMPOUND([
    ("Position", T_COMPOUND([("x", T_INT(0)), ("y", T_INT(0)), ("z", T_INT(0))])),
    ("Size", T_COMPOUND([("x", T_INT(W)), ("y", T_INT(H)), ("z", T_INT(L))])),
    ("TileStates", T_COMPOUND(palette_items)),
    ("TileEntities", T_LIST(10, bes)),
    ("PendingBlockTicks", T_LIST(10, [])),
    ("PendingFluidTicks", T_LIST(10, [])),
    ("BlockStates", T_LONG_ARRAY(packed)),
    ("Entities", T_LIST(10, [])),
])
lite_root = bytes([10]) + nbt_string("") + tag_compound([
    ("MinecraftDataVersion", T_INT(4671)),
    ("Version", T_INT(1)),
    ("SubVersion", T_INT(1)),
    ("Metadata", T_COMPOUND([
        ("Name", T_STRING("Sculk Prison")),
        ("Author", T_STRING("DonutSMP Team")),
        ("Description", T_STRING("Deepslate + sculk prison with entrance, item-check hall, 16 cells, catwalks and warden office.")),
        ("RegionCount", T_INT(1)),
        ("TotalBlocks", T_INT(non_air)),
        ("TotalVolume", T_INT(W * H * L)),
        ("TimeCreated", T_LONG(now_ms)),
        ("TimeModified", T_LONG(now_ms)),
        ("EnclosingSize", T_COMPOUND([("x", T_INT(W)), ("y", T_INT(H)), ("z", T_INT(L))])),
    ])),
    ("Regions", T_COMPOUND([("sculk_prison", region)])),
])
with open("sculk_prison.litematic", "wb") as fh:
    fh.write(gzip.compress(lite_root, compresslevel=9))
print(f"wrote sculk_prison.litematic: {W}x{H}x{L}, {len(palette)} tile states, {bits} bits/entry, {non_air} non-air blocks")

# ---------------------------------------------------------------- ASCII sanity map
CHARS = {
    "minecraft:deepslate_bricks": "#",
    "minecraft:cracked_deepslate_bricks": "c",
    "minecraft:deepslate_tiles": "T",
    "minecraft:polished_deepslate": ".",
    "minecraft:cobbled_deepslate": ",",
    "minecraft:iron_bars": "B",
    "minecraft:sculk": "~",
    "minecraft:sculk_catalyst": "*",
    "minecraft:sculk_sensor": "S",
    "minecraft:sculk_shrieker": "!",
    "minecraft:soul_lantern": "L",
    "minecraft:hopper[facing=down,enabled=true]": "H",
    "minecraft:stone_bricks": "s",
}


def char_for(bs):
    if bs is None:
        return " "
    if "iron_door" in bs:
        return "D"
    if "bed" in bs:
        return "b"
    if "chest" in bs:
        return "K"
    if "sign" in bs:
        return "="
    if "bookshelf" in bs:
        return "R"
    if "stairs" in bs:
        return "/"
    return CHARS.get(bs.split("[")[0], "?")


for yy in (2, 8):
    print(f"--- y={yy} (x across, z down) ---")
    for z in range(L):
        row = "".join(char_for(blocks[idx(x, yy, z)]) for x in range(W))
        print(f"{z:2d} {row}")
