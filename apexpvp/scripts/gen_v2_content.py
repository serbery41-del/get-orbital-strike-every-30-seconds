#!/usr/bin/env python3
"""
Generates the v1-plugin content for the v2 gamemodes:
  * src/main/resources/kits.yml          <- ../../apex-pvp/kits/*.json (32 gamemodes)
  * src/main/resources/templates/*.litematic <- ../../apex-pvp/maps/structures/*.nbt
  * src/main/java/com/apexpvp/schematic/BundledMaps.java

Run from the apexpvp/ directory after kit/map changes:  python3 scripts/gen_v2_content.py

Kit conversion notes (v2 slot-JSON -> v1 text syntax):
  * armour comes from the v1 `gear:` block (derived from the JSON armour slots);
    GearFactory still enforces maxed netherite for mace/crystal kits.
  * baseline fixes the v2 sources lacked: Sharpness V on swords/axes, Power V on
    bows, Quick Charge III on crossbows (items keep all other v2 enchants/pots).
  * shulker-box contents and loaded crossbow projectiles are dropped (the v1
    item syntax cannot express them); every other component maps across.
"""
import gzip
import json
import pathlib
import struct
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent          # apexpvp/
V2 = ROOT.parent / "apex-pvp"                                   # v2 content tree
KITS_DIR = V2 / "kits"
STRUCT_DIR = V2 / "maps" / "structures"
GAMEMODES_YML = V2 / "gamemodes.yml"
OUT_KITS_YML = ROOT / "src/main/resources/kits.yml"
OUT_TEMPLATES = ROOT / "src/main/resources/templates"
OUT_BUNDLED = ROOT / "src/main/java/com/apexpvp/schematic/BundledMaps.java"

