#!/usr/bin/env python3
"""Build the unstable_sim world save (Java 1.21.11 format, DataVersion 4671).

Bakes the mcforge law_simulator / orbital_defense canvases into Anvil chunks
at the datapack arena coordinates, adds a hub platform at spawn and a duel
platform, installs the datapack under datapacks/, and zips the world to
maps/artifacts/unstable_sim_world.zip (unzip into a saves/ folder).
Pure stdlib + the repo's mcforge package. Run from anywhere:

    python3 unstable_sim_pack/tools/build_world.py
"""
import gzip
import json
import random
import struct
import sys
import zipfile
import zlib
from pathlib import Path

HERE = Path(__file__).resolve()
PACK_ROOT = HERE.parents[1]
REPO = HERE.parents[2]
sys.path.insert(0, str(REPO / "mcforge"))

DATA_VERSION = 4671  # 1.21.11
MIN_Y = -64
WORLD_DIR = PACK_ROOT / "maps" / "world" / "unstable_sim"
ZIP_PATH = PACK_ROOT / "maps" / "artifacts" / "unstable_sim_world.zip"
SEED = 20261226

# ------------------------------------------------------------ NBT encoding
# Node = (type_id, name, value). Types: 1 byte, 2 short, 3 int, 4 long,
# 5 float, 6 double, 7 bytearray, 8 string, 9 list, 10 compound,
# 11 intarray, 12 longarray. List value = (elem_type, [values]).


def _name(s):
    b = s.encode("utf-8")
    return struct.pack(">H", len(b)) + b


def _payload(t, v):
    if t == 1:
        return struct.pack(">b", v)
    if t == 2:
        return struct.pack(">h", v)
    if t == 3:
        return struct.pack(">i", v)
    if t == 4:
        return struct.pack(">q", v)
    if t == 5:
        return struct.pack(">f", v)
    if t == 6:
        return struct.pack(">d", v)
    if t == 7:
        return struct.pack(">i", len(v)) + bytes(v)
    if t == 8:
        return _name(v)
    if t == 9:
        elem, items = v
        out = bytes([elem]) + struct.pack(">i", len(items))
        for item in items:
            out += _payload(elem, item)
        return out
    if t == 10:
        return _compound(v)
    if t == 11:
        return struct.pack(">i", len(v)) + b"".join(struct.pack(">i", x) for x in v)
    if t == 12:
        return struct.pack(">i", len(v)) + b"".join(
            struct.pack(">q", x - (1 << 64) if x >= (1 << 63) else x) for x in v)
    raise ValueError(t)


def _compound(nodes):
    out = b""
    for t, name, v in nodes:
        out += bytes([t]) + _name(name) + _payload(t, v)
    return out + b"\x00"


def B(v):
    return v


def root_nbt(nodes):
    return b"\x0a" + _name("") + _compound(nodes)


