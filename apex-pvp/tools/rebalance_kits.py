#!/usr/bin/env python3
"""
ApexPvP v2 kit rebalancer.

Reads the original slot-JSON kits from the user's Drive file "KIts.zip"
(709 inventory JSONs: slots 0-8 hotbar, 9-35 main inventory, 36 boots,
37 leggings, 38 chestplate, 39 helmet, 40 offhand) and writes realistic,
tournament-style ApexPvP v2 kits to apex-pvp/kits/<gamemode>.json in the
exact same slot-JSON format, so the existing kit loader can read them
unchanged.

Rebalance rules (the "make it realistic" pass):
  * enchanted golden apples (egaps): 0 in every gamemode kit
  * totems: capped per profile (spear/mace = 2 total incl. offhand)
  * regular golden apples: capped (32 competitive, 16 vanilla duel modes)
  * spear/mace kits get MORE splash Strength + Speed pots (exact targets)
  * god enchants clamped to vanilla maxima, curses/unbreakable/use_cooldown
    stripped, turtle-master/weaving/invis/poison clutter pots removed
  * broken source kits fixed by templates (e.g. Pvp-Axe had no axe at all,
    Pvp-Sword had no food/pearls/gaps, Pvp-Uhc had no food/healing)
  * XP bottles / logs / 64x cobweb+breeze filler removed from competitive kits

Run:  python3 apex-pvp/tools/rebalance_kits.py [path-to-KIts.zip]
Default zip path: <repo>/google_drive/KIts.zip (downloaded from Drive)
"""
import copy
import json
import pathlib
import sys
import zipfile
from collections import Counter

ROOT = pathlib.Path(__file__).resolve().parents[1]          # apex-pvp/
REPO = ROOT.parent
KITS_DIR = ROOT / "kits"
ZIP_PATH = pathlib.Path(sys.argv[1]) if len(sys.argv) > 1 else REPO / "google_drive" / "KIts.zip"

# ---------------------------------------------------------------- item factories
def plain(item, count=1):
    return {"id": item, "count": count}

def ench(item, enchantments, count=1, name=None):
    it = {"id": item, "count": count,
          "components": {"minecraft:enchantments": dict(enchantments)}}
    if name:
        it["components"]["minecraft:custom_name"] = name
    return it

def pot(potion, kind="splash_potion"):
    return {"id": f"minecraft:{kind}", "count": 1,
            "components": {"minecraft:potion_contents": {"potion": f"minecraft:{potion}"}}}

def armor_set(material):
    """Prot IV tournament armor. material: 'netherite' or 'diamond'."""
    p = material
    return {
        36: ench(f"minecraft:{p}_boots", {"minecraft:protection": 4, "minecraft:feather_falling": 4,
                                         "minecraft:depth_strider": 3, "minecraft:unbreaking": 3,
                                         "minecraft:mending": 1}),
        37: ench(f"minecraft:{p}_leggings", {"minecraft:protection": 4, "minecraft:unbreaking": 3,
                                            "minecraft:mending": 1}),
        38: ench(f"minecraft:{p}_chestplate", {"minecraft:protection": 4, "minecraft:unbreaking": 3,
                                               "minecraft:mending": 1}),
        39: ench(f"minecraft:{p}_helmet", {"minecraft:protection": 4, "minecraft:respiration": 3,
                                          "minecraft:aqua_affinity": 1, "minecraft:unbreaking": 3,
                                          "minecraft:mending": 1}),
    }

# Kits whose meta is blast protection: boots + leggings wear Blast Protection IV
# instead of Protection IV (helmet/chestplate stay Protection IV).
BLAST_KITS = {"crystal", "anchor", "crystal-mace", "chaos"}

def blast_boots_legs(kit):
    """Swap Protection IV -> Blast Protection IV on boots (36) and leggings (37)."""
    for slot in (36, 37):
        item = kit.get(slot)
        if not item:
            continue
        enchants = item.setdefault("components", {}).setdefault("minecraft:enchantments", {})
        enchants.pop("minecraft:protection", None)
        enchants["minecraft:blast_protection"] = 4
    return kit

def ensure_cobweb_stack(kit):
    """Every kit that carries cobwebs carries a full stack: top the biggest
    cobweb pile up to 64 (kits without cobwebs stay cobweb-free)."""
    slots = [s for s, v in kit.items() if v.get("id") == "minecraft:cobweb"]
    if not slots:
        return kit
    slot = max(slots, key=lambda s: kit[s].get("count", 1))
    if kit[slot].get("count", 1) < 64:
        kit[slot]["count"] = 64
    return kit

SW_NETHERITE = lambda: ench("minecraft:netherite_sword",
    {"minecraft:sharpness": 5, "minecraft:fire_aspect": 2, "minecraft:sweeping_edge": 3,
     "minecraft:unbreaking": 3, "minecraft:mending": 1})
SW_DIAMOND = lambda: ench("minecraft:diamond_sword",
    {"minecraft:sharpness": 5, "minecraft:fire_aspect": 2, "minecraft:sweeping_edge": 3,
     "minecraft:unbreaking": 3, "minecraft:mending": 1})
AXE_NETHERITE = lambda: ench("minecraft:netherite_axe",
    {"minecraft:sharpness": 5, "minecraft:efficiency": 5, "minecraft:unbreaking": 3,
     "minecraft:mending": 1})
AXE_DIAMOND = lambda: ench("minecraft:diamond_axe",
    {"minecraft:sharpness": 5, "minecraft:efficiency": 5, "minecraft:unbreaking": 3,
     "minecraft:mending": 1})
SPEAR_NETHERITE = lambda: ench("minecraft:netherite_spear",
    {"minecraft:sharpness": 5, "minecraft:lunge": 3, "minecraft:fire_aspect": 2,
     "minecraft:unbreaking": 3, "minecraft:mending": 1})
MACE_DENSITY = lambda name=None: ench("minecraft:mace",
    {"minecraft:density": 5, "minecraft:wind_burst": 2, "minecraft:fire_aspect": 2,
     "minecraft:unbreaking": 3, "minecraft:mending": 1}, name=name)
MACE_BREACH = lambda name=None: ench("minecraft:mace",
    {"minecraft:breach": 4, "minecraft:wind_burst": 1, "minecraft:fire_aspect": 2,
     "minecraft:unbreaking": 3, "minecraft:mending": 1}, name=name)
SHIELD = lambda: ench("minecraft:shield",
    {"minecraft:unbreaking": 3, "minecraft:mending": 1})
BOW_ITEM = lambda: ench("minecraft:bow",
    {"minecraft:power": 5, "minecraft:punch": 2, "minecraft:flame": 1,
     "minecraft:infinity": 1, "minecraft:unbreaking": 3, "minecraft:mending": 1})
XBOX_ITEM = lambda: ench("minecraft:crossbow",
    {"minecraft:piercing": 4, "minecraft:quick_charge": 3,
     "minecraft:unbreaking": 3, "minecraft:mending": 1})
TRIDENT = lambda: ench("minecraft:trident",
    {"minecraft:impaling": 5, "minecraft:loyalty": 3, "minecraft:channeling": 1,
     "minecraft:unbreaking": 3, "minecraft:mending": 1})
ELYTRA = lambda: ench("minecraft:elytra",
    {"minecraft:unbreaking": 3, "minecraft:mending": 1})

# ---------------------------------------------------------------- profiles
# caps are maxima (trim only) unless listed in pots_exact / ensure_* (exact add).
BASE_CAPS = {
    "minecraft:enchanted_golden_apple": 0,   # no egaps anywhere
    "minecraft:golden_apple": 64,   # one full stack
    "minecraft:ender_pearl": 32,
    "minecraft:wind_charge": 32,
    "minecraft:cobweb": 16,
    "minecraft:breeze_rod": 16,
    "minecraft:experience_bottle": 0,
    "minecraft:oak_log": 0,
    "minecraft:golden_carrot": 32,
    "minecraft:cooked_beef": 64,
    "minecraft:tnt_minecart": 16,
    "minecraft:end_crystal": 64,
    "minecraft:obsidian": 64,
    "minecraft:glowstone": 32,
    "minecraft:respawn_anchor": 32,
    "minecraft:firework_rocket": 32,
    "minecraft:arrow": 64,
    "minecraft:tipped_arrow": 64,
    "minecraft:snowball": 32,
}
POT_CAPS_BASE = {  # splash/drink potions by suffix
    "strong_strength": 8, "long_strength": 2,
    "strong_swiftness": 8, "long_swiftness": 4, "swiftness": 2,
    "long_fire_resistance": 2, "fire_resistance": 0,
    "strong_healing": 0, "healing": 0,
    "strong_harming": 0, "harming": 0,
    "long_regeneration": 0, "regeneration": 0,
    "turtle_master": 0, "strong_turtle_master": 0, "long_turtle_master": 0,
    "weaving": 0, "invisibility": 0, "poison": 0, "weakness": 0, "slowness": 0,
}

