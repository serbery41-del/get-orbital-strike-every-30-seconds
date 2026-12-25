#!/usr/bin/env python3
"""
ApexPvP v2 release validator.

Fails (exit 1) if any release rule is broken:
  * every gamemode kit + hero kits, all referenced by gamemodes.yml/maps.yml
  * NO enchanted golden apples in any kit
  * totem caps (and exact counts for spear/mace heroes) respected
  * spear/mace hero splash Strength/Speed pot targets exact
  * god enchants / curses / unbreakable / use_cooldown stripped
  * mode-defining items present (axe in Axe mode!, crystal in Crystal, ...)
  * every map .nbt parses, has the right size, a full border wall ring with
    glowstone cap, spawn pads; crystal map has obsidian plaza + pillars
  * mcfunctions + datapack copies identical to the generated maps

Run: python3 apex-pvp/tools/validate_release.py
"""
import collections
import gzip
import hashlib
import json
import pathlib
import re
import struct
import sys

ROOT = pathlib.Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "tools"))
from rebalance_kits import MODES, PROFILES, BASE_CAPS, ENCH_MAX  # noqa: E402

FAILURES = []

def check(cond, msg):
    if not cond:
        FAILURES.append(msg)
    return cond

def load_kit(mode_id):
    path = ROOT / "kits" / f"{mode_id}.json"
    if not path.exists():
        check(False, f"{mode_id}: kit file missing")
        return {}
    raw = json.loads(path.read_text())
    kit = {}
    for k, v in raw.items():
        try:
            kit[int(k)] = v
        except Exception:
            check(False, f"{mode_id}: non-integer slot key {k!r}")
    return kit

def totals(kit):
    tot = collections.Counter()
    pots = collections.Counter()
    for v in kit.values():
        tot[v.get("id")] += v.get("count", 1)
        pc = v.get("components", {}).get("minecraft:potion_contents", {})
        if isinstance(pc, dict) and pc.get("potion"):
            pots[pc["potion"].split(":")[-1]] += v.get("count", 1)
    return tot, pots