# mode -> (category, arena tag, icon, description, rules)
MODES = [
    ("spear-mace",   "AERIAL",      "MACE",     "MACE",              "Spear and mace duels with wind charges and strength/speed pots.", {}),
    ("mace",         "AERIAL",      "MACE",     "MACE",              "Pure mace combat: Density and Breach maces with Wind Burst.", {}),
    ("sword",        "CLASSIC",     "FLAT",     "DIAMOND_SWORD",     "Pure sword fighting in diamond armour.", {}),
    ("axe",          "CLASSIC",     "FLAT",     "DIAMOND_AXE",       "Axe and shield: disable shields, then punish.", {}),
    ("pot",          "POTION_SMP",  "FLAT",     "SPLASH_POTION",     "Classic pot PvP: healing splash rows, no gapples.", {}),
    ("uhc",          "POTION_SMP",  "UHC",      "GOLDEN_APPLE",      "Ultra hardcore: no natural regeneration, limited healing.",
     {"natural-regen": "false", "hunger": "true"}),
    ("smp",          "POTION_SMP",  "SMP",      "GRASS_BLOCK",       "Semi-vanilla SMP PvP with building and pots.", {}),
    ("diasmp",       "POTION_SMP",  "SMP",      "DIAMOND_CHESTPLATE","Diamond SMP PvP with sword, axe and pickaxe.", {}),
    ("moneysmp",     "POTION_SMP",  "SMP",      "GOLD_BLOCK",        "Money SMP economy PvP with diamond gear.", {}),
    ("nethop",       "HYBRID",      "FLAT",     "NETHERRACK",        "Netherite pot hopping with strength and healing.", {}),
    ("cart",         "EXPLOSIVE",   "FLAT",     "TNT_MINECART",      "Minecart chaos: TNT minecarts, bows and crossbows.", {}),
    ("crystal",      "EXPLOSIVE",   "FLAT_BEDROCK", "END_CRYSTAL",   "Crystal PvP: DrDonutt kit on a flat obsidian arena.",
     {"fast-crystal": "true"}),
    ("anchor",       "EXPLOSIVE",   "FLAT_BEDROCK", "RESPAWN_ANCHOR", "Respawn anchor PvP from the Farex kit.", {"fast-crystal": "true"}),
    ("bow",          "CLASSIC",     "FLAT",     "BOW",               "Bow duels with harming arrows and speed pots.", {}),
    ("crossbow",     "CLASSIC",     "FLAT",     "CROSSBOW",          "Crossbow duels at range.", {}),
    ("shield",       "CLASSIC",     "FLAT",     "SHIELD",            "Shield and axe technique duels.", {}),
    ("spear",        "AERIAL",      "MACE",     "TRIDENT",           "Spear-only duels with wind charges.", {}),
    ("mace-only",    "AERIAL",      "MACE",     "MACE",              "Mace only. No sword, no shortcuts.", {}),
    ("elytra-mace",  "AERIAL",      "MACE_SKY", "ELYTRA",            "Elytra flight mace fights in the sky arena.", {}),
    ("ocean",        "HYBRID",      "FLAT",     "TRIDENT",           "Ocean PvP with building supplies.", {}),
    ("law-hq",       "HYBRID",      "SMP",      "IRON_BARS",         "Defend the HQ fortress against raiders.", {}),
    ("law-raid",     "HYBRID",      "FLAT",     "IRON_DOOR",         "Raid the compound: breach the fortress.", {}),
    ("null-army",    "HYBRID",      "FLAT",     "WITHER_SKELETON_SKULL", "Null army assault with mace support.", {}),
    ("commander",    "HYBRID",      "FLAT",     "BEACON",            "Boss commander fight with full pot rows.", {}),
    ("parrot-army",  "HYBRID",      "FLAT",     "FEATHER",           "Parrot army swarm PvP.", {}),
    ("wemmbu",       "AERIAL",      "MACE",     "MACE",              "Wemmbu-style mace and spear aggression.", {}),
    ("flame",        "AERIAL",      "MACE",     "FIRE_CHARGE",       "Flame mace duels with fire resistance pots.", {}),
    ("mafia",        "HYBRID",      "FLAT",     "SPYGLASS",          "Mafia contract PvP with spear and mace.", {}),
    ("prison-break", "AERIAL",      "FLAT",     "IRON_BARS",       "Break out of the prison cells arena.", {}),
    ("lifesteal",    "POTION_SMP",  "SMP",      "GLISTERING_MELON_SLICE", "Lifesteal SMP PvP with mace support.", {}),
    ("forest",       "POTION_SMP",  "SMP",      "OAK_SAPLING",       "Forest fight with cover and crossbows.", {}),
    ("mole",         "POTION_SMP",  "MOLE",     "DIAMOND_PICKAXE",   "Underground mole PvP: tunnel, trap with levers and TNT.",
     {"build": "true", "block-explosions": "true", "max-build-height": "30"}),
    ("sumo",         "CLASSIC",     "SUMO",     "SLIME_BLOCK",       "Sumo ring-outs: knockback stick and speed, no damage - knock them off the disc.",
     {"sumo": "true", "void-death": "true"}),
    ("boxing",       "CLASSIC",     "FLAT",     "BRICKS",            "Boxing: fists only, first to land 100 hits wins.",
     {"boxing-hits": "100"}),
    ("iron",         "CLASSIC",     "FLAT",     "IRON_SWORD",        "Iron tier duels: iron gear and sharpness III blades.", {}),
    ("debuff",       "POTION_SMP",  "FLAT",     "FERMENTED_SPIDER_EYE", "Debuff wars: slowness, weakness, harming and poison splash rows.", {}),
    ("elytra-pot",   "AERIAL",      "MACE_SKY", "ELYTRA",            "Elytra flight duels with a full row of healing pots.", {}),
    ("crystal-mace", "HYBRID",      "FLAT_BEDROCK", "MACE",          "Crystal kit meets mace: crystals and anchors plus Density wind bursts.",
     {"fast-crystal": "true"}),
    ("cart-mace",    "EXPLOSIVE",   "FLAT",     "TNT_MINECART",      "TNT minecarts with a Density mace and wind charges.", {}),
    ("chaos",        "HYBRID",      "FLAT",     "NETHER_STAR",       "Everything at once: sword, mace, spear, bow, crystals, anchors and carts.", {}),
    ("tnt",          "EXPLOSIVE",   "FLAT",     "TNT",               "TNT PvP: fishing-rod pulls, cobweb traps and blast chaos with strength, speed and heal pots.", {}),
    ("spear-clip",   "HYBRID",      "FLAT",     "NETHERITE_SPEAR",   "Spear Clip PvP: wind-charge launcher shulker, dual maces, spear-lunge clips and a full pot box.", {}),
]