def pack_values(values, bits):
    """LSB-first packing, values never split across long boundaries."""
    per_long = 64 // bits
    longs = [0] * ((len(values) + per_long - 1) // per_long)
    for i, v in enumerate(values):
        longs[i // per_long] |= v << ((i % per_long) * bits)
    return longs


# ------------------------------------------------------------ world blocks
def collect_blocks():
    from mcforge.presets import build_preset

    blocks = {}  # (x, y, z) -> blockstate string

    def put_canvas(canvas, ox, oy, oz):
        for region in canvas.regions.values():
            for (x, y, z), st in region.blocks.items():
                name = str(st)
                base = name.split("[", 1)[0]
                if base.endswith("_wall_sign") or base == "minecraft:oak_sign":
                    name = "minecraft:oak_planks"  # signs need block entities; use plaques in-world
                elif base == "minecraft:beacon":
                    name = "minecraft:glowstone"
                blocks[(x + ox, y + oy, z + oz)] = name

    law_canvas = build_preset("law_simulator", seed=42)
    orbital_canvas = build_preset("orbital_defense", seed=42)
    put_canvas(law_canvas, 100, 54, -50)
    put_canvas(orbital_canvas, -200, 54, -50)
    # Reset backups baked in at the exact boxes arena/reset_*.mcfunction
    # clones from. Without these, /trigger reset_arena copied empty air
    # over the live arenas and deleted them.
    put_canvas(law_canvas, -400, 54, -50)
    put_canvas(orbital_canvas, -700, 54, -50)

    rng = random.Random(SEED)
    # Hub platform at spawn (top surface y=60, lamps at the corners).
    for x in range(-24, 24):
        for z in range(-24, 24):
            edge = x in (-24, 23) or z in (-24, 23)
            blocks[(x, 58, z)] = "minecraft:deepslate_tiles"
            blocks[(x, 59, z)] = "minecraft:stone_bricks"
            blocks[(x, 60, z)] = "minecraft:stone_bricks" if edge else (
                "minecraft:polished_diorite" if (x + z) % 2 == 0 else "minecraft:diorite")
    for dx, dz in ((0, 0), (1, 0), (-1, 0), (0, 1), (0, -1)):
        blocks[(dx, 60, dz)] = "minecraft:gold_block"
    for px, pz in ((-20, -20), (19, -20), (-20, 19), (19, 19)):
        for y in (61, 62, 63):
            blocks[(px, y, pz)] = "minecraft:spruce_fence"
        blocks[(px, 64, pz)] = "minecraft:lantern"
    # Low railing on the hub edge (gaps at the cardinal centers) so nobody
    # accidentally walks straight off the spawn platform into the void.
    for x in range(-24, 24):
        if abs(x) > 1:
            blocks[(x, 61, -24)] = "minecraft:spruce_fence"
            blocks[(x, 61, 23)] = "minecraft:spruce_fence"
    for z in range(-24, 24):
        if abs(z) > 1:
            blocks[(-24, 61, z)] = "minecraft:spruce_fence"
            blocks[(23, 61, z)] = "minecraft:spruce_fence"

    # Duel platform inside the duel box (top surface y=60), plus its
    # mirror at z-500 in the backup box reset_arena clones from.
    for dz in (0, -500):
        for x in range(-40, 41):
            for z in range(110, 191):
                edge = x in (-40, 40) or z in (110, 190)
                blocks[(x, 58, z + dz)] = "minecraft:deepslate_tiles"
                blocks[(x, 59, z + dz)] = "minecraft:stone_bricks"
                blocks[(x, 60, z + dz)] = "minecraft:stone_bricks" if edge else (
                    "minecraft:smooth_quartz" if (x + z) % 2 == 0 else "minecraft:quartz_block")
        for x in range(-40, 41):
            blocks[(x, 61, 110 + dz)] = "minecraft:stone_bricks"
            blocks[(x, 62, 110 + dz)] = "minecraft:stone_bricks"
            blocks[(x, 61, 190 + dz)] = "minecraft:stone_bricks"
            blocks[(x, 62, 190 + dz)] = "minecraft:stone_bricks"
        for z in range(110, 191):
            blocks[(-40, 61, z + dz)] = "minecraft:stone_bricks"
            blocks[(-40, 62, z + dz)] = "minecraft:stone_bricks"
            blocks[(40, 61, z + dz)] = "minecraft:stone_bricks"
            blocks[(40, 62, z + dz)] = "minecraft:stone_bricks"
        for x in (-25, 25):
            blocks[(x, 60, 150 + dz)] = "minecraft:gold_block"
        for px, pz in ((-36, 114), (36, 114), (-36, 186), (36, 186)):
            for y in (61, 62, 63):
                blocks[(px, y, pz + dz)] = "minecraft:spruce_fence"
            blocks[(px, 64, pz + dz)] = "minecraft:lantern"

    # Bot gate pads: floor markers exactly where the vexbot spawn
    # functions put each bot, so gates read clearly in-world.
    def pad(points, name, dx=0, dz=0):
        for px, pz in points:
            blocks[(px, 60, pz)] = name
            blocks[(px + dx, 60, pz + dz)] = name

    pad([(115, -45), (117, -45), (115, -43), (117, -43),
         (119, -45), (119, -43), (113, -45), (113, -43)], "minecraft:red_terracotta", dx=-500)
    pad([(185, -45), (187, -45), (185, -43), (187, -43),
         (183, -45), (183, -43), (189, -45), (189, -43)], "minecraft:purple_terracotta", dx=-500)
    pad([(-115, -45), (-113, -45), (-115, -43), (-113, -43),
         (-185, 45), (-183, 45), (-185, 43), (-183, 43)], "minecraft:yellow_terracotta", dx=-500)
    pad([(150, -20)], "minecraft:gold_block", dx=-500)
    pad([(0, 185)], "minecraft:gray_terracotta", dz=-500)

    # Bedrock safety floors just under every platform and backup, so a
    # fall off an edge is a short drop instead of a void death.
    for x0, x1, z0, z1 in ((-34, 34, -34, 34), (90, 210, -60, 60),
                           (-410, -290, -60, 60), (-210, -90, -60, 60),
                           (-710, -590, -60, 60), (-50, 50, 100, 200),
                           (-50, 50, -400, -300)):
        for x in range(x0, x1 + 1):
            for z in range(z0, z1 + 1):
                blocks.setdefault((x, 53, z), "minecraft:bedrock")
    return blocks


# ------------------------------------------------------------ chunk writing
def chunk_nbt(cx, cz, blocks):
    cols = {}
    sections = {}
    for (x, y, z), name in blocks.items():
        if x // 16 != cx or z // 16 != cz:
            continue
        cols.setdefault((x & 15, z & 15), y)
        if y > cols[(x & 15, z & 15)]:
            cols[(x & 15, z & 15)] = y
        sections.setdefault(y // 16, {})[(x & 15, y & 15, z & 15)] = name

    section_nodes = []
    for sy in sorted(sections):
        cells = sections[sy]
        palette = ["minecraft:air"]
        index_of = {"minecraft:air": 0}
        indices = [0] * 4096
        for (lx, ly, lz), name in cells.items():
            if name not in index_of:
                index_of[name] = len(palette)
                palette.append(name)
            indices[(ly << 8) | (lz << 4) | lx] = index_of[name]
        bits = max(4, (len(palette) - 1).bit_length())
        bs = [(9, "palette", (8, palette))]
        if len(palette) > 1:
            bs.append((12, "data", pack_values(indices, bits)))
        section_nodes.append([
            (3, "Y", sy),
            (10, "block_states", bs),
            (10, "biomes", [(9, "palette", (8, ["minecraft:plains"]))]),
            (7, "SkyLight", bytes([255] * 2048)),
            (7, "BlockLight", bytes(2048)),
        ])

    heights = []
    for lz in range(16):
        for lx in range(16):
            top = cols.get((lx, lz))
            heights.append(0 if top is None else top - MIN_Y + 1)
    heightmap = pack_values(heights, 9)

    return root_nbt([
        (3, "DataVersion", DATA_VERSION),
        (3, "xPos", cx),
        (3, "zPos", cz),
        (1, "isLightOn", 1),
        (8, "Status", "minecraft:full"),
        (9, "sections", (10, section_nodes)),
        (9, "block_entities", (10, [])),
        (9, "Entities", (10, [])),
        (9, "block_ticks", (10, [])),
        (9, "fluid_ticks", (10, [])),
        (10, "Heightmaps", [
            (12, "MOTION_BLOCKING", heightmap),
            (12, "WORLD_SURFACE", heightmap),
        ]),
    ])


def write_region(path, chunks):
    """chunks: {(cx, cz): compressed-ready NBT bytes} within one region."""
    header = bytearray(8192)
    offset_sector = 2
    body = bytearray()
    for (cx, cz), data in sorted(chunks.items()):
        stream = zlib.compress(data, 9)
        payload = struct.pack(">i", len(stream) + 1) + bytes([2]) + stream
        sectors = (len(payload) + 4095) // 4096
        idx = (cz & 31) * 32 + (cx & 31)
        struct.pack_into(">I", header, idx * 4, (offset_sector << 8) | sectors)
        body += payload + bytes(sectors * 4096 - len(payload))
        offset_sector += sectors
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(bytes(header) + bytes(body))


# ------------------------------------------------------------ level.dat
def level_dat():
    overworld = (10, "minecraft:overworld", [
        (8, "type", "minecraft:overworld"),
        (10, "generator", [
            (8, "type", "minecraft:noise"),
            (8, "settings", "minecraft:overworld"),
            (10, "biome_source", [
                (8, "type", "minecraft:fixed"),
                (8, "biome", "minecraft:plains"),
            ]),
        ]),
    ])
    nether = (10, "minecraft:the_nether", [
        (8, "type", "minecraft:the_nether"),
        (10, "generator", [
            (8, "type", "minecraft:noise"),
            (8, "settings", "minecraft:nether"),
            (10, "biome_source", [
                (8, "type", "minecraft:multi_noise"),
                (8, "preset", "minecraft:nether"),
            ]),
        ]),
    ])
    end = (10, "minecraft:the_end", [
        (8, "type", "minecraft:the_end"),
        (10, "generator", [
            (8, "type", "minecraft:noise"),
            (8, "settings", "minecraft:end"),
            (10, "biome_source", [(8, "type", "minecraft:the_end")]),
        ]),
    ])
    nodes = [
        (3, "DataVersion", DATA_VERSION),
        (8, "LevelName", "Unstable Sim Pack"),
        (1, "Difficulty", 2),
        (1, "DifficultyLocked", 0),
        (3, "GameType", 0),
        (1, "allowCommands", 1),
        (4, "GameTime", 0),
        (4, "DayTime", 6000),
        (4, "LastPlayed", 0),
        (3, "SpawnX", 0),
        (3, "SpawnY", 61),
        (3, "SpawnZ", 0),
        (5, "SpawnAngle", 0.0),
        (6, "BorderCenterX", 0.0),
        (6, "BorderCenterZ", 0.0),
        (6, "BorderSize", 59999968.0),
        (6, "BorderMaxSize", 59999968.0),
        (6, "BorderDamagePerBlock", 0.2),
        (6, "BorderSafeZone", 5.0),
        (6, "BorderWarningBlocks", 5.0),
        (6, "BorderWarningTime", 15.0),
        (6, "BorderSizeLerpTarget", 59999968.0),
        (4, "BorderSizeLerpTime", 0),
        (1, "raining", 0),
        (1, "thundering", 0),
        (3, "rainTime", 0),
        (3, "thunderTime", 0),
        (3, "clearWeatherTime", 0),
        (5, "WanderingTraderSpawnChance", 0.25),
        (3, "WanderingTraderSpawnDelay", 24000),
        (3, "initialized", 1),
        (10, "GameRules", []),
        (10, "game_rules", []),
        (10, "WorldGenSettings", [
            (4, "seed", SEED),
            (1, "generate_features", 1),
            (1, "bonus_chest", 0),
            (10, "dimensions", [overworld, nether, end]),
        ]),
        (10, "DataPacks", [
            (9, "Enabled", (8, ["vanilla", "file/unstable_sim_pack"])),
            (9, "Disabled", (8, [])),
        ]),
        (10, "Version", [
            (3, "Id", DATA_VERSION),
            (8, "Name", "1.21.11"),
        ]),
        (3, "version", 19133),
        (3, "LevelDataVersion", DATA_VERSION),
    ]
    # Vanilla level.dat: every field lives inside a single "Data" compound
    # under the root. (Writing them at the root makes 26.x reject the world
    # with "Unknown data version" from the summary gate on Data.version.)
    return gzip.compress(root_nbt([(10, "Data", nodes)]), compresslevel=9, mtime=0)


# ------------------------------------------------------------ build
def main():
    blocks = collect_blocks()
    # Group blocks by chunk once; chunk_nbt then only scans its own blocks.
    by_chunk = {}
    for (x, y, z), name in blocks.items():
        by_chunk.setdefault((x // 16, z // 16), {})[(x, y, z)] = name
    regions = {}
    for cx, cz in sorted(by_chunk):
        regions.setdefault((cx // 32, cz // 32), {})[(cx, cz)] = chunk_nbt(cx, cz, by_chunk[(cx, cz)])

    import shutil
    if WORLD_DIR.exists():
        shutil.rmtree(WORLD_DIR)
    (WORLD_DIR / "region").mkdir(parents=True)
    (WORLD_DIR / "datapacks").mkdir(parents=True)
    (WORLD_DIR / "level.dat").write_bytes(level_dat())
    (WORLD_DIR / "level.dat_old").write_bytes((WORLD_DIR / "level.dat").read_bytes())
    for (rx, rz), chunks in regions.items():
        write_region(WORLD_DIR / "region" / f"r.{rx}.{rz}.mca", chunks)
    pack_zip = PACK_ROOT / "dist" / "unstable_sim_pack.zip"
    assert pack_zip.is_file(), "run tools/validate_pack.py first to build the datapack zip"
    shutil.copy2(pack_zip, WORLD_DIR / "datapacks" / "unstable_sim_pack.zip")

    ZIP_PATH.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(ZIP_PATH, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as zf:
        for path in sorted(WORLD_DIR.rglob("*")):
            if path.is_file():
                zf.write(path, Path("unstable_sim") / path.relative_to(WORLD_DIR))
    nchunks = sum(len(v) for v in regions.values())
    print(f"world blocks={len(blocks)} chunks={nchunks} regions={len(regions)}")
    print(f"wrote {WORLD_DIR.relative_to(REPO)} and {ZIP_PATH.relative_to(REPO)} ({ZIP_PATH.stat().st_size} bytes)")


if __name__ == "__main__":
    main()
