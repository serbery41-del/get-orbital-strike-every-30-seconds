#!/usr/bin/env python3
"""
ApexPvP v2 player custom-kit examples.

Builds example player-customized kits from the shipped gamemode kits
(same slot-JSON format, slots 0-35 inventory / 36-39 armor / 40 offhand),
applying the documented slot swaps a player would make in the kit editor,
then generates matching datapack loot tables + load functions so the
examples can be tried in-game with /function apex:custom/load_<name>.

Every example obeys the custom-kit balance rules enforced by
validate_release.py: no egaps, gamemode totem cap, gapples <= 32,
pearls <= 32, wind charges <= 64, splash pots <= 12 each, and every
mace carries Wind Burst I or II.

Run order: rebalance_kits.py -> build_maps.py -> make_custom_kits.py
"""
import copy
import json
import pathlib

ROOT = pathlib.Path(__file__).resolve().parents[1]
KITS = ROOT / "kits"
OUT = ROOT / "custom-kits" / "examples"
LT_DIR = ROOT / "datapack" / "data" / "apex" / "loot_table" / "custom"
FN_DIR = ROOT / "datapack" / "data" / "apex" / "function" / "custom"


def load(name):
    return {int(k): v for k, v in json.loads((KITS / f"{name}.json").read_text()).items()}


def pot(suffix):
    return {"id": "minecraft:splash_potion", "count": 1,
            "components": {"minecraft:potion_contents": {"potion": f"minecraft:{suffix}"}}}


def plain(item, count=1):
    return {"id": item, "count": count}


def shield():
    return {"id": "minecraft:shield", "count": 1,
            "components": {"minecraft:enchantments":
                           {"minecraft:unbreaking": 3, "minecraft:mending": 1}}}


def find_slot(kit, item_id, potion_suffix=None):
    for slot in sorted(kit):
        v = kit[slot]
        if v.get("id") != item_id:
            continue
        if potion_suffix is None:
            return slot
        pc = v.get("components", {}).get("minecraft:potion_contents", {})
        if isinstance(pc, dict) and pc.get("potion", "").endswith(potion_suffix):
            return slot
    raise KeyError(f"{item_id}/{potion_suffix} not found in base kit")


def swap(kit, item_id, new_item, potion_suffix=None, note=""):
    slot = find_slot(kit, item_id, potion_suffix)
    old = kit[slot].get("id")
    kit[slot] = copy.deepcopy(new_item)
    print(f"  slot {slot}: {old} -> {new_item['id']} {note}")
    return kit


def build_examples():
    examples = {}

    print("mace-aggressive (base: hero Mace kit - trade food/utility for more fight pots)")
    kit = load("mace")
    swap(kit, "minecraft:golden_carrot", pot("strong_strength"), note="(Strength 9->10)")
    swap(kit, "minecraft:water_bucket", pot("strong_swiftness"), note="(Speed 8->9)")
    swap(kit, "minecraft:cobweb", pot("strong_strength"), note="(Strength 10->11)")
    examples["mace-aggressive"] = ("mace", kit)

    print("mace-defensive (base: hero Mace kit - trade Elytra/pots for shield + water)")
    kit = load("mace")
    swap(kit, "minecraft:elytra", shield(), note="(second shield, chestplate stays on)")
    swap(kit, "minecraft:breeze_rod", plain("minecraft:water_bucket"), note="(extra water)")
    swap(kit, "minecraft:splash_potion", plain("minecraft:water_bucket"),
         potion_suffix="strong_strength", note="(one Strength pot traded for water)")
    examples["mace-defensive"] = ("mace", kit)

    print("spear-utility (base: hero Spear kit - trade pots for web/water/breeze utility)")
    kit = load("spear")
    swap(kit, "minecraft:splash_potion", plain("minecraft:breeze_rod", 16),
         potion_suffix="strong_strength", note="(Strength 8->7, more breeze rods)")
    swap(kit, "minecraft:splash_potion", plain("minecraft:cobweb", 16),
         potion_suffix="strong_swiftness", note="(Speed 10->9, more cobweb)")
    swap(kit, "minecraft:golden_carrot", plain("minecraft:water_bucket"), note="(extra water)")
    examples["spear-utility"] = ("spear", kit)

    print("crystal-dr-aggressive (base: Crystal kit from DrDonutt.json - more anchors/obsidian)")
    kit = load("crystal")
    swap(kit, "minecraft:firework_rocket", plain("minecraft:respawn_anchor", 16),
         note="(extra anchor stack)")
    swap(kit, "minecraft:experience_bottle", plain("minecraft:obsidian", 64),
         note="(extra obsidian stack)")
    examples["crystal-dr-aggressive"] = ("crystal", kit)
    return examples


def write_loot_table(path, kit):
    pools = []
    for slot in sorted(kit):
        v = kit[slot]
        functions = [{"function": "minecraft:set_count", "count": v.get("count", 1)}]
        comps = v.get("components")
        if comps:
            functions.append({"function": "minecraft:set_components",
                              "components": copy.deepcopy(comps)})
        pools.append({"rolls": 1, "entries": [
            {"type": "minecraft:item", "name": v["id"], "functions": functions}]})
    path.write_text(json.dumps({"type": "minecraft:generic", "pools": pools}, indent=2) + "\n")


def write_loader(path, name, base):
    path.write_text(
        f"# ApexPvP custom kit: {name} (base gamemode kit: {base})\n"
        f"# Generated by tools/make_custom_kits.py from custom-kits/examples/{name}.json\n"
        "# Datapack loading puts armor in your inventory - right-click pieces to equip.\n"
        "# Save/edit your own variants with the custom kit editor (see CUSTOM_KITS.md).\n"
        "clear @s\n"
        f"loot give @s loot apex:custom/{name}\n"
        f'tellraw @s {{"text":"[ApexPvP] Custom kit \'{name}\' loaded (base: {base}). Right-click armor pieces to equip.","color":"gold"}}\n'
    )


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    LT_DIR.mkdir(parents=True, exist_ok=True)
    FN_DIR.mkdir(parents=True, exist_ok=True)
    for name, (base, kit) in build_examples().items():
        ordered = {str(k): kit[k] for k in sorted(kit)}
        (OUT / f"{name}.json").write_text(json.dumps(ordered, indent=2, ensure_ascii=False) + "\n")
        write_loot_table(LT_DIR / f"{name}.json", kit)
        write_loader(FN_DIR / f"load_{name}.mcfunction", name, base)
        print(f"wrote {name} ({len(kit)} slots, base {base})\n")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