PROFILES = {
    # heroes are hand-built below; profiles exist for documentation/caps parity
    # pots_exact = guaranteed minimum splash counts; smooth fill may top up.
    "spear_mace": dict(caps={"minecraft:wind_charge": 64}, totem_cap=2, totem_exact=2, offhand="totem", armor="netherite",
                       pots_exact={"strong_strength": 8, "strong_swiftness": 8, "long_fire_resistance": 2}),
    "mace": dict(caps={"minecraft:wind_charge": 64}, totem_cap=2, totem_exact=2, offhand="totem", armor="netherite",
                 pots_exact={"strong_strength": 8, "strong_swiftness": 8, "long_fire_resistance": 2}),
    "spear_only": dict(caps={"minecraft:wind_charge": 64}, totem_cap=1, totem_exact=1, offhand="shield", armor="netherite",
                       pots_exact={"strong_strength": 6, "strong_swiftness": 8, "long_fire_resistance": 2}),
    "mace_only": dict(caps={"minecraft:wind_charge": 64}, totem_cap=2, totem_exact=2, offhand="totem", armor="netherite",
                      pots_exact={"strong_strength": 6, "strong_swiftness": 6, "long_fire_resistance": 2}),
    "vanilla_sword": dict(totem_cap=1, totem_exact=1, offhand="totem", armor="diamond",
                          remove_items=["minecraft:bow", "minecraft:crossbow", "minecraft:arrow",
                                        "minecraft:spectral_arrow", "minecraft:tipped_arrow"],
                          caps={"minecraft:ender_pearl": 16,
                                "minecraft:wind_charge": 0, "minecraft:cobweb": 0,
                                "minecraft:breeze_rod": 0},
                          pot_caps={"strong_strength": 0, "strong_swiftness": 0, "long_strength": 0, "long_swiftness": 0, "long_fire_resistance": 0},
                          ensure_weapons=[SW_DIAMOND], ensure_beef=64, ensure_gap=64, ensure_pearl=16),
    "vanilla_axe": dict(totem_cap=0, totem_exact=0, offhand="shield", armor="diamond",
                        remove_items=["minecraft:bow", "minecraft:crossbow", "minecraft:arrow",
                                      "minecraft:spectral_arrow", "minecraft:tipped_arrow"],
                        caps={"minecraft:ender_pearl": 16,
                              "minecraft:wind_charge": 0, "minecraft:cobweb": 0,
                              "minecraft:breeze_rod": 0},
                        pot_caps={"strong_strength": 0, "strong_swiftness": 0, "long_strength": 0, "long_swiftness": 0, "long_fire_resistance": 0},
                        ensure_weapons=[AXE_DIAMOND], ensure_beef=64, ensure_gap=64, ensure_pearl=16),
    "pot": dict(totem_cap=0, totem_exact=0, offhand="beef", armor="diamond",
                caps={"minecraft:golden_apple": 0, "minecraft:ender_pearl": 16,
                      "minecraft:wind_charge": 0, "minecraft:cobweb": 0, "minecraft:breeze_rod": 0},
                pots_exact={"strong_healing": 24, "strong_swiftness": 4,
                            "strong_strength": 4, "long_regeneration": 2},
                ensure_weapons=[SW_DIAMOND], ensure_pearl=16),
    "uhc": dict(totem_cap=0, totem_exact=0, offhand="shield", armor="diamond", ensure_pearl=16,
                caps={"minecraft:golden_apple": 64, "minecraft:wind_charge": 0},
                pots_exact={"strong_healing": 4, "strong_swiftness": 2},
                pot_caps={"strong_strength": 0, "long_fire_resistance": 1},
                ensure_beef=32, ensure_gap=64),
    "smp": dict(totem_cap=2, totem_min=1, offhand="shield", armor="netherite",
                pot_caps={"strong_strength": 6, "strong_swiftness": 6},
                ensure_beef=64),
    "diamond_smp": dict(totem_cap=1, offhand="shield", armor="diamond",
                        caps={"minecraft:ender_pearl": 16, "minecraft:wind_charge": 0},
                        pot_caps={"strong_strength": 0, "strong_swiftness": 0, "long_strength": 0, "long_swiftness": 0,
                                  "long_fire_resistance": 1},
                        ensure_beef=64),
    "money_smp": dict(totem_cap=1, totem_min=1, offhand="shield", armor="diamond", ensure_pearl=16,
                      pot_caps={"strong_strength": 6, "strong_healing": 4, "long_fire_resistance": 2},
                      ensure_beef=64),
    "nethop": dict(totem_cap=2, totem_exact=2, offhand="totem", armor="netherite",
                   caps={"minecraft:ender_pearl": 32},
                   pots_exact={"strong_strength": 4, "strong_swiftness": 4, "strong_healing": 8},
                   ensure_weapons=[AXE_NETHERITE], ensure_beef=64, ensure_gap=64,
                   ensure_pearl=16, ensure_wind=32),
    "tnt": dict(caps={"minecraft:wind_charge": 0}, totem_cap=0, totem_exact=0, offhand="shield", armor="diamond"),
    "clip": dict(caps={"minecraft:wind_charge": 128}, totem_cap=4, totem_exact=4, offhand="totem", armor="netherite"),
    "cart": dict(totem_cap=1, totem_exact=1, offhand="totem", armor="netherite",
                 pot_caps={"strong_strength": 3, "strong_swiftness": 3, "long_fire_resistance": 2},
                 ensure_beef=64),
    "crystal": dict(totem_cap=15, totem_exact=15, offhand="totem", armor="netherite",
                    caps={"minecraft:experience_bottle": 16},
                    pots_exact={"strong_strength": 2, "strong_swiftness": 2},
                    ensure_stacks=[("minecraft:end_crystal", 64), ("minecraft:obsidian", 64),
                                   ("minecraft:glowstone", 32), ("minecraft:respawn_anchor", 64),
                                   ("minecraft:firework_rocket", 32)],
                    ensure_gap=64, ensure_pearl=32),
    "anchor": dict(totem_cap=15, totem_exact=15, offhand="totem", armor="netherite",
                   caps={"minecraft:experience_bottle": 16, "minecraft:end_crystal": 32},
                   pots_exact={"strong_strength": 2, "strong_swiftness": 2},
                   ensure_stacks=[("minecraft:respawn_anchor", 32), ("minecraft:end_crystal", 32),
                                  ("minecraft:obsidian", 64), ("minecraft:glowstone", 32)],
                   ensure_gap=64, ensure_pearl=32),
    "bow": dict(totem_cap=1, totem_exact=1, offhand="totem", armor="netherite",
                caps={"minecraft:ender_pearl": 16, "minecraft:wind_charge": 0},
                harming_arrows=8,
                pots_exact={"strong_swiftness": 4,
                            "strong_strength": 3, "long_fire_resistance": 2},
                ensure_weapons=[BOW_ITEM], ensure_gap=64, ensure_pearl=16,
                ensure_stacks=[("minecraft:arrow", 64)]),
    "crossbow": dict(totem_cap=1, totem_exact=1, offhand="totem", armor="netherite",
                     caps={"minecraft:ender_pearl": 16, "minecraft:wind_charge": 0},
                     pots_exact={"strong_harming": 4, "strong_swiftness": 4,
                                 "strong_strength": 3, "long_fire_resistance": 2},
                     ensure_weapons=[XBOX_ITEM], ensure_gap=64, ensure_pearl=16,
                     ensure_stacks=[("minecraft:arrow", 64)]),
    "shield_mode": dict(totem_cap=1, totem_exact=1, offhand="shield", armor="netherite",
                        caps={"minecraft:ender_pearl": 16},
                        pots_exact={"strong_strength": 4, "strong_swiftness": 4,
                                    "long_fire_resistance": 1},
                        ensure_weapons=[AXE_NETHERITE], ensure_beef=64, ensure_gap=64, ensure_pearl=16),
    "elytra_mace": dict(totem_cap=2, totem_exact=2, offhand="totem", armor="netherite",
                        pots_exact={"strong_strength": 4, "strong_swiftness": 4},
                        caps={"minecraft:wind_charge": 64},
                        pot_caps={"strong_strength": 6, "strong_swiftness": 6, "strong_healing": 4},
                        ensure_weapons=[MACE_DENSITY], ensure_gap=64, ensure_pearl=32,
                        ensure_wind=64, ensure_beef=64),
    "ocean": dict(totem_cap=2, totem_min=1, offhand="shield", armor="netherite", ensure_pearl=16,
                  pot_caps={"strong_strength": 4, "strong_swiftness": 6, "strong_healing": 4},
                  ensure_weapons=[TRIDENT], ensure_beef=64),
    "hq": dict(totem_cap=2, totem_min=1, offhand="shield", armor="netherite", ensure_pearl=16,
               pot_caps={"strong_strength": 4, "strong_swiftness": 4, "strong_healing": 4},
               ensure_beef=64),
    "army": dict(totem_cap=2, totem_min=1, offhand="shield", armor="netherite", ensure_pearl=16,
                 pot_caps={"strong_strength": 4, "strong_swiftness": 4, "strong_healing": 4},
                 ensure_beef=64),
    "boss": dict(totem_cap=4, offhand="totem", armor="netherite",
                 pot_caps={"strong_strength": 6, "strong_swiftness": 6, "strong_healing": 8},
                 ensure_beef=64),
    "boss_spear_mace": dict(totem_cap=3, offhand="totem", armor="netherite",
                            caps={"minecraft:wind_charge": 64},
                            pots_exact={"strong_strength": 6, "strong_swiftness": 6,
                                        "long_fire_resistance": 2},
                            ensure_wind=64, ensure_gap=64, ensure_beef=64),
    "flame": dict(totem_cap=2, totem_exact=2, offhand="totem", armor="netherite",
                  caps={"minecraft:wind_charge": 64},
                  pots_exact={"strong_strength": 6, "strong_swiftness": 6,
                              "long_fire_resistance": 2},
                  ensure_wind=64, ensure_gap=64, ensure_beef=64),
    "mafia": dict(totem_cap=2, totem_min=1, offhand="shield", armor="netherite", ensure_pearl=16,
                  pot_caps={"strong_strength": 4, "strong_swiftness": 4, "strong_healing": 4},
                  ensure_beef=64),
    "prison": dict(totem_cap=2, totem_exact=2, offhand="totem", armor="netherite",
                   caps={"minecraft:wind_charge": 64},
                   pots_exact={"strong_strength": 6, "strong_swiftness": 6,
                               "long_fire_resistance": 2},
                   ensure_wind=64, ensure_gap=64, ensure_beef=64),
    "lifesteal": dict(totem_cap=2, totem_min=1, offhand="shield", armor="netherite", ensure_pearl=16,
                      pot_caps={"strong_strength": 6, "strong_swiftness": 6},
                      ensure_beef=64),
    "forest": dict(totem_cap=2, totem_min=1, offhand="shield", armor="netherite", ensure_pearl=16,
                   pot_caps={"strong_strength": 4, "strong_swiftness": 6, "strong_healing": 4},
                   ensure_beef=64),
    "mole": dict(caps={"minecraft:wind_charge": 0}, totem_cap=2, totem_exact=2, offhand="totem",
                 armor="diamond",
                 pots_exact={"strong_strength": 4, "strong_swiftness": 4}),
    "sumo": dict(totem_cap=0, totem_exact=0, offhand="beef", armor="leather",
                 caps={"minecraft:ender_pearl": 0, "minecraft:wind_charge": 64},
                 pots_exact={"strong_swiftness": 8}),
    "boxing": dict(totem_cap=1, totem_exact=1, offhand="totem", armor="diamond",
                   caps={"minecraft:wind_charge": 32},
                   pots_exact={"strong_strength": 6, "strong_swiftness": 6, "strong_healing": 4}),
    "iron": dict(totem_cap=1, totem_exact=1, offhand="totem", armor="iron",
                 caps={"minecraft:ender_pearl": 16, "minecraft:wind_charge": 0},
                 pots_exact={"strong_swiftness": 4, "strong_strength": 2}),
    "debuff": dict(totem_cap=2, totem_exact=2, offhand="totem", armor="diamond",
                   caps={"minecraft:ender_pearl": 16, "minecraft:wind_charge": 0},
                   pot_caps={"strong_slowness": 12, "long_slowness": 12, "long_weakness": 8,
                             "strong_weakness": 8, "strong_harming": 6, "strong_poison": 6,
                             "strong_healing": 6, "strong_strength": 4, "strong_swiftness": 8},
                   pots_exact={"strong_slowness": 6, "long_weakness": 6, "strong_swiftness": 4}),
    "elytra_pot": dict(totem_cap=1, totem_exact=1, offhand="totem", armor="diamond",
                       caps={"minecraft:golden_apple": 0, "minecraft:ender_pearl": 16},
                       pots_exact={"strong_healing": 16, "strong_swiftness": 6, "strong_strength": 2}),
    "cart_mace": dict(totem_cap=2, totem_exact=2, offhand="totem", armor="netherite",
                      caps={"minecraft:wind_charge": 64},
                      pots_exact={"strong_strength": 3, "strong_swiftness": 3, "long_fire_resistance": 1}),
    "chaos": dict(totem_cap=5, totem_exact=5, offhand="totem", armor="netherite",
                  caps={"minecraft:end_crystal": 64, "minecraft:obsidian": 128,
                        "minecraft:respawn_anchor": 64, "minecraft:tnt_minecart": 16,
                        "minecraft:wind_charge": 64},
                  pots_exact={"strong_strength": 6, "strong_swiftness": 6, "strong_healing": 4}),
}