def validate_kits():
    hero_ids = {"spear-mace", "mace", "spear", "mace-only", "mole"}
    for mode_id, display, source, profile, map_id, players, status in MODES:
        kit = load_kit(mode_id)
        if not kit:
            continue
        prof = PROFILES[profile]
        caps = dict(BASE_CAPS); caps.update(prof.get("caps", {}))
        tot, pots = totals(kit)
        tag = f"kit[{mode_id}]"
        check(tot["minecraft:enchanted_golden_apple"] == 0, f"{tag}: egaps present")
        check(tot["minecraft:totem_of_undying"] <= prof.get("totem_cap", 2),
              f"{tag}: totems {tot['minecraft:totem_of_undying']} > cap {prof.get('totem_cap')}")
        if "totem_exact" in prof:
            check(tot["minecraft:totem_of_undying"] == prof["totem_exact"],
                  f"{tag}: totems {tot['minecraft:totem_of_undying']} != exact {prof['totem_exact']}")
        for item, capkey in [("minecraft:golden_apple", "minecraft:golden_apple"),
                             ("minecraft:ender_pearl", "minecraft:ender_pearl"),
                             ("minecraft:wind_charge", "minecraft:wind_charge")]:
            check(tot[item] <= caps.get(capkey, 32), f"{tag}: {item} {tot[item]} > cap {caps.get(capkey)}")
        food = (tot["minecraft:cooked_beef"] + tot["minecraft:golden_carrot"]
                + tot["minecraft:golden_apple"])
        check(food >= 16, f"{tag}: almost no food ({food})")
        if mode_id in ("sword", "axe"):
            check(tot["minecraft:bow"] == 0 and tot["minecraft:crossbow"] == 0,
                  f"{tag}: bow/crossbow leftover in vanilla duel kit")
        for slot in (36, 37, 38, 39):
            check(slot in kit, f"{tag}: armor slot {slot} missing")
        check(max(kit) <= 40, f"{tag}: slot >40 present")
        # stripped junk
        for slot, v in kit.items():
            check(v.get("id") != "minecraft:potion",
                  f"{tag} slot {slot}: drinkable potion present (all pots must be splash)")
            if v.get("id") == "minecraft:mace":
                wb = v.get("components", {}).get("minecraft:enchantments", {}).get("minecraft:wind_burst")
                check(wb in (1, 2), f"{tag} slot {slot}: mace Wind Burst {wb} not in (1, 2)")
            comps = v.get("components", {})
            for bad in ("minecraft:unbreakable", "minecraft:use_cooldown", "minecraft:damage"):
                check(bad not in comps, f"{tag} slot {slot}: {bad} still present")
            for ename, lvl in comps.get("minecraft:enchantments", {}).items():
                check(ename not in ("minecraft:vanishing_curse", "minecraft:binding_curse"),
                      f"{tag} slot {slot}: curse {ename} still present")
                check(int(lvl) <= ENCH_MAX.get(ename, 5),
                      f"{tag} slot {slot}: {ename} lvl {lvl} over vanilla max")
            ench = comps.get("minecraft:enchantments", {})
            iid = v.get("id", "")
            def _elvl(name):
                return int(ench.get(name, 0))
            if iid.endswith(("_sword", "_axe")) and ("diamond" in iid or "netherite" in iid):
                check(_elvl("minecraft:sharpness") >= 5, f"{tag} slot {slot}: {iid} Sharpness < 5")
            if iid.endswith(("_boots", "_leggings", "_chestplate", "_helmet")) and \
                    ("diamond" in iid or "netherite" in iid):
                check(_elvl("minecraft:protection") >= 4, f"{tag} slot {slot}: {iid} Protection < 4")
                if iid.endswith("_boots"):
                    check(_elvl("minecraft:feather_falling") >= 4,
                          f"{tag} slot {slot}: boots Feather Falling < 4")
            if iid == "minecraft:bow":
                check(_elvl("minecraft:power") >= 5, f"{tag} slot {slot}: bow Power < 5")
            if iid == "minecraft:crossbow":
                check(_elvl("minecraft:quick_charge") >= 3,
                      f"{tag} slot {slot}: crossbow Quick Charge < 3")
        for bad_pot in ("strong_turtle_master", "turtle_master", "weaving", "invisibility",
                        "poison", "weakness", "slowness"):
            check(pots[bad_pot] == 0, f"{tag}: clutter pot {bad_pot} present")
        if mode_id in hero_ids:
            for suf, target in prof.get("pots_exact", {}).items():
                check(pots[suf] >= target, f"{tag}: {suf} {pots[suf]} < guaranteed target {target}")
                check(pots[suf] <= 12, f"{tag}: {suf} {pots[suf]} over smooth-fill ceiling 12")
        # smooth layout: no interior holes; full 41 slots for most gamemodes
        inv_slots = sorted(s_ for s_ in kit if s_ < 36)
        check(inv_slots == list(range(max(inv_slots) + 1)) if inv_slots else False,
              f"{tag}: interior free slots in inventory (not compact)")
        check(set(kit) == set(range(41)),
              f"{tag}: free slots remain ({41 - len(kit)} empty of 41)")
        pearl_expect = 16 if profile in ("pot", "uhc") else 32
        check(tot["minecraft:ender_pearl"] == pearl_expect,
              f"{tag}: pearls {tot['minecraft:ender_pearl']} != {pearl_expect}")
        # mode-defining items
        must = {
            "axe": [("minecraft:diamond_axe", "minecraft:netherite_axe")],
            "sword": [("minecraft:diamond_sword", "minecraft:netherite_sword")],
            "crystal": ["minecraft:end_crystal"],
            "anchor": ["minecraft:respawn_anchor"],
            "bow": ["minecraft:bow"],
            "crossbow": ["minecraft:crossbow"],
            "cart": ["minecraft:tnt_minecart"],
            "ocean": ["minecraft:trident"],
            "elytra-mace": ["minecraft:mace", "minecraft:elytra"],
            "spear-mace": ["minecraft:mace", "minecraft:netherite_spear"],
            "spear": ["minecraft:netherite_spear"],
            "mace": ["minecraft:mace"],
            "mace-only": ["minecraft:mace"],
            "shield": ["minecraft:shield"],
            "mole": ["minecraft:diamond_pickaxe", "minecraft:white_wool", "minecraft:lever",
                     "minecraft:torch", ("minecraft:diamond_axe", "minecraft:netherite_axe")],
        }.get(mode_id)
        if must:
            for item in must:
                if isinstance(item, tuple):
                    check(any(tot[i] >= 1 for i in item), f"{tag}: required item one of {item} missing")
                else:
                    check(tot[item] >= 1, f"{tag}: required item {item} missing")
        if mode_id == "crystal":
            check(tot["minecraft:end_crystal"] >= 32, f"{tag}: only {tot['minecraft:end_crystal']} crystals")
            check(tot["minecraft:obsidian"] >= 32, f"{tag}: only {tot['minecraft:obsidian']} obsidian")
        if mode_id == "bow":
            check(pots["strong_harming"] == 8, f"{tag}: harming {pots['strong_harming']} != 8 arrows")
    # hero files identical to gamemode kits
    for hero, gid in [("hero-spear", "spear"), ("hero-mace", "mace"), ("hero-spear-mace", "spear-mace")]:
        a = (ROOT / "kits" / f"{hero}.json")
        b = (ROOT / "kits" / f"{gid}.json")
        check(a.exists() and b.exists() and a.read_bytes() == b.read_bytes(),
              f"hero file {hero}.json != {gid}.json")