CAT_COLOUR = {"CLASSIC": "yellow", "AERIAL": "aqua", "EXPLOSIVE": "light_purple",
              "POTION_SMP": "red", "HYBRID": "gold"}
TAG_PRIORITY = {"FLAT": 0, "FLAT_BEDROCK": 1, "SUMO": 2, "MACE": 3, "MACE_SKY": 4, "UHC": 5, "SMP": 6, "CRYSTAL": 7, "MOLE": 8}

warnings = []


def warn(msg):
    warnings.append(msg)
    print("WARN:", msg)


def parse_gamemodes():
    """mode id -> (display, map id) from ../../apex-pvp/gamemodes.yml"""
    out = {}
    cur = None
    display = map_id = None
    for raw in GAMEMODES_YML.read_text().splitlines():
        t = raw.strip()
        if raw.startswith("  ") and not raw.startswith("    ") and t.endswith(":") and " " not in t:
            if cur:
                out[cur] = (display, map_id)
            cur, display, map_id = t[:-1], None, None
        elif cur and t.startswith("display:"):
            display = t.split(":", 1)[1].strip().strip('"')
        elif cur and t.startswith("map:"):
            map_id = t.split(":", 1)[1].strip()
    if cur:
        out[cur] = (display, map_id)
    return out


def yq(s):
    return "'" + str(s).replace("'", "''") + "'"


def flat_text(el):
    if el is None:
        return ""
    if isinstance(el, str):
        return el
    if isinstance(el, dict):
        parts = [el.get("text", "") if isinstance(el.get("text", ""), str) else ""]
        for extra in el.get("extra", []) or []:
            parts.append(flat_text(extra))
        return "".join(parts)
    return ""


def item_spec(it):
    """One v1 item spec (material + tokens) from a v2 slot-JSON item."""
    raw_id = it["id"]
    short = raw_id.split(":")[-1]
    comps = it.get("components", {}) or {}
    tokens = []
    if short == "netherite_spear":
        tokens.append("netherite_spear|trident")
    elif short == "diamond_spear":
        tokens.append("diamond_spear|trident")
    else:
        tokens.append(short)
    count = it.get("count", 1)
    if count != 1:
        tokens.append(f"x{count}")
    ench = comps.get("minecraft:enchantments", {}) or {}
    ench_names = {k.split(":")[-1]: v for k, v in ench.items()}
    # v1 baseline fixes where the v2 source shipped unenchanted weapons
    if (short.endswith("_sword") or short.endswith("_axe")) and "sharpness" not in ench_names:
        ench_names["sharpness"] = 5
    if short == "bow" and "power" not in ench_names:
        ench_names["power"] = 5
    if short == "crossbow" and "quick_charge" not in ench_names:
        ench_names["quick_charge"] = 3
    for name, lvl in ench_names.items():
        tokens.append(f"{name}:{lvl}")
    pc = comps.get("minecraft:potion_contents", {}) or {}
    if isinstance(pc, dict) and pc.get("potion"):
        tokens.append("potion:" + pc["potion"].split(":")[-1])
    if "minecraft:container" in comps:
        warn(f"{short}: shulker contents dropped (v1 item syntax cannot express containers)")
    if "minecraft:charged_projectiles" in comps:
        warn(f"{short}: loaded projectile dropped (crossbow shipped unloaded)")
    if "minecraft:custom_name" in comps:
        text = flat_text(comps["minecraft:custom_name"]).replace(" ", "_")
        if text:
            tokens.append(f"name:{text}")
    if "minecraft:unbreakable" in comps:
        tokens.append("unbreakable")
    return " ".join(tokens)