# --- smooth fill plans: no free slots in most gamemodes -------------------
# After rebalancing, inventory items are compacted (no interior holes) and the
# remaining slots are filled smoothly with profile-appropriate items:
# splash Strength/Speed rows for melee modes, crystal supplies for Crystal,
# food rows for the minimalist vanilla/duel modes. Hero pot targets in
# pots_exact are guaranteed minimums; the fill may top them up to fill_caps.
def _fill(profile, cycle, caps):
    PROFILES[profile].update(fill_cycle=cycle, fill_caps=caps)

POT_S = ("pot", "strong_strength")
POT_V = ("pot", "strong_swiftness")
POT_H = ("pot", "strong_healing")
BEEF64 = ("item", "minecraft:cooked_beef", 64)
WATER = ("item", "minecraft:water_bucket", 1)
FOOD_CYCLE = [BEEF64, ("item", "minecraft:golden_carrot", 32),
              ("item", "minecraft:cooked_porkchop", 64), ("item", "minecraft:bread", 64),
              ("item", "minecraft:baked_potato", 64), WATER,
              ("item", "minecraft:cobweb", 64)]
FOOD_CAPS = {"minecraft:cooked_beef": 192, "minecraft:golden_carrot": 64,
             "minecraft:cooked_porkchop": 64, "minecraft:bread": 64,
             "minecraft:baked_potato": 64, "minecraft:water_bucket": 6,
             "minecraft:cobweb": 64}
for _p in ("vanilla_sword", "vanilla_axe", "diamond_smp"):
    _fill(_p, FOOD_CYCLE, FOOD_CAPS)
_fill("uhc", [BEEF64, ("item", "minecraft:cooked_porkchop", 32), POT_H, POT_V, WATER,
              ("item", "minecraft:golden_apple", 16)],
      {"minecraft:cooked_beef": 160, "minecraft:cooked_porkchop": 64,
       "pot:strong_healing": 8, "pot:strong_swiftness": 6,
       "minecraft:water_bucket": 4, "minecraft:golden_apple": 64})
PROFILES["uhc"].setdefault("caps", {})["minecraft:golden_apple"] = 64
_fill("crystal", [("item", "minecraft:obsidian", 64), ("item", "minecraft:end_crystal", 64),
                  ("item", "minecraft:glowstone", 32), POT_S, POT_V,
                  ("item", "minecraft:firework_rocket", 32),
                  ("item", "minecraft:experience_bottle", 16)],
      {"minecraft:obsidian": 256, "minecraft:end_crystal": 128, "minecraft:glowstone": 64,
       "pot:strong_strength": 4, "pot:strong_swiftness": 4,
       "minecraft:firework_rocket": 64, "minecraft:experience_bottle": 16})
PROFILES["crystal"]["caps"].update({"minecraft:obsidian": 128, "minecraft:end_crystal": 128, "minecraft:respawn_anchor": 64,
                                    "minecraft:glowstone": 64})
_fill("anchor", [("item", "minecraft:respawn_anchor", 16), ("item", "minecraft:end_crystal", 32),
                 ("item", "minecraft:obsidian", 64), ("item", "minecraft:glowstone", 32),
                 POT_S, POT_V],
      {"minecraft:respawn_anchor": 64, "minecraft:end_crystal": 96, "minecraft:obsidian": 256,
       "minecraft:glowstone": 64, "pot:strong_strength": 4, "pot:strong_swiftness": 4})
PROFILES["anchor"]["caps"].update({"minecraft:respawn_anchor": 64, "minecraft:end_crystal": 96,
                                   "minecraft:obsidian": 128, "minecraft:glowstone": 64})
for _bp, _extra in (("bow", None), ("crossbow", None)):
    _fill(_bp, [("item", "minecraft:arrow", 64), POT_V, POT_S,
                ("item", "minecraft:snowball", 16), BEEF64],
          {"minecraft:arrow": 192, "pot:strong_swiftness": 8, "pot:strong_strength": 8,
           "minecraft:snowball": 32, "minecraft:cooked_beef": 128})
    PROFILES[_bp].setdefault("caps", {})["minecraft:arrow"] = 192
_fill("pot", [POT_H, POT_S, POT_V],
      {"pot:strong_healing": 30, "pot:strong_strength": 6, "pot:strong_swiftness": 6})
_fill("boss", [POT_S, POT_V, POT_H, BEEF64],
      {"pot:strong_strength": 12, "pot:strong_swiftness": 12, "pot:strong_healing": 8,
       "minecraft:cooked_beef": 128})
_fill("sumo", [POT_V, BEEF64, ("item", "minecraft:golden_apple", 64), ("item", "minecraft:wind_charge", 32)],
      {"pot:strong_swiftness": 16, "minecraft:cooked_beef": 256, "minecraft:golden_apple": 128, "minecraft:wind_charge": 64})
_fill("boxing", [POT_S, POT_V, POT_H, BEEF64],
      {"pot:strong_strength": 8, "pot:strong_swiftness": 8, "pot:strong_healing": 8, "minecraft:cooked_beef": 128})
_fill("iron", [BEEF64, ("item", "minecraft:golden_carrot", 32), POT_V, POT_S],
      {"minecraft:cooked_beef": 192, "minecraft:golden_carrot": 64, "pot:strong_swiftness": 8, "pot:strong_strength": 6})
_fill("debuff", [("pot", "strong_slowness"), ("pot", "long_weakness"), POT_V, BEEF64],
      {"pot:strong_slowness": 12, "pot:long_weakness": 8, "pot:strong_swiftness": 8, "minecraft:cooked_beef": 128})
_fill("elytra_pot", [POT_H, POT_V, ("item", "minecraft:firework_rocket", 32), BEEF64],
      {"pot:strong_healing": 24, "pot:strong_swiftness": 8, "minecraft:firework_rocket": 64, "minecraft:cooked_beef": 128})
_fill("cart_mace", [POT_S, POT_V, BEEF64, ("item", "minecraft:tnt_minecart", 16)],
      {"pot:strong_strength": 6, "pot:strong_swiftness": 6, "minecraft:cooked_beef": 128, "minecraft:tnt_minecart": 32})
_fill("chaos", [POT_S, POT_V, POT_H, BEEF64],
      {"pot:strong_strength": 8, "pot:strong_swiftness": 8, "pot:strong_healing": 8, "minecraft:cooked_beef": 128})