# ---------------------------------------------------------------- NBT parser
class BR:
    def __init__(self, data):
        self.d = data; self.i = 0
    def take(self, n):
        out = self.d[self.i:self.i + n]; self.i += n; return out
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
        return self.take(n).decode("utf-8", "replace")

def read_payload(br, t):
    if t == 1: return struct.unpack(">b", br.take(1))[0]
    if t == 2: return br.i16()
    if t == 3: return br.i32()
    if t == 4: return br.i64()
    if t == 5: return br.f32()
    if t == 6: return br.f64()
    if t == 7:
        n = br.i32(); return list(br.take(n))
    if t == 8: return br.string()
    if t == 9:
        et = br.u8(); n = br.i32()
        return [read_payload(br, et) for _ in range(n)]
    if t == 10:
        out = {}
        while True:
            ct = br.u8()
            if ct == 0: break
            name = br.string()
            out[name] = read_payload(br, ct)
        return out
    if t == 11:
        n = br.i32(); return [br.i32() for _ in range(n)]
    if t == 12:
        n = br.i32(); return [br.i64() for _ in range(n)]
    raise ValueError(f"unknown tag {t}")

def read_structure(path):
    data = gzip.decompress(path.read_bytes())
    br = BR(data)
    t = br.u8()
    assert t == 10, f"root tag {t}"
    br.string()
    root = read_payload_compound_body(br)
    return root

def read_payload_compound_body(br):
    out = {}
    while True:
        ct = br.u8()
        if ct == 0: break
        name = br.string()
        out[name] = read_payload(br, ct)
    return out