def gear_block(kit):
    pieces = {}
    for slot, want in ((36, "boots"), (37, "leggings"), (38, "chestplate"), (39, "helmet")):
        it = kit.get(str(slot))
        pieces[want] = it
    helm = pieces["helmet"] or {}
    material = helm.get("id", "minecraft:diamond_helmet").split(":")[-1].rsplit("_", 1)[0].upper()
    def lvl(piece, name):
        it = pieces.get(piece)
        if not it:
            return 0
        ench = (it.get("components", {}) or {}).get("minecraft:enchantments", {}) or {}
        return int(ench.get(f"minecraft:{name}", 0) or 0)
    protection = max(lvl(p, "protection") for p in pieces)
    unbreaking = max(lvl(p, "unbreaking") for p in pieces)
    mending = any(lvl(p, "mending") >= 1 for p in pieces)
    ff = lvl("boots", "feather_falling")
    lines = [
        f"      material: {material}",
        f"      protection: {protection}",
        f"      unbreaking: {unbreaking}",
        f"      mending: {'true' if mending else 'false'}",
    ]
    if ff > 0:
        lines.append(f"      feather-falling: {ff}")
    if lvl("leggings", "blast_protection") > 0:
        lines.append("      blast-leggings: true")
    if lvl("boots", "blast_protection") > 0:
        lines.append("      blast-boots: true")
    for key, val in [("aqua-affinity", lvl("helmet", "aqua_affinity")), ("respiration", lvl("helmet", "respiration")),
                     ("swift-sneak", lvl("leggings", "swift_sneak")), ("depth-strider", lvl("boots", "depth_strider"))]:
        if val > 0:
            lines.append(f"      {key}: {val}")
    return lines


def gen_kits_yml(gamemodes):
    out = [
        "# ApexPvP kits (generated by scripts/gen_v2_content.py from ../../apex-pvp/kits/*.json - 32 gamemode kits).",
        "# items: '<slot 0-35|helmet|chestplate|leggings|boots|offhand> <material>[|fallback] [xAMOUNT] [enchant:level] [potion:type] [name:Text] [unbreakable]'",
        "# gear: armour material/enchants. Mace and crystal kits are always forced to maxed netherite (spec section 6).",
        "# Admins can replace any kit in game with /apexpvp kit save <id> (stored in kit-overrides.yml).",
        "kits:",
    ]
    for mode_id, category, tag, icon, desc, rules in MODES:
        display, _map = gamemodes.get(mode_id, (mode_id, None))
        kit = json.loads((KITS_DIR / f"{mode_id}.json").read_text())
        out += [
            f"  {mode_id}:",
            f"    name: {yq('<' + CAT_COLOUR[category] + '>' + display)}",
            f"    description: {yq(desc)}",
            f"    category: {category}",
            f"    icon: {icon}",
            "    ranked: true",
            f"    arena-tags: [{tag}]",
        ]
        # Building is on in every kit now; explosions stay whatever the entry set (KitRules defaults
        # block-explosions to the build value, so pin it explicitly to preserve prior behaviour).
        effective = {"build": "true", "block-explosions": "false", **rules}
        out.append("    rules:")
        for k, v in effective.items():
            out.append(f"      {k}: {v}")
        out.append("    gear:")
        out += gear_block(kit)
        out.append("    items:")
        specs = [(slot, item_spec(kit[str(slot)]))
                 for slot in sorted((int(s) for s in kit.keys())) if slot < 36]
        if tag == "MACE_SKY":
            # Sky modes wear the elytra: move it from the inventory into the chestplate slot
            # (GearFactory then preserves it instead of overwriting with a chestplate).
            for i, (slot, spec) in enumerate(specs):
                if kit[str(slot)]["id"].endswith(":elytra"):
                    specs[i] = ("chestplate", spec)
                    break
        for slot, spec in specs:
            out.append(f"      - {yq(str(slot) + ' ' + spec)}")
        if "40" in kit:
            out.append(f"    offhand: {yq(item_spec(kit['40']))}")
    return "\n".join(out) + "\n"