# id, display, source kit in KIts.zip, profile, map id, players, status
MODES = [
    ("spear-mace", "Spear Mace", "Pvp-Spearmace.json", "spear_mace", "spear_mace_arena", "1v1 / 2v2", "improved"),
    ("mace", "Mace", "Pvp-Mace.json", "mace", "mace_arena", "1v1 / 2v2", "improved"),
    ("sword", "Sword", "Pvp-Sword.json", "vanilla_sword", "sword_arena", "1v1", "improved"),
    ("axe", "Axe", "Pvp-Axe.json", "vanilla_axe", "axe_arena", "1v1", "improved"),
    ("pot", "Pot", "Pvp-Pot.json", "pot", "pot_arena", "1v1 / 2v2", "improved"),
    ("uhc", "UHC", "Pvp-Uhc.json", "uhc", "uhc_arena", "1v1 / FFA", "improved"),
    ("smp", "SMP", "Pvp-Smp.json", "smp", "smp_arena", "FFA", "improved"),
    ("diasmp", "Diamond SMP", "Pvp-diasmp.json", "diamond_smp", "diasmp_arena", "FFA", "improved"),
    ("moneysmp", "Money SMP", "Pvp-moneysmp.json", "money_smp", "moneysmp_arena", "FFA", "improved"),
    ("nethop", "Netherite OP", "Pvp-Nethop.json", "nethop", "nethop_arena", "1v1 / FFA", "improved"),
    ("cart", "Cart (TNT Minecart)", "Pvp-Cart.json", "cart", "cart_arena", "1v1 / 2v2", "improved"),
    ("crystal", "Crystal", "DrDonutt.json", "crystal", "crystal_arena", "1v1 / 2v2", "NEW"),
    ("anchor", "Anchor", "Farex_x.json", "anchor", "anchor_arena", "1v1", "NEW"),
    ("bow", "Bow", "Bow.json", "bow", "bow_arena", "1v1", "NEW"),
    ("crossbow", "Crossbow", "PeanutCrossBow.json", "crossbow", "crossbow_arena", "1v1", "NEW"),
    ("shield", "Shield", "shield.json", "shield_mode", "shield_arena", "1v1", "NEW"),
    ("spear", "Spear Only", "FlameSpear.json", "spear_only", "spear_arena", "1v1 / 2v2", "NEW"),
    ("mace-only", "Mace Only", "OnlyMacePeanut.json", "mace_only", "mace_only_arena", "1v1", "NEW"),
    ("elytra-mace", "Elytra Mace", "Elytra_Mace_Kit.json", "elytra_mace", "elytra_arena", "1v1 / FFA", "NEW"),
    ("ocean", "Trident Ocean", "invisknightgreatsea.json", "ocean", "ocean_arena", "1v1", "NEW"),
    ("law-hq", "LAW HQ", "lawsoliderHQ_2.json", "hq", "law_hq_arena", "2v2 / 5v5", "NEW"),
    ("law-raid", "LAW Raid", "PrisonbreakLawHQLawmen.json", "hq", "law_raid_arena", "5v5", "NEW"),
    ("null-army", "Null Army", "NullArmy.json", "army", "null_army_arena", "5v5 / FFA", "NEW"),
    ("commander", "Commander", "commandernull.json", "boss", "commander_arena", "1vBoss / 2vBoss", "NEW"),
    ("parrot-army", "Parrot Army", "ParrotArmyKit.json", "army", "parrot_army_arena", "5v5 / FFA", "NEW"),
    ("wemmbu", "Wemmbu", "wemmbuarachnid.json", "boss_spear_mace", "wemmbu_arena", "1v1 / 2v2", "NEW"),
    ("flame", "Flame Mace", "flamemace.json", "flame", "flame_arena", "1v1 / 2v2", "NEW"),
    ("mafia", "Mafia", "mafia_kit_upgraded.json", "mafia", "mafia_arena", "FFA / teams", "NEW"),
    ("prison-break", "Prison Break", "PrisonBreakFlameFragsMace.json", "prison", "prison_arena", "2v2 / 5v5", "NEW"),
    ("lifesteal", "Lifesteal", "macelifesteal.json", "lifesteal", "lifesteal_arena", "FFA", "NEW"),
    ("forest", "Forest Fight", "FlameForestFight.json", "forest", "forest_arena", "1v1 / FFA", "NEW"),
    ("mole", "Mole PvP", "(template - no mole kit in KIts.zip)", "mole", "mole_arena", "1v1 / 2v2", "NEW"),
    ("sumo", "Sumo", "(template - new gamemode)", "sumo", "sumo_arena", "1v1", "NEW"),
    ("boxing", "Boxing", "(template - new gamemode)", "boxing", "boxing_arena", "1v1", "NEW"),
    ("iron", "Iron", "(template - new gamemode)", "iron", "iron_arena", "1v1", "NEW"),
    ("debuff", "Debuff", "(template - new gamemode)", "debuff", "debuff_arena", "1v1", "NEW"),
    ("elytra-pot", "Elytra Pot", "(template - new gamemode)", "elytra_pot", "elytra_pot_arena", "1v1 / FFA", "NEW"),
    ("crystal-mace", "Crystal Mace", "(template - crystal kit + mace)", "crystal", "crystal_mace_arena", "1v1", "NEW"),
    ("cart-mace", "Cart Mace", "(template - cart kit + mace)", "cart_mace", "cart_mace_arena", "1v1", "NEW"),
    ("chaos", "Chaos", "(template - new gamemode)", "chaos", "chaos_arena", "1v1 / FFA", "NEW"),
    ("tnt", "TNT PvP", "(template - TNT rod arena kit)", "tnt", "tnt_arena", "1v1 / 2v2", "NEW"),
    ("spear-clip", "Spear Clip PvP", "(template - launcher clip kit)", "clip", "spear_clip_arena", "1v1 / 2v2", "NEW"),
]

ENCH_MAX = {
    "minecraft:sharpness": 5, "minecraft:sweeping_edge": 3, "minecraft:fire_aspect": 2,
    "minecraft:knockback": 2, "minecraft:looting": 3, "minecraft:efficiency": 5,
    "minecraft:unbreaking": 3, "minecraft:mending": 1, "minecraft:fortune": 3,
    "minecraft:silk_touch": 1, "minecraft:protection": 4, "minecraft:feather_falling": 4,
    "minecraft:depth_strider": 3, "minecraft:respiration": 3, "minecraft:aqua_affinity": 1,
    "minecraft:soul_speed": 3, "minecraft:swift_sneak": 3, "minecraft:density": 5,
    "minecraft:breach": 4, "minecraft:wind_burst": 2, "minecraft:lunge": 3,
    "minecraft:power": 5, "minecraft:punch": 2, "minecraft:flame": 1, "minecraft:infinity": 1,
    "minecraft:piercing": 4, "minecraft:quick_charge": 3, "minecraft:multishot": 1,
    "minecraft:impaling": 5, "minecraft:loyalty": 3, "minecraft:channeling": 1,
    "minecraft:riptide": 3, "minecraft:thorns": 3, "minecraft:blast_protection": 4,
    "minecraft:fire_protection": 4, "minecraft:projectile_protection": 4,
}
REMOVE_ENCHANTS = {"minecraft:vanishing_curse", "minecraft:binding_curse"}
REMOVE_COMPONENTS = {"minecraft:unbreakable", "minecraft:damage", "minecraft:use_cooldown",
                     "minecraft:repair_cost"}
REPLACEABLE = ["minecraft:experience_bottle", "minecraft:oak_log", "minecraft:cobweb",
               "minecraft:breeze_rod", "minecraft:golden_carrot", "minecraft:snowball"]

# ---------------------------------------------------------------- helpers
def sanitize(item):
    it = copy.deepcopy(item)
    comps = it.get("components")
    if isinstance(comps, dict):
        for k in REMOVE_COMPONENTS:
            comps.pop(k, None)
        enchants = comps.get("minecraft:enchantments")
        if isinstance(enchants, dict):
            new = {}
            for name, lvl in enchants.items():
                if name in REMOVE_ENCHANTS:
                    continue
                cap = ENCH_MAX.get(name, 5)
                try:
                    lvl = int(lvl)
                except Exception:
                    continue
                new[name] = max(1, min(lvl, cap))
            comps["minecraft:enchantments"] = new
        if it.get("id") == "minecraft:mace":
            enchants = comps.setdefault("minecraft:enchantments", {})
            wb = enchants.get("minecraft:wind_burst")
            if wb is None:
                enchants["minecraft:wind_burst"] = 2 if "minecraft:density" in enchants else 1
            elif int(wb) > 2:
                enchants["minecraft:wind_burst"] = 2
        if not comps:
            it.pop("components", None)
    return it

def potion_name(item):
    pc = item.get("components", {}).get("minecraft:potion_contents", {})
    p = pc.get("potion", "") if isinstance(pc, dict) else ""
    return p.split(":")[-1] if p else None

def item_total(kit, item_id):
    return sum(v.get("count", 1) for v in kit.values() if v.get("id") == item_id)

def pot_total(kit, suffix):
    return sum(v.get("count", 1) for v in kit.values()
               if v.get("id") in ("minecraft:splash_potion", "minecraft:potion")
               and potion_name(v) == suffix)

def trim_item(kit, item_id, cap):
    """Reduce total count of item_id to cap, trimming from the highest slots."""
    excess = item_total(kit, item_id) - cap
    for slot in sorted(kit, reverse=True):
        if excess <= 0:
            break
        if kit[slot].get("id") != item_id:
            continue
        c = kit[slot].get("count", 1)
        if c <= excess:
            excess -= c
            del kit[slot]
        else:
            kit[slot]["count"] = c - excess
            excess = 0

def trim_pot(kit, suffix, cap):
    excess = pot_total(kit, suffix) - cap
    for slot in sorted(kit, reverse=True):
        if excess <= 0:
            break
        v = kit[slot]
        if v.get("id") in ("minecraft:splash_potion", "minecraft:potion") and potion_name(v) == suffix:
            c = v.get("count", 1)
            if c <= excess:
                excess -= c
                del kit[slot]
            else:
                v["count"] = c - excess
                excess = 0