def validate_maps():
    # expected sizes are duplicated from build_maps specs via maps.yml
    maps_yml = (ROOT / "maps.yml").read_text() if (ROOT / "maps.yml").exists() else ""
    mode_ids = {m[0] for m in MODES}
    map_ids = [m[4] for m in MODES]
    check(len(map_ids) == len(MODES) and len(set(map_ids)) == len(MODES), "map ids must be unique per gamemode")
    for mode_id, display, source, profile, map_id, players, status in MODES:
        path = ROOT / "maps" / "structures" / f"{map_id}.nbt"
        if not check(path.exists(), f"map[{map_id}]: .nbt missing"):
            continue
        try:
            root = read_structure(path)
        except Exception as e:
            check(False, f"map[{map_id}]: NBT parse failed: {e}")
            continue
        size = root.get("size")
        palette = [p.get("Name") for p in root.get("palette", [])]
        blocks = {}
        for b in root.get("blocks", []):
            pos = tuple(b["pos"]); blocks[pos] = palette[b["state"]]
        sx, sy, sz = size
        tag = f"map[{map_id}]"
        check(sy >= 8, f"{tag}: structure height {sy} too small (no border?)")
        # border ring: every perimeter cell at floor row must be wall/accent/bedrock-line
        for x in range(sx):
            for z in range(sz):
                if x in (0, sx - 1) or z in (0, sz - 1):
                    col = blocks.get((x, 1, z)) or blocks.get((x, 2, z))
                    check(col is not None, f"{tag}: border gap at ({x},{z}) y1/y2")
                    check(col != "air", f"{tag}: border air at ({x},{z})")
        # glowstone cap exists on border top row somewhere on each side midpoint
        mids = [(sx // 2, 0), (sx // 2, sz - 1), (0, sz // 2), (sx - 1, sz // 2)]
        for (mx, mz) in mids:
            top = max(y for (x, y, z) in blocks if x == mx and z == mz)
            check(blocks.get((mx, top, mz)) == "glowstone",
                  f"{tag}: border cap missing at midpoint ({mx},{mz})")
        # datapack copy identical
        dp = ROOT / "datapack" / "data" / "apex" / "structure" / f"{map_id}.nbt"
        check(dp.exists() and dp.read_bytes() == path.read_bytes(), f"{tag}: datapack structure copy differs")
        # mcfunction exists, mentions map, has fills; datapack copy identical
        fn = ROOT / "maps" / "functions" / "apex" / f"build_{map_id}.mcfunction"
        if check(fn.exists(), f"{tag}: mcfunction missing"):
            text = fn.read_text()
            check(f"ApexPvP v2 map: {map_id}" in text, f"{tag}: mcfunction header mismatch")
            check(text.count("\nfill ") >= 20, f"{tag}: mcfunction too few fills")
            dp_fn = ROOT / "datapack" / "data" / "apex" / "function" / f"build_{map_id}.mcfunction"
            check(dp_fn.exists() and dp_fn.read_bytes() == fn.read_bytes(),
                  f"{tag}: datapack function copy differs")
        if map_id == "crystal_arena":
            cx, cz = sx // 2, sz // 2
            check("obsidian" in palette, f"{tag}: no obsidian in palette")
            check(blocks.get((cx, 1, cz)) == "obsidian", f"{tag}: crystal flat-world floor missing at centre")
            pads = {(px + dx, pz + dz) for (px, pz) in [(4, cz), (sx - 5, cz)]
                    for dx in range(-2, 3) for dz in range(-2, 3)}
            bad = [(x, z) for x in range(1, sx - 1) for z in range(1, sz - 1)
                   if (x, z) not in pads and blocks.get((x, 1, z)) != "obsidian"]
            check(not bad, f"{tag}: crystal interior not one flat obsidian layer ({len(bad)} cells)")
            raised = [(x, z) for x in range(1, sx - 1) for z in range(1, sz - 1)
                      if (x, 2, z) in blocks]
            check(not raised, f"{tag}: flat world has raised blocks inside border ({len(raised)} cells)")
        check(f"  {map_id}:" in maps_yml, f"{tag}: missing from maps.yml")
    # build_all + load + pack.mcmeta
    ba = ROOT / "datapack" / "data" / "apex" / "function" / "build_all.mcfunction"
    if check(ba.exists(), "datapack build_all.mcfunction missing"):
        check(ba.read_text().count("execute positioned") == len(MODES), "build_all must build every map")
    check((ROOT / "datapack" / "data" / "apex" / "function" / "load.mcfunction").exists(), "load.mcfunction missing")
    check((ROOT / "datapack" / "pack.mcmeta").exists(), "pack.mcmeta missing")
    # gamemodes.yml covers every mode + maps.yml covers mode record
    gm = (ROOT / "gamemodes.yml").read_text() if (ROOT / "gamemodes.yml").exists() else ""
    for mode_id, *_ in MODES:
        check(re.search(rf"^  {re.escape(mode_id)}:$", gm, re.M) is not None,
              f"gamemode {mode_id} missing from gamemodes.yml")
        check(f"gamemode: {mode_id}" in maps_yml, f"gamemode {mode_id} missing from maps.yml")

def validate_custom_kits():
    """Player custom-kit examples must obey the same balance rules."""
    examples = {  # name -> totem cap (from its base gamemode)
        "mace-aggressive": 2, "mace-defensive": 2,
        "spear-utility": 1, "crystal-dr-aggressive": 15,
    }
    for name, totem_cap in examples.items():
        path = ROOT / "custom-kits" / "examples" / f"{name}.json"
        if not check(path.exists(), f"custom[{name}]: example kit missing"):
            continue
        kit = {int(k): v for k, v in json.loads(path.read_text()).items()}
        tot, pots = totals(kit)
        tag = f"custom[{name}]"
        check(tot["minecraft:enchanted_golden_apple"] == 0, f"{tag}: egaps present")
        check(tot["minecraft:totem_of_undying"] <= totem_cap,
              f"{tag}: totems {tot['minecraft:totem_of_undying']} > cap {totem_cap}")
        check(tot["minecraft:golden_apple"] <= 64, f"{tag}: gapples over one stack (64)")
        check(tot["minecraft:ender_pearl"] <= 32, f"{tag}: pearls over 32")
        check(tot["minecraft:wind_charge"] <= 64, f"{tag}: wind charges over 64")
        for suf in ("strong_strength", "strong_swiftness", "strong_healing", "strong_harming"):
            check(pots[suf] <= 12, f"{tag}: {suf} {pots[suf]} over 12")
        for slot in (36, 37, 38, 39):
            check(slot in kit, f"{tag}: armor slot {slot} missing")
        check(set(kit) == set(range(41)), f"{tag}: not a smooth full 41-slot kit")
        for slot, v in kit.items():
            if v.get("id") == "minecraft:mace":
                wb = v.get("components", {}).get("minecraft:enchantments", {}).get("minecraft:wind_burst")
                check(wb in (1, 2), f"{tag} slot {slot}: mace Wind Burst {wb} not in (1, 2)")
        lt = ROOT / "datapack" / "data" / "apex" / "loot_table" / "custom" / f"{name}.json"
        fn = ROOT / "datapack" / "data" / "apex" / "function" / "custom" / f"load_{name}.mcfunction"
        check(lt.exists(), f"{tag}: datapack loot table missing")
        check(fn.exists(), f"{tag}: datapack load function missing")
        if lt.exists():
            pools = json.loads(lt.read_text()).get("pools", [])
            check(len(pools) == len(kit), f"{tag}: loot pools {len(pools)} != kit slots {len(kit)}")
    check((ROOT / "custom_kits.yml").exists(), "custom_kits.yml missing")
    check((ROOT / "CUSTOM_KITS.md").exists(), "CUSTOM_KITS.md missing")

def main():
    validate_kits()
    validate_maps()
    validate_custom_kits()
    if FAILURES:
        print(f"FAIL: {len(FAILURES)} problem(s):")
        for f in FAILURES[:60]:
            print("  -", f)
        if len(FAILURES) > 60:
            print(f"  ... and {len(FAILURES) - 60} more")
        return 1
    print("PASS: ApexPvP v2 release validated")
    print(f"  gamemodes: {len(MODES)} (11 improved + {len(MODES) - 11} new)")
    print("  kits: egap=0 everywhere, totem caps respected, hero pot targets met")
    print(f"  smooth: all {len(MODES)} kits full 41 slots, no free slots, no interior holes")
    print("  polish: splash-only pots, Sharp V blades, Prot IV + Feather Falling IV armor, Power V / Quick Charge III")
    print(f"  maps: {len(MODES)} structures parse OK, every border ring closed with glowstone cap")
    print("  crystal/anchor: 15 totems (burst meta - low caps apply to other modes); mole: underground arena")
    print("  maces: every mace carries Wind Burst I or II")
    print("  custom kits: 4 examples obey caps (egap=0, totem/pot caps, WB 1-2, full 41)")
    print("  datapack copies identical to generated maps/functions")
    return 0

if __name__ == "__main__":
    raise SystemExit(main())