# ------------------------------------------------------------ minimal NBT io

class Reader:
    def __init__(self, data):
        self.d = data
        self.i = 0

    def take(self, n):
        out = self.d[self.i:self.i + n]
        self.i += n
        return out

    def u8(self):
        return self.take(1)[0]

    def i16(self):
        return struct.unpack(">h", self.take(2))[0]

    def i32(self):
        return struct.unpack(">i", self.take(4))[0]

    def i64(self):
        return struct.unpack(">q", self.take(8))[0]

    def f32(self):
        return struct.unpack(">f", self.take(4))[0]

    def f64(self):
        return struct.unpack(">d", self.take(8))[0]

    def string(self):
        n = struct.unpack(">H", self.take(2))[0]
        return self.take(n).decode("utf-8")

    def payload(self, t):
        if t == 1: return struct.unpack(">b", self.take(1))[0]
        if t == 2: return self.i16()
        if t == 3: return self.i32()
        if t == 4: return self.i64()
        if t == 5: return self.f32()
        if t == 6: return self.f64()
        if t == 7:
            n = self.i32(); return self.take(n)
        if t == 8: return self.string()
        if t == 9:
            et = self.u8(); n = self.i32()
            return (et, [self.payload(et) for _ in range(n)])
        if t == 10:
            out = {}
            while True:
                ct = self.u8()
                if ct == 0:
                    break
                name = self.string()
                out[name] = self.payload(ct)
            return out
        if t == 11:
            n = self.i32(); return [self.i32() for _ in range(n)]
        if t == 12:
            n = self.i32(); return [self.i64() for _ in range(n)]
        raise ValueError(f"bad tag {t}")


def read_nbt(data):
    r = Reader(data)
    assert r.u8() == 10
    r.string()
    return r.payload(10)


class Writer:
    def __init__(self):
        self.buf = bytearray()

    def u8(self, v): self.buf.append(v & 0xFF)
    def i16(self, v): self.buf += struct.pack(">h", v)
    def i32(self, v): self.buf += struct.pack(">i", v)
    def i64(self, v):
        v &= (1 << 64) - 1
        if v >= 1 << 63:
            v -= 1 << 64
        self.buf += struct.pack(">q", v)
    def string(self, s):
        b = s.encode("utf-8")
        self.buf += struct.pack(">H", len(b)) + b

    def payload(self, v):
        # v: ("s",str) ("i",int) ("l",int) ("la",[longs]) ("list",elemtype,[payloads]) ("c",{name:payload})
        kind = v[0]
        if kind == "s":
            self.string(v[1])
        elif kind == "i":
            self.i32(v[1])
        elif kind == "l":
            self.i64(v[1])
        elif kind == "la":
            self.i32(len(v[1]))
            for x in v[1]:
                self.i64(x)
        elif kind == "list":
            self.u8(v[1])
            self.i32(len(v[2]))
            for item in v[2]:
                self.payload(item)
        elif kind == "c":
            for name, sub in v[1].items():
                self.u8(TAG_OF[sub[0]])
                self.string(name)
                self.payload(sub)
            self.u8(0)
        else:
            raise ValueError(kind)

    def named(self, name, v):
        self.u8(TAG_OF[v[0]])
        self.string(name)
        self.payload(v)


TAG_OF = {"s": 8, "i": 3, "l": 4, "la": 12, "list": 9, "c": 10}


def as_int_list(v):
    if isinstance(v, tuple) and v[0] == 3:
        return v[1]
    return list(v)