def trim_item_potion(kit, item_id, suffix, cap):
    """Reduce total count of item_id+potion suffix to cap (e.g. harming tipped arrows)."""
    total = sum(v.get("count", 1) for v in kit.values()
                if v.get("id") == item_id and potion_name(v) == suffix)
    excess = total - cap
    for slot in sorted(kit, reverse=True):
        if excess <= 0:
            break
        v = kit[slot]
        if v.get("id") == item_id and potion_name(v) == suffix:
            c = v.get("count", 1)
            if c <= excess:
                excess -= c
                del kit[slot]
            else:
                v["count"] = c - excess
                excess = 0

def placement_slot(kit, hotbar_first=True):
    order = list(range(0, 36)) if hotbar_first else list(range(9, 36)) + list(range(0, 9))
    for s in order:
        if s not in kit:
            return s
    for rid in REPLACEABLE:
        for s in order:
            if kit.get(s, {}).get("id") == rid:
                return s
    return 35

def ensure_stackable(kit, item_id, target, factory=None):
    """Top item_id up to target total; factory(count)->item for new stacks."""
    total = item_total(kit, item_id)
    while total < target:
        room = 64 - total % 64 if total % 64 else 64
        add = min(room, target - total)
        # top up an existing plain stack of the same id if one has room
        topped = False
        for s in sorted(kit):
            v = kit[s]
            if v.get("id") == item_id and v.get("count", 1) < 64 and "components" not in v:
                v["count"] = v.get("count", 1) + add
                topped = True
                break
        if not topped:
            slot = placement_slot(kit)
            kit[slot] = factory(add) if factory else plain(item_id, add)
        total += add

def ensure_weapon(kit, factory):
    tmpl = factory()
    if any(v.get("id") == tmpl["id"] for v in kit.values()):
        return
    slot = placement_slot(kit, hotbar_first=True)
    kit[slot] = tmpl

def set_offhand(kit, kind):
    if kind == "none":
        kit.pop(40, None)
    elif kind == "totem":
        kit[40] = plain("minecraft:totem_of_undying", 1)
    elif kind == "shield":
        kit[40] = SHIELD()
    elif kind == "beef":
        kit[40] = plain("minecraft:cooked_beef", 64)
    # else: keep source offhand

def fill_armor(kit, material):
    for slot, piece in armor_set(material).items():
        if slot not in kit:
            kit[slot] = piece

def compact(kit):
    """Repack inventory slots 0-35 contiguously (no interior holes)."""
    inv = [kit[s] for s in range(36) if s in kit]
    out = {i: v for i, v in enumerate(inv)}
    for s in range(36, 41):
        if s in kit:
            out[s] = kit[s]
    return out

def fill_smooth(kit, prof):
    """Fill every empty inventory slot from the profile fill cycle (capped)."""
    cycle = prof.get("fill_cycle") or [POT_S, POT_V, BEEF64, WATER]
    fill_caps = prof.get("fill_caps") or {
        "pot:strong_strength": 12, "pot:strong_swiftness": 12,
        "minecraft:cooked_beef": 128, "minecraft:water_bucket": 3}
    def key_of(entry):
        return f"pot:{entry[1]}" if entry[0] == "pot" else entry[1]
    def total_of(entry):
        if entry[0] == "pot":
            return pot_total(kit, entry[1])
        return item_total(kit, entry[1])
    def make(entry):
        if entry[0] == "pot":
            return pot(entry[1])
        return plain(entry[1], entry[2])
    idx = 0
    for slot in range(36):
        if slot in kit:
            continue
        for attempt in range(len(cycle)):
            entry = cycle[(idx + attempt) % len(cycle)]
            if total_of(entry) < fill_caps.get(key_of(entry), 10 ** 9):
                kit[slot] = make(entry)
                idx += attempt + 1
                break
    return kit

def rebalance(source_kit, profile_name):
    prof = PROFILES[profile_name]
    kit = {}
    for k, v in source_kit.items():
        try:
            slot = int(k)
        except Exception:
            continue
        if isinstance(v, dict) and "id" in v:
            kit[slot] = sanitize(v)
    for junk in ("minecraft:wooden_sword", "minecraft:wooden_axe", "minecraft:wooden_pickaxe",
                 "minecraft:golden_sword", "minecraft:golden_axe", "minecraft:golden_pickaxe",
                 "minecraft:wooden_shovel", "minecraft:golden_shovel"):
        trim_item(kit, junk, 0)   # junk-tier tools never belong in Apex kits
    for rid in prof.get("remove_items", []):
        trim_item(kit, rid, 0)
    caps = dict(BASE_CAPS)
    caps.update(prof.get("caps", {}))
    for item_id, cap in caps.items():
        trim_item(kit, item_id, cap)
    # totems handled after offhand (offhand totem counts toward the cap)
    set_offhand(kit, prof.get("offhand", "keep"))
    if "totem_cap" in prof:
        trim_item(kit, "minecraft:totem_of_undying", prof["totem_cap"])
    # potions: trim by caps, then exact targets
    pot_caps = dict(POT_CAPS_BASE)
    pot_caps.update(prof.get("pot_caps", {}))
    suffixes = set()
    for v in kit.values():
        n = potion_name(v)
        if n:
            suffixes.add(n)
    for suf in suffixes:
        trim_pot(kit, suf, pot_caps.get(suf, 0))
    trim_item_potion(kit, "minecraft:tipped_arrow", "strong_harming",
                     prof.get("harming_arrows", 0))
    for suf, target in prof.get("pots_exact", {}).items():
        trim_pot(kit, suf, target)
        while pot_total(kit, suf) < target:
            kit[placement_slot(kit)] = pot(suf)
    if "totem_exact" in prof:
        while item_total(kit, "minecraft:totem_of_undying") < prof["totem_exact"]:
            kit[placement_slot(kit)] = plain("minecraft:totem_of_undying", 1)
    elif prof.get("totem_min"):
        ensure_stackable(kit, "minecraft:totem_of_undying", prof["totem_min"])
    # Reserve offhand AFTER totem caps: place the offhand item last so the
    # high->low totem trim can never delete it, keeping totals exact.
    _off = prof.get("offhand", "keep")
    if _off == "totem" and "totem_cap" in prof:
        _target = prof.get("totem_exact", prof.get("totem_min", 1))
        trim_item(kit, "minecraft:totem_of_undying", max(0, _target - 1))
        set_offhand(kit, "totem")
    elif _off != "keep":
        set_offhand(kit, _off)
    # fills / ensures
    fill_armor(kit, prof.get("armor", "netherite"))
    for factory in prof.get("ensure_weapons", []):
        ensure_weapon(kit, factory)
    for item_id, target in prof.get("ensure_stacks", []):
        ensure_stackable(kit, item_id, target)
    if prof.get("ensure_beef"):
        ensure_stackable(kit, "minecraft:cooked_beef", prof["ensure_beef"])
    _ensure_gap = prof.get("ensure_gap", 0 if profile_name == "pot" else 64)
    if _ensure_gap:
        ensure_stackable(kit, "minecraft:golden_apple", _ensure_gap)
    if prof.get("ensure_pearl"):
        ensure_stackable(kit, "minecraft:ender_pearl", prof["ensure_pearl"])
    if prof.get("ensure_wind"):
        ensure_stackable(kit, "minecraft:wind_charge", prof["ensure_wind"])
    kit = compact(kit)
    kit = fill_smooth(kit, prof)
    return kit

# ---------------------------------------------------------------- hero kits
def _pot_row(kit, start, potion_name_, count):
    for i in range(count):
        kit[start + i] = pot(potion_name_)

def hero_spear_mace():
    kit = {
        0: SW_NETHERITE(), 1: AXE_NETHERITE(),
        2: MACE_DENSITY(), 3: SPEAR_NETHERITE(), 4: SHIELD(),
        5: plain("minecraft:wind_charge", 64),
        6: plain("minecraft:ender_pearl", 16),
        7: plain("minecraft:golden_apple", 64),         # one full stack
        8: plain("minecraft:cooked_beef", 64),
        25: pot("long_fire_resistance"), 26: pot("long_fire_resistance"),
        27: plain("minecraft:ender_pearl", 16),          # pearls total 32
        28: plain("minecraft:totem_of_undying", 1),      # + offhand = 2 total
        29: plain("minecraft:cobweb", 16),
        30: plain("minecraft:breeze_rod", 16),
        31: plain("minecraft:golden_carrot", 32),
        32: plain("minecraft:water_bucket", 1),
        33: pot("strong_strength"),
    }
    _pot_row(kit, 9, "strong_strength", 8)    # 9-16
    _pot_row(kit, 17, "strong_swiftness", 8)  # 17-24  (more Speed pots)
    kit.update(armor_set("netherite"))
    kit[40] = plain("minecraft:totem_of_undying", 1)
    return kit

def hero_mace():
    kit = {
        0: SW_NETHERITE(), 1: AXE_NETHERITE(),
        2: MACE_DENSITY("Gambit"), 3: MACE_BREACH("Crucible"),
        4: plain("minecraft:wind_charge", 64), 5: SHIELD(),
        6: plain("minecraft:ender_pearl", 16),
        7: plain("minecraft:golden_apple", 64),         # one full stack
        8: plain("minecraft:cooked_beef", 64),
        25: pot("long_fire_resistance"), 26: pot("long_fire_resistance"),
        27: plain("minecraft:ender_pearl", 16),
        28: plain("minecraft:totem_of_undying", 1),
        29: plain("minecraft:cobweb", 16),
        30: plain("minecraft:breeze_rod", 16),
        31: plain("minecraft:golden_carrot", 32),
        32: plain("minecraft:water_bucket", 1),
        33: pot("strong_strength"),
        34: ELYTRA(),
    }
    _pot_row(kit, 9, "strong_strength", 8)
    _pot_row(kit, 17, "strong_swiftness", 8)
    kit.update(armor_set("netherite"))
    kit[40] = plain("minecraft:totem_of_undying", 1)
    return kit

def hero_spear():
    kit = {
        0: SPEAR_NETHERITE(), 1: AXE_NETHERITE(),
        2: plain("minecraft:wind_charge", 64),
        3: plain("minecraft:ender_pearl", 16),
        4: plain("minecraft:golden_apple", 64),         # one full stack
        5: plain("minecraft:water_bucket", 1),
        6: plain("minecraft:cooked_beef", 64),
        7: plain("minecraft:cobweb", 16),
        8: plain("minecraft:breeze_rod", 16),
        23: pot("long_fire_resistance"), 24: pot("long_fire_resistance"),
        25: plain("minecraft:ender_pearl", 16),
        26: plain("minecraft:totem_of_undying", 1),
        27: plain("minecraft:golden_carrot", 32),
        28: pot("strong_strength"),
        29: ELYTRA(),
    }
    _pot_row(kit, 9, "strong_strength", 6)    # 9-14
    _pot_row(kit, 15, "strong_swiftness", 8)  # 15-22 (spear = chase-heavy)
    kit.update(armor_set("netherite"))
    kit[40] = SHIELD()
    return kit

def hero_mace_only():
    kit = {
        0: MACE_DENSITY(), 1: MACE_BREACH(), 2: AXE_NETHERITE(),
        3: plain("minecraft:wind_charge", 64),
        4: plain("minecraft:ender_pearl", 16),
        5: plain("minecraft:golden_apple", 64),         # one full stack
        6: plain("minecraft:cooked_beef", 64),
        7: plain("minecraft:water_bucket", 1),
        8: SHIELD(),
        21: pot("long_fire_resistance"), 22: pot("long_fire_resistance"),
        23: plain("minecraft:ender_pearl", 16),
        24: plain("minecraft:totem_of_undying", 1),
        25: plain("minecraft:cobweb", 16),
        26: plain("minecraft:breeze_rod", 16),
        27: plain("minecraft:golden_carrot", 32),
        28: pot("strong_strength"),
        29: ELYTRA(),
    }
    _pot_row(kit, 9, "strong_strength", 6)    # 9-14
    _pot_row(kit, 15, "strong_swiftness", 6)  # 15-20
    kit.update(armor_set("netherite"))
    kit[40] = plain("minecraft:totem_of_undying", 1)
    return kit

def build_mole():
    """Mole PvP: underground digger kit - pickaxe/axe, wool marking, cobweb traps,
    levers, torches, TNT/redstone, full 41-slot inventory, diamond tier."""
    pickaxe = ench("minecraft:diamond_pickaxe",
                   {"minecraft:efficiency": 5, "minecraft:unbreaking": 3, "minecraft:mending": 1})
    kit = {
        0: SW_DIAMOND(), 1: AXE_DIAMOND(), 2: pickaxe, 3: SHIELD(),
        4: plain("minecraft:white_wool", 64),
        5: plain("minecraft:lever", 16),
        6: plain("minecraft:golden_apple", 64),
        7: plain("minecraft:cooked_beef", 64),
        8: plain("minecraft:ender_pearl", 16),
        9: plain("minecraft:white_wool", 64),
        10: plain("minecraft:red_wool", 64),
        11: plain("minecraft:white_wool", 64),
        12: plain("minecraft:lever", 16),
        13: plain("minecraft:torch", 64),
        14: plain("minecraft:cobblestone", 64),
        15: plain("minecraft:oak_planks", 64),
        16: plain("minecraft:tnt", 32),
        17: plain("minecraft:redstone", 32),
        18: plain("minecraft:water_bucket", 1),
        19: plain("minecraft:lava_bucket", 1),
        28: plain("minecraft:ender_pearl", 16),
        29: plain("minecraft:totem_of_undying", 1),
        30: plain("minecraft:red_wool", 64),
        31: plain("minecraft:cobweb", 64),
        32: plain("minecraft:golden_carrot", 32),
        33: plain("minecraft:flint_and_steel", 1),
        34: plain("minecraft:oak_log", 32),
        35: plain("minecraft:white_wool", 64),
    }
    _pot_row(kit, 20, "strong_strength", 4)   # 20-23
    _pot_row(kit, 24, "strong_swiftness", 4)  # 24-27
    kit.update(armor_set("diamond"))
    kit[40] = plain("minecraft:totem_of_undying", 1)
    return kit

def build_tnt():
    """TNT PvP: fishing-rod pulls, TNT blasts, cobweb traps, splash strength/speed/heal
    rows, fire resistance for your own explosions. Diamond tier, shield in offhand."""
    rod = ench("minecraft:fishing_rod", {"minecraft:unbreaking": 3, "minecraft:mending": 1})
    kit = {
        0: SW_DIAMOND(), 1: rod,
        2: plain("minecraft:tnt", 64),
        3: plain("minecraft:cobweb", 64),
        4: plain("minecraft:ender_pearl", 16),
        5: plain("minecraft:golden_apple", 64),
        6: plain("minecraft:water_bucket", 1),
        7: plain("minecraft:flint_and_steel", 1),
        8: ench("minecraft:bow", {"minecraft:power": 5, "minecraft:punch": 2, "minecraft:flame": 1,
                                  "minecraft:unbreaking": 3, "minecraft:mending": 1}),
        9: plain("minecraft:tnt", 64),
        10: plain("minecraft:cobblestone", 64),
    }
    _pot_row(kit, 11, "strong_strength", 6)        # 11-16
    _pot_row(kit, 17, "strong_swiftness", 6)       # 17-22
    _pot_row(kit, 23, "strong_healing", 8)         # 23-30
    _pot_row(kit, 31, "long_fire_resistance", 2)   # 31-32
    kit[33] = plain("minecraft:tnt", 64)
    kit[34] = plain("minecraft:cooked_beef", 64)
    kit[35] = plain("minecraft:oak_planks", 64)
    kit.update(armor_set("diamond"))
    kit[40] = plain("minecraft:shield", 1)
    return kit

def build_spear_clip():
    """Spear Clip PvP (user spec): Density/WB3 + Breach/WB1 maces (the WB3 is exempted in
    the validator for this kit only), lunge spear, wind-charge launcher shulker, pot
    shulker, elytra carried in the hotbar. Slot 13 trades one wind stack for cobblestone
    (building in every kit)."""
    launcher = {}
    for i in range(4):
        launcher[i] = plain("minecraft:dispenser", 64)
    for i in range(4, 6):
        launcher[i] = plain("minecraft:redstone_block", 64)
    for i in range(6, 8):
        launcher[i] = plain("minecraft:oak_button", 64)
    for i in range(8, 12):
        launcher[i] = plain("minecraft:oak_log", 64)
    for i in range(12, 27):
        launcher[i] = plain("minecraft:wind_charge", 64)
    potbox = {}
    for i in range(8):
        potbox[i] = pot("strong_strength")
    for i in range(8, 16):
        potbox[i] = pot("strong_swiftness")
    for i in range(16, 19):
        potbox[i] = pot("long_fire_resistance")
    for i in range(19, 27):
        potbox[i] = pot("strong_healing")
    def shulker(item_id, name, contents):
        return {"id": item_id, "count": 1, "components": {
            "minecraft:container": [{"slot": s, "item": it} for s, it in sorted(contents.items())],
            "minecraft:custom_name": name}}
    nether = {"minecraft:protection": 4, "minecraft:unbreaking": 3, "minecraft:mending": 1}
    kit = {
        0: ench("minecraft:netherite_sword", {"minecraft:sharpness": 5, "minecraft:fire_aspect": 2,
            "minecraft:sweeping_edge": 3, "minecraft:unbreaking": 3, "minecraft:mending": 1}),
        1: ench("minecraft:netherite_spear", {"minecraft:sharpness": 5, "minecraft:lunge": 3,
            "minecraft:fire_aspect": 2, "minecraft:unbreaking": 3, "minecraft:mending": 1}),
        2: ench("minecraft:mace", {"minecraft:density": 5, "minecraft:wind_burst": 3,
            "minecraft:fire_aspect": 2, "minecraft:unbreaking": 3, "minecraft:mending": 1}),
        3: ench("minecraft:mace", {"minecraft:breach": 4, "minecraft:wind_burst": 1,
            "minecraft:unbreaking": 3, "minecraft:mending": 1}),
        4: plain("minecraft:wind_charge", 64),
        5: ench("minecraft:elytra", {"minecraft:unbreaking": 3, "minecraft:mending": 1}),
        6: plain("minecraft:ender_pearl", 16),
        7: plain("minecraft:golden_apple", 16),
        8: plain("minecraft:golden_carrot", 64),
        9: plain("minecraft:totem_of_undying", 1),
        10: plain("minecraft:totem_of_undying", 1),
        11: plain("minecraft:totem_of_undying", 1),
        12: plain("minecraft:wind_charge", 64),
        13: plain("minecraft:cobblestone", 64),
        14: plain("minecraft:ender_pearl", 16),
        15: plain("minecraft:cobweb", 16),
        16: {"id": "minecraft:firework_rocket", "count": 64,
             "components": {"minecraft:fireworks": {"flight_duration": 1, "explosions": []}}},
        17: plain("minecraft:water_bucket", 1),
        18: plain("minecraft:experience_bottle", 64),
        19: shulker("minecraft:shulker_box", "Wind Launcher", launcher),
        20: shulker("minecraft:red_shulker_box", "PvP Potions", potbox),
        21: ench("minecraft:bow", {"minecraft:power": 5, "minecraft:punch": 2, "minecraft:flame": 1,
                                  "minecraft:unbreaking": 3, "minecraft:mending": 1}),
        22: {"id": "minecraft:tipped_arrow", "count": 64,
             "components": {"minecraft:potion_contents": {"potion": "minecraft:slow_falling"}}},
    }
    _pot_row(kit, 23, "strong_strength", 4)    # 23-26
    _pot_row(kit, 27, "strong_swiftness", 4)   # 27-30
    _pot_row(kit, 31, "strong_healing", 4)     # 31-34
    kit[35] = plain("minecraft:cobweb", 32)
    kit[36] = ench("minecraft:netherite_boots", {**nether, "minecraft:feather_falling": 4, "minecraft:depth_strider": 3})
    kit[37] = ench("minecraft:netherite_leggings", {**nether, "minecraft:swift_sneak": 3})
    kit[38] = ench("minecraft:netherite_chestplate", dict(nether))
    kit[39] = ench("minecraft:netherite_helmet", {**nether, "minecraft:aqua_affinity": 1, "minecraft:respiration": 3})
    kit[40] = plain("minecraft:totem_of_undying", 1)
    return kit