def convert_map(map_id, display):
    root = read_nbt(gzip.decompress((STRUCT_DIR / f"{map_id}.nbt").read_bytes()))
    sx, sy, sz = as_int_list(root["size"])
    palette_src = root["palette"][1]
    palette_names = [dict(p)["Name"] for p in palette_src]
    blocks = root["blocks"][1]

    palette = ["minecraft:air"]
    pal_index = {"minecraft:air": 0}
    cells = {}
    for b in blocks:
        pos = as_int_list(b["pos"])
        name = palette_names[b["state"]]
        if name == "minecraft:air":
            continue
        if name not in pal_index:
            pal_index[name] = len(palette)
            palette.append(name)
        cells[tuple(pos)] = pal_index[name]

    volume = sx * sy * sz
    bits = max(2, (len(palette) - 1).bit_length())
    packed = [0] * ((volume * bits + 63) // 64 + 1)  # +1 guards readers that peek at the next long for a spanning entry
    for (x, y, z), idx in cells.items():
        i = (y * sz + z) * sx + x
        start = i * bits
        a, off = divmod(start, 64)
        packed[a] |= idx << off
        if off + bits > 64:
            packed[a + 1] |= idx >> (64 - off)

    pal_entries = [("c", {"Name": ("s", name)}) for name in palette]
    region = ("c", {
        "Position": ("c", {"x": ("i", 0), "y": ("i", 0), "z": ("i", 0)}),
        "Size": ("c", {"x": ("i", sx), "y": ("i", sy), "z": ("i", sz)}),
        "BlockStatePalette": ("list", 10, pal_entries),
        "BlockStates": ("la", packed),
        "TileEntities": ("list", 10, []),
    })
    meta = ("c", {
        "Name": ("s", display),
        "Author": ("s", "ApexPvP v2"),
        "Description": ("s", f"{map_id} - ApexPvP v2 bundled arena"),
        "TimeCreated": ("l", 0),
        "TotalBlocks": ("i", len(cells)),
        "TotalVolume": ("i", volume),
        "RegionCount": ("i", 1),
        "Version": ("i", 1),
    })
    w = Writer()
    w.buf.append(10)
    w.string("")
    w.named("Metadata", meta)
    w.named("Regions", ("c", {"main": region}))
    w.u8(0)
    return bytes(w.buf)


def gen_bundled_java(gamemodes):
    entries = []
    for mode_id, _cat, tag, _icon, _desc, _rules in MODES:
        display, map_id = gamemodes[mode_id]
        entries.append((TAG_PRIORITY[tag], mode_id, map_id, display, tag))
    entries.sort(key=lambda e: (e[0], e[1]))  # FLAT first (fastest duel availability), then alphabetical
    lines = [
        "package com.apexpvp.schematic;",
        "",
        "import java.util.List;",
        "",
        "/** Bundled v2 arena templates (resources/templates/*.litematic), generated by scripts/gen_v2_content.py. */",
        "public final class BundledMaps {",
        "",
        "    public record Entry(String mapId, String display, String tag) {}",
        "",
        "    public static final List<Entry> MAPS = List.of(",
    ]
    for idx, (_prio, _mode, map_id, display, tag) in enumerate(entries):
        comma = "," if idx < len(entries) - 1 else ""
        lines.append(f'            new Entry("{map_id}", "{display}", "{tag}"){comma}')
    lines += ["    );", "", "    private BundledMaps() {}", "}", ""]
    return "\n".join(lines), entries


def main():
    gamemodes = parse_gamemodes()
    OUT_TEMPLATES.mkdir(parents=True, exist_ok=True)
    OUT_KITS_YML.write_text(gen_kits_yml(gamemodes))
    java_text, entries = gen_bundled_java(gamemodes)
    OUT_BUNDLED.write_text(java_text)
    for _prio, _mode, map_id, display, _tag in entries:
        data = convert_map(map_id, display)
        (OUT_TEMPLATES / f"{map_id}.litematic").write_bytes(data)
    print(f"wrote kits.yml ({len(MODES)} kits), {len(entries)} templates, BundledMaps.java")
    if warnings:
        print(f"{len(warnings)} conversion warning(s) above")
    return 0


if __name__ == "__main__":
    sys.exit(main())