def _armor(material, prot=4, ff=4, unb=3):
    return {
        36: ench(f"minecraft:{material}_boots", {"minecraft:protection": prot, "minecraft:feather_falling": ff, "minecraft:unbreaking": unb}),
        37: ench(f"minecraft:{material}_leggings", {"minecraft:protection": prot, "minecraft:unbreaking": unb}),
        38: ench(f"minecraft:{material}_chestplate", {"minecraft:protection": prot, "minecraft:unbreaking": unb}),
        39: ench(f"minecraft:{material}_helmet", {"minecraft:protection": prot, "minecraft:unbreaking": unb}),
    }


def build_sumo():
    """Sumo: leather armour, Knockback II stick, speed rows, food - no damage,
    ring-outs only (plugin sumo/void-death rules).""" 
    kit = {
        0: ench("minecraft:stick", {"minecraft:knockback": 2, "minecraft:unbreaking": 3}),
        1: plain("minecraft:golden_apple", 64),
        2: plain("minecraft:cooked_beef", 64),
        11: plain("minecraft:wind_charge", 32),
        12: plain("minecraft:breeze_rod", 16),
        13: plain("minecraft:cobweb", 16),
        14: plain("minecraft:golden_carrot", 32),
        15: plain("minecraft:cooked_porkchop", 64),
        16: plain("minecraft:bread", 64),
        17: plain("minecraft:baked_potato", 64),
        18: plain("minecraft:water_bucket", 1),
        19: plain("minecraft:cooked_porkchop", 64),
        20: plain("minecraft:cooked_beef", 64),
    }
    _pot_row(kit, 3, "strong_swiftness", 8)   # 3-10
    tail = [plain("minecraft:golden_carrot", 32), plain("minecraft:cooked_porkchop", 64),
            plain("minecraft:cooked_beef", 64), plain("minecraft:bread", 64),
            plain("minecraft:baked_potato", 64), plain("minecraft:water_bucket", 1),
            plain("minecraft:cobweb", 16), plain("minecraft:breeze_rod", 16),
            plain("minecraft:wind_charge", 32), plain("minecraft:cooked_porkchop", 64),
            plain("minecraft:cooked_beef", 64), plain("minecraft:golden_carrot", 32),
            plain("minecraft:cooked_porkchop", 64), plain("minecraft:baked_potato", 64),
            plain("minecraft:bread", 64)]
    for i, it in enumerate(tail):
        kit[21 + i] = it
    kit.update({36: plain("minecraft:leather_boots"), 37: plain("minecraft:leather_leggings"),
                38: plain("minecraft:leather_chestplate"), 39: plain("minecraft:leather_helmet")})
    kit[40] = plain("minecraft:golden_carrot", 32)
    return kit


def build_boxing():
    """Boxing: diamond armour, fists only (plugin boxing-hits rule), pots/food."""
    kit = {
        0: plain("minecraft:golden_apple", 64),
        1: plain("minecraft:cooked_beef", 64),
        2: plain("minecraft:ender_pearl", 16),
        21: plain("minecraft:wind_charge", 32),
        22: plain("minecraft:golden_carrot", 32),
        23: plain("minecraft:cooked_porkchop", 64),
        24: plain("minecraft:bread", 64),
        25: plain("minecraft:baked_potato", 64),
        26: plain("minecraft:water_bucket", 1),
        27: plain("minecraft:cobweb", 16),
        28: plain("minecraft:breeze_rod", 16),
        29: plain("minecraft:cooked_porkchop", 64),
        30: plain("minecraft:cooked_beef", 64),
        31: plain("minecraft:golden_carrot", 32),
        32: plain("minecraft:cooked_porkchop", 64),
        33: plain("minecraft:bread", 64),
        34: plain("minecraft:baked_potato", 64),
        35: plain("minecraft:water_bucket", 1),
    }
    _pot_row(kit, 3, "strong_strength", 6)     # 3-8
    _pot_row(kit, 9, "strong_swiftness", 6)    # 9-14
    _pot_row(kit, 15, "strong_healing", 4)     # 15-18
    _pot_row(kit, 19, "long_regeneration", 2)  # 19-20
    kit.update(armor_set("diamond"))
    kit[40] = plain("minecraft:totem_of_undying", 1)
    return kit


def build_iron():
    """Iron: full iron tier (Protection II), iron sword/axe Sharpness III."""
    kit = {
        0: ench("minecraft:iron_sword", {"minecraft:sharpness": 3, "minecraft:unbreaking": 3, "minecraft:mending": 1}),
        1: ench("minecraft:iron_axe", {"minecraft:sharpness": 3, "minecraft:efficiency": 3, "minecraft:unbreaking": 3, "minecraft:mending": 1}),
        2: SHIELD(),
        3: plain("minecraft:golden_apple", 64),
        4: plain("minecraft:cooked_beef", 64),
        11: plain("minecraft:ender_pearl", 16),
        12: plain("minecraft:golden_carrot", 32),
        13: plain("minecraft:cooked_porkchop", 64),
        14: plain("minecraft:bread", 64),
        15: plain("minecraft:baked_potato", 64),
        16: plain("minecraft:water_bucket", 1),
        17: plain("minecraft:cobweb", 16),
        18: plain("minecraft:golden_carrot", 32),
        19: plain("minecraft:cooked_beef", 64),
        20: plain("minecraft:cooked_porkchop", 64),
    }
    _pot_row(kit, 5, "strong_swiftness", 4)   # 5-8
    _pot_row(kit, 9, "strong_strength", 2)    # 9-10
    _pot_row(kit, 21, "strong_swiftness", 4)  # 21-24
    _pot_row(kit, 25, "strong_strength", 2)   # 25-26
    tail = [plain("minecraft:golden_carrot", 32), plain("minecraft:cooked_porkchop", 64),
            plain("minecraft:cooked_beef", 64), plain("minecraft:bread", 64),
            plain("minecraft:baked_potato", 64), plain("minecraft:water_bucket", 1),
            plain("minecraft:golden_carrot", 32), plain("minecraft:cooked_porkchop", 64),
            plain("minecraft:bread", 64)]
    for i, it in enumerate(tail):
        kit[27 + i] = it
    kit.update(_armor("iron", prot=2, ff=2, unb=2))
    kit[40] = plain("minecraft:totem_of_undying", 1)
    return kit


def build_debuff():
    """Debuff: diamond kit whose splash rows are Slowness/Weakness/Harming/Poison
    against the enemy, with a small Strength/Speed/Healing set for yourself."""
    kit = {
        0: SW_DIAMOND(), 1: AXE_DIAMOND(), 2: SHIELD(),
        3: plain("minecraft:golden_apple", 64),
        4: plain("minecraft:cooked_beef", 64),
        33: plain("minecraft:ender_pearl", 16),
        34: plain("minecraft:golden_carrot", 32),
        35: plain("minecraft:totem_of_undying", 1),
    }
    _pot_row(kit, 5, "strong_slowness", 6)    # 5-10
    _pot_row(kit, 11, "long_weakness", 6)     # 11-16
    _pot_row(kit, 17, "strong_harming", 4)    # 17-20
    _pot_row(kit, 21, "strong_poison", 4)     # 21-24
    _pot_row(kit, 25, "strong_swiftness", 4)  # 25-28
    _pot_row(kit, 29, "strong_strength", 2)   # 29-30
    _pot_row(kit, 31, "strong_healing", 2)    # 31-32
    kit.update(armor_set("diamond"))
    kit[40] = plain("minecraft:totem_of_undying", 1)
    return kit


def build_elytra_pot():
    """Elytra Pot: elytra + fireworks duels with a big healing-pot row (no gapples)."""
    kit = {
        0: SW_DIAMOND(),
        1: ELYTRA(),
        2: SHIELD(),
        3: plain("minecraft:cooked_beef", 64),
        4: plain("minecraft:ender_pearl", 16),
        5: plain("minecraft:firework_rocket", 32),
        6: plain("minecraft:firework_rocket", 32),
        33: plain("minecraft:golden_carrot", 32),
        34: plain("minecraft:water_bucket", 1),
        35: plain("minecraft:cobweb", 16),
    }
    _pot_row(kit, 7, "strong_healing", 16)     # 7-22
    _pot_row(kit, 23, "strong_swiftness", 6)   # 23-28
    _pot_row(kit, 29, "strong_strength", 2)    # 29-30
    _pot_row(kit, 31, "long_regeneration", 2)  # 31-32
    kit.update(armor_set("diamond"))
    kit[38] = ELYTRA()
    kit[40] = plain("minecraft:totem_of_undying", 1)
    return kit


def _load_kit(name):
    raw = json.loads((KITS_DIR / f"{name}.json").read_text())
    return {int(k): v for k, v in raw.items()}


def build_crystal_mace():
    """Crystal Mace: the DrDonutt crystal kit with a Density/Wind Burst II mace
    in hotbar slot 0 and a wind-charge stack where one obsidian stack was."""
    kit = _load_kit("crystal")
    kit[0] = MACE_DENSITY()
    for slot in sorted(kit):
        if slot < 36 and kit[slot].get("id") == "minecraft:obsidian":
            kit[slot] = plain("minecraft:wind_charge", 32)
            break
    return kit


def build_cart_mace():
    """Cart Mace: the cart kit with a Density/Wind Burst II mace in slot 0 and
    wind charges where one rail stack was."""
    kit = _load_kit("cart")
    kit[0] = MACE_DENSITY()
    for slot in sorted(kit):
        if slot < 36 and kit[slot].get("id") == "minecraft:rail":
            kit[slot] = plain("minecraft:wind_charge", 64)
            break
    for slot in sorted(kit):  # second totem (offhand already holds one)
        if slot < 36 and kit[slot].get("id") in ("minecraft:water_bucket", "minecraft:golden_carrot"):
            kit[slot] = plain("minecraft:totem_of_undying", 1)
            break
    return kit


def build_chaos():
    """Chaos: a bit of everything - sword, mace, spear, axe, bow, crystals,
    anchors, carts, full pot rows and a stack of totems."""
    kit = {
        0: SW_NETHERITE(), 1: MACE_DENSITY(), 2: SPEAR_NETHERITE(), 3: AXE_NETHERITE(),
        4: BOW_ITEM(), 5: SHIELD(),
        6: plain("minecraft:arrow", 64),
        7: plain("minecraft:golden_apple", 64),
        8: plain("minecraft:cooked_beef", 64),
        9: plain("minecraft:end_crystal", 64),
        10: plain("minecraft:obsidian", 64),
        11: plain("minecraft:respawn_anchor", 32),
        12: plain("minecraft:tnt_minecart", 16),
        13: plain("minecraft:wind_charge", 64),
        14: plain("minecraft:ender_pearl", 32),
        15: plain("minecraft:firework_rocket", 32),
    }
    _pot_row(kit, 16, "strong_strength", 6)   # 16-21
    _pot_row(kit, 22, "strong_swiftness", 6)  # 22-27
    _pot_row(kit, 28, "strong_healing", 4)    # 28-31
    for i in range(4):                        # 32-35: four totems (+ offhand = 5)
        kit[32 + i] = plain("minecraft:totem_of_undying", 1)
    kit.update(armor_set("netherite"))
    kit[40] = plain("minecraft:totem_of_undying", 1)
    return kit


HERO_BUILDERS = {
    "spear-mace": hero_spear_mace,
    "mace": hero_mace,
    "spear": hero_spear,
    "mace-only": hero_mace_only,
    "mole": build_mole,
    "sumo": build_sumo,
    "boxing": build_boxing,
    "iron": build_iron,
    "debuff": build_debuff,
    "elytra-pot": build_elytra_pot,
    "crystal-mace": build_crystal_mace,
    "cart-mace": build_cart_mace,
    "chaos": build_chaos,
    "tnt": build_tnt,
    "spear-clip": build_spear_clip,
}

# ---------------------------------------------------------------- summary
def summarize(kit):
    tot = Counter()
    pots = Counter()
    for v in kit.values():
        tot[v.get("id")] += v.get("count", 1)
        n = potion_name(v)
        if n:
            pots[n] += v.get("count", 1)
    def g(i):
        return tot.get(f"minecraft:{i}", 0)
    return {
        "egap": g("enchanted_golden_apple"), "gap": g("golden_apple"),
        "totem": g("totem_of_undying"), "pearl": g("ender_pearl"),
        "wind": g("wind_charge"), "beef": g("cooked_beef"),
        "carrot": g("golden_carrot"), "crystal": g("end_crystal"),
        "anchor": g("respawn_anchor"), "obsidian": g("obsidian"),
        "mace": g("mace"), "spear": g("netherite_spear") + g("diamond_spear"),
        "pots": dict(sorted(pots.items())),
        "armor": kit.get(39, {}).get("id", "none").split(":")[-1],
        "offhand": kit.get(40, {}).get("id", "none").split(":")[-1],
        "slots": len(kit),
    }

BUILD_BLOCKS = {"cobblestone", "cobbled_deepslate", "deepslate_tiles", "deepslate_bricks", "obsidian",
                "sandstone", "netherrack", "dirt", "stone", "bricks", "end_stone", "blackstone"}
FOOD_ITEMS = {"cooked_beef", "golden_carrot", "cooked_porkchop", "bread", "baked_potato", "carrot", "beef", "porkchop"}
FILLER_ORDER = ["cooked_beef", "cooked_porkchop", "bread", "baked_potato", "golden_carrot", "carrot", "beef", "porkchop"]
EXPENDABLE_ORDER = ["arrow", "snowball", "egg"]

def _mid(it):
    return it.get("id", "").removeprefix("minecraft:") if isinstance(it, dict) else ""

def ensure_build_blocks(kit):
    """Every kit carries at least one stack of real building blocks (the plugin enables build for all kits).
    Prefers swapping a surplus food stack; never drops total food below the validator's 16 floor."""
    blocks = sum(it.get("count", 1) for it in kit.values() if _mid(it) in BUILD_BLOCKS)
    if blocks >= 64:
        return
    food = sum(it.get("count", 1) for it in kit.values() if _mid(it) in FOOD_ITEMS)
    # Main-inventory slots first: cobblestone belongs in hand reach, not the offhand/armour range.
    slots = sorted(kit, key=lambda s: int(s))
    slots = [s for s in slots if int(s) < 36] + [s for s in slots if int(s) >= 36]
    for want in FILLER_ORDER:
        for slot in slots:
            it = kit[slot]
            if _mid(it) == want and food - it.get("count", 1) >= 16:
                kit[slot] = {"id": "minecraft:cobblestone", "count": 64}
                return
    for want in EXPENDABLE_ORDER:
        for slot in slots:
            if _mid(kit[slot]) == want:
                kit[slot] = {"id": "minecraft:cobblestone", "count": 64}
                return
    # Last resort (pot/wemmbu: the only food stack must stay untouched): the back-most expendable
    # main-inventory slot becomes cobblestone instead (one pot / one water bucket / some rockets).
    for want in ("water_bucket", "firework_rocket", "splash_potion"):
        main = [s for s in slots if int(s) < 36 and _mid(kit[s]) == want]
        if main:
            kit[max(main)] = {"id": "minecraft:cobblestone", "count": 64}
            return
        rest = [s for s in slots if _mid(kit[s]) == want]
        if rest:
            kit[rest[0]] = {"id": "minecraft:cobblestone", "count": 64}
            return
    raise SystemExit(f"kit has no building blocks and no safe stack to swap (slots={len(kit)})")

def write_json(path, kit):
    ordered = {str(k): kit[k] for k in sorted(kit)}
    path.write_text(json.dumps(ordered, indent=2, ensure_ascii=False) + "\n")

def main():
    if not ZIP_PATH.exists():
        print(f"ERROR: kits zip not found at {ZIP_PATH}", file=sys.stderr)
        print("Download KIts.zip from Google Drive to google_drive/KIts.zip first.", file=sys.stderr)
        return 1
    z = zipfile.ZipFile(ZIP_PATH)
    KITS_DIR.mkdir(parents=True, exist_ok=True)
    summaries = {}
    for mode_id, display, source, profile, map_id, players, status in MODES:
        if mode_id in HERO_BUILDERS:
            kit = fill_smooth(compact(HERO_BUILDERS[mode_id]()), PROFILES[profile])
        else:
            try:
                raw = json.loads(z.read(source))
            except KeyError:
                print(f"WARNING: source kit missing in zip: {source} ({mode_id})", file=sys.stderr)
                raw = {}
            kit = rebalance(raw, profile)
        if mode_id in BLAST_KITS:
            blast_boots_legs(kit)
        ensure_build_blocks(kit)
        ensure_cobweb_stack(kit)
        write_json(KITS_DIR / f"{mode_id}.json", kit)
        summaries[mode_id] = summarize(kit)
        s = summaries[mode_id]
        print(f"{mode_id:14s} src={source:36s} slots={s['slots']:2d} egap={s['egap']} "
              f"gap={s['gap']:3d} totem={s['totem']} pearl={s['pearl']:2d} wind={s['wind']:2d} "
              f"mace={s['mace']} spear={s['spear']} pots={s['pots']}")
    # standalone hero files (same content as the gamemode kits)
    for hero_name, gid in [("hero-spear", "spear"), ("hero-mace", "mace"),
                           ("hero-spear-mace", "spear-mace")]:
        data = (KITS_DIR / f"{gid}.json").read_text()
        (KITS_DIR / f"{hero_name}.json").write_text(data)
    # kits.yml human-readable index
    lines = ["# ApexPvP v2 kit index - generated by tools/rebalance_kits.py",
             "# Slot counts below are totals across the whole inventory (incl. offhand).",
             "kits:"]
    for mode_id, display, source, profile, map_id, players, status in MODES:
        s = summaries[mode_id]
        lines.append(f"  {mode_id}:")
        lines.append(f"    display: \"{display}\"")
        lines.append(f"    file: kits/{mode_id}.json")
        lines.append(f"    source_kit: \"{source}\"")
        lines.append(f"    profile: {profile}")
        lines.append(f"    status: {status}")
        lines.append(f"    players: \"{players}\"")
        lines.append("    totals:")
        for key in ["egap", "gap", "totem", "pearl", "wind", "beef", "carrot",
                    "crystal", "anchor", "obsidian", "mace", "spear"]:
            lines.append(f"      {key}: {s[key]}")
        lines.append(f"    armor: {s['armor']}")
        lines.append(f"    offhand: {s['offhand']}")
        lines.append("    potions:")
        if s["pots"]:
            for k, v in s["pots"].items():
                lines.append(f"      {k}: {v}")
        else:
            lines.append("      {}")
    (ROOT / "kits.yml").write_text("\n".join(lines) + "\n")
    print(f"\nWrote {len(MODES)} gamemode kits + 3 hero kits to {KITS_DIR}")
    return 0

if __name__ == "__main__":
    raise SystemExit(main())
