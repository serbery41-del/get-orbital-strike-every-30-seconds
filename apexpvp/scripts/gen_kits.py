#!/usr/bin/env python3
"""Generates src/main/resources/kits.yml (31 kits). Edit here, then run: python3 scripts/gen_kits.py"""
import os

SWORD_N = "netherite_sword sharpness:5 unbreaking:3 mending:1"
SWORD_D = "diamond_sword sharpness:5 unbreaking:3 mending:1"
AXE_N = "netherite_axe sharpness:5 efficiency:5 unbreaking:3 mending:1"
AXE_D = "diamond_axe sharpness:5 efficiency:5 unbreaking:3 mending:1"
PICK = "netherite_pickaxe efficiency:5 unbreaking:3 mending:1"
MACE_D = "mace density:5 wind_burst:3 unbreaking:3 mending:1"
MACE_B = "mace breach:4 wind_burst:3 unbreaking:3 mending:1"
HEAL = "splash_potion potion:strong_healing"
TOTEM = "totem_of_undying"


def spear():
    # Spears exist from 1.21.11; the parser falls back to a trident and drops enchants it doesn't know.
    return "netherite_spear|trident lunge:3 unbreaking:3 mending:1"


KITS = []


def kit(id, name, cat, icon, tags, desc, items, offhand=None, gear=None, rules=None, effects=None, ranked=True):
    KITS.append(dict(id=id, name=name, cat=cat, icon=icon, tags=tags, desc=desc, items=items, offhand=offhand,
                     gear=gear, rules=rules or {}, effects=effects or [], ranked=ranked))


def fill(items, start, end, line):
    """Fill free slots start..end (inclusive) with `line`."""
    used = {int(s.split()[0]) for s in items if s.split()[0].isdigit()}
    for s in range(start, end + 1):
        if s not in used:
            items.append(f"{s} {line}")
    return items


NETH = dict(material="NETHERITE", protection=4, unbreaking=3, mending=True)
DIA = dict(material="DIAMOND", protection=4, unbreaking=3, mending=True)
DIA3 = dict(material="DIAMOND", protection=3, unbreaking=3, mending=True)
IRON = dict(material="IRON", protection=0, unbreaking=3, mending=False)
BUILD = {"build": True, "block-explosions": True, "max-build-height": 30}

# ------------------------------------------------------------------ CLASSIC
kit("sword", "<aqua>Sword", "CLASSIC", "DIAMOND_SWORD", ["FLAT"], "Pure sword fighting in diamond armour.",
    [f"0 {SWORD_D}"], gear=DIA3)
kit("axe", "<gray>Axe", "CLASSIC", "DIAMOND_AXE", ["FLAT"], "Axe and shield: disable shields, then punish.",
    [f"0 {AXE_D}", f"1 {SWORD_D}", "2 crossbow quick_charge:3 unbreaking:3", "3 bow power:5 unbreaking:3", "9 arrow x64"],
    offhand="shield unbreaking:3", gear=DIA3)
kit("boxing", "<white>Boxing", "CLASSIC", "WHITE_WOOL", ["FLAT"], "First to 100 hits wins. No damage.",
    [f"0 {SWORD_D} name:<white>Gloves"], rules={"boxing-hits": 100, "no-damage": True, "fall-damage": False},
    effects=["speed:1:infinite"])
kit("sumo", "<yellow>Sumo", "CLASSIC", "SLIME_BALL", ["SUMO"], "Knock your opponent off the platform.",
    [], rules={"sumo": True, "fall-damage": False, "no-damage": True})
kit("iron", "<gray>Iron", "CLASSIC", "IRON_CHESTPLATE", ["FLAT"], "Iron gear, bow and golden apples.",
    ["0 iron_sword sharpness:5 unbreaking:3", "1 bow power:3 unbreaking:3", "2 golden_apple x64", "9 arrow x64"], gear=IRON)
kit("rod", "<gold>Rod", "CLASSIC", "FISHING_ROD", ["FLAT"], "Rod combos: hook, hit, repeat.",
    [f"0 {SWORD_D}", "1 fishing_rod unbreaking:3", "2 bow power:3", "3 golden_apple x64", "9 arrow x64"], gear=DIA3)

# ------------------------------------------------------------------ AERIAL
MACE_BASE = [f"0 {SWORD_N}", f"1 {MACE_D}", f"2 {MACE_B}", "3 wind_charge x64", "4 ender_pearl x16",
             "5 golden_apple x64", "6 enchanted_golden_apple x64", "9 wind_charge x64", "10 wind_charge x64"]
kit("mace", "<dark_aqua>Mace", "AERIAL", "MACE", ["MACE"], "Density smashes and Breach finishers.",
    fill(list(MACE_BASE), 27, 35, TOTEM), offhand=TOTEM, gear=NETH)
kit("spearmace", "<aqua>Spear Mace", "AERIAL", "MACE", ["MACE"], "Lunge in with the spear, finish with the mace.",
    fill(list(MACE_BASE) + [f"7 {spear()}"], 27, 35, TOTEM), offhand=TOTEM, gear=NETH)
kit("elytramace", "<light_purple>Elytra Mace", "AERIAL", "ELYTRA", ["MACE_SKY"], "Swap to elytra, rocket up, dive with the mace.",
    fill(list(MACE_BASE) + ["7 elytra unbreaking:3 mending:1", "8 firework_rocket x64", "11 firework_rocket x64"], 27, 35, TOTEM),
    offhand=TOTEM, gear=NETH)
kit("macepot", "<red>Mace Pot", "AERIAL", "SPLASH_POTION", ["MACE"], "Mace with healing splash potions.",
    fill(list(MACE_BASE) + ["7 splash_potion potion:strong_strength", "8 splash_potion potion:strong_swiftness"], 11, 35, HEAL),
    offhand=TOTEM, gear=NETH)
kit("spear", "<aqua>Spear", "AERIAL", "TRIDENT", ["FLAT"], "Spear duels with lunges. Falls back to tridents on older data.",
    [f"0 {spear()}", f"1 {SWORD_N}", "2 golden_apple x64", "3 ender_pearl x16", f"4 {spear()}"], offhand="shield unbreaking:3", gear=NETH)
kit("windkb", "<white>Wind KB", "AERIAL", "WIND_CHARGE", ["MACE_SKY"], "Wind charges and knockback over the void.",
    ["0 stick knockback:3 name:<white>Knockback_Stick", "1 wind_charge x64", "2 wind_charge x64", "3 ender_pearl x16", "4 golden_apple x64"],
    gear=DIA3, rules={"void-death": True, "fall-damage": False})

# ------------------------------------------------------------------ EXPLOSIVE
CRYSTAL_BASE = [f"0 {SWORD_N}", "1 end_crystal x64", "2 obsidian x64", "3 respawn_anchor x64", "4 glowstone x64",
                "5 golden_apple x64", "6 ender_pearl x16", f"7 {PICK}", "8 experience_bottle x64",
                "9 end_crystal x64", "10 obsidian x64", "11 obsidian x64", "12 end_crystal x64", "13 glowstone x64",
                "14 respawn_anchor x64", "15 experience_bottle x64", "16 cobweb x64", "17 ender_pearl x16"]
kit("crystal", "<light_purple>Crystal", "EXPLOSIVE", "END_CRYSTAL", ["CRYSTAL"], "Crystal PvP with anchors and pearls.",
    fill(list(CRYSTAL_BASE), 27, 35, TOTEM), offhand=TOTEM, gear=NETH, rules=BUILD)
kit("flatcrystal", "<light_purple>Flat Crystal", "EXPLOSIVE", "OBSIDIAN", ["FLAT"], "Crystal PvP on open flat ground.",
    fill(list(CRYSTAL_BASE), 27, 35, TOTEM), offhand=TOTEM, gear=NETH, rules=BUILD)
kit("anchor", "<gold>Anchor", "EXPLOSIVE", "RESPAWN_ANCHOR", ["CRYSTAL"], "Respawn anchors only.",
    fill([f"0 {SWORD_N}", "1 respawn_anchor x64", "2 glowstone x64", "3 obsidian x64", "4 golden_apple x64", "5 ender_pearl x16",
          f"6 {PICK}", "7 experience_bottle x64", "9 respawn_anchor x64", "10 glowstone x64", "11 respawn_anchor x64", "12 glowstone x64"],
         27, 35, TOTEM), offhand=TOTEM, gear=NETH, rules=BUILD)
CART = ["1 rail x64", "2 bow power:5 flame:1 unbreaking:3", "3 flint_and_steel unbreaking:3", "9 arrow x64", "10 rail x64"]
kit("cart", "<red>Cart", "EXPLOSIVE", "TNT_MINECART", ["CRYSTAL"], "TNT minecarts on rails, lit by flame arrows.",
    fill(fill([f"0 {SWORD_N}"] + CART + ["4 golden_apple x64", "5 ender_pearl x16", f"6 {PICK}", "7 obsidian x64"], 18, 26, "tnt_minecart"),
         27, 35, TOTEM), offhand=TOTEM, gear=NETH, rules=BUILD)
kit("crystalcart", "<light_purple>Crystal Cart", "EXPLOSIVE", "TNT_MINECART", ["CRYSTAL"], "Crystals and TNT carts together.",
    fill(fill(list(CRYSTAL_BASE[:9]) + ["9 rail x64", "10 bow power:5 flame:1", "11 arrow x64", "12 end_crystal x64", "13 obsidian x64"],
              18, 26, "tnt_minecart"), 27, 35, TOTEM), offhand=TOTEM, gear=NETH, rules=BUILD)
kit("creeper", "<green>Creeper", "EXPLOSIVE", "CREEPER_HEAD", ["FLAT"], "TNT and creeper eggs.",
    fill([f"0 {SWORD_N}", "1 tnt x64", "2 flint_and_steel unbreaking:3", "3 creeper_spawn_egg x64", "4 golden_apple x64",
          "5 ender_pearl x16", "6 cobblestone x64", "9 tnt x64", "10 tnt x64"], 27, 35, TOTEM), offhand=TOTEM, gear=NETH, rules=BUILD)

# ------------------------------------------------------------------ POTION & SMP
UHC = [f"0 {SWORD_D}", f"1 {AXE_D}", "2 bow power:3 unbreaking:3", "3 golden_apple x64", "4 lava_bucket", "5 water_bucket",
       "6 cobweb x64", "7 cobblestone x64", "8 oak_planks x64", "9 arrow x64", "10 lava_bucket", "11 water_bucket",
       "12 crossbow piercing:1", "13 golden_carrot x64", f"14 {PICK}"]
kit("uhc", "<gold>UHC", "POTION_SMP", "GOLDEN_APPLE", ["UHC"], "No natural regeneration. Golden apples heal.",
    UHC, offhand="shield unbreaking:3", gear=DIA3, rules={"build": True, "natural-regen": False, "max-build-height": 24})
POT = ["2 ender_pearl x16", "3 golden_apple x64", "4 splash_potion potion:strong_swiftness", "5 splash_potion potion:strong_strength",
       "6 cooked_beef x64", "7 ender_pearl x16", "8 splash_potion potion:long_fire_resistance"]
kit("nethpot", "<dark_red>Neth Pot", "POTION_SMP", "NETHERITE_HELMET", ["FLAT"], "Netherite potion PvP.",
    fill([f"0 {SWORD_N}", "1 totem_of_undying"] + POT, 9, 35, HEAL), offhand=TOTEM, gear=NETH)
kit("diapot", "<aqua>Dia Pot", "POTION_SMP", "DIAMOND_HELMET", ["FLAT"], "Diamond potion PvP.",
    fill([f"0 {SWORD_D}", "1 totem_of_undying"] + POT, 9, 35, HEAL), offhand=TOTEM, gear=DIA)
SMP = ["2 shield unbreaking:3", "3 golden_apple x64", "4 ender_pearl x16", "5 splash_potion potion:strong_strength",
       "6 splash_potion potion:strong_swiftness", "7 experience_bottle x64", "8 cobweb x64", "9 cobblestone x64", "10 water_bucket",
       "11 splash_potion potion:long_fire_resistance", "12 experience_bottle x64"]
kit("smp", "<green>SMP", "POTION_SMP", "TOTEM_OF_UNDYING", ["SMP"], "Netherite SMP fighting with totems.",
    fill(fill([f"0 {SWORD_N}", f"1 {AXE_N}"] + SMP, 18, 26, HEAL), 27, 35, TOTEM), offhand=TOTEM, gear=NETH,
    rules={"build": True, "max-build-height": 24})
kit("diasmp", "<aqua>Dia SMP", "POTION_SMP", "DIAMOND_CHESTPLATE", ["SMP"], "Diamond SMP fighting with totems.",
    fill(fill([f"0 {SWORD_D}", f"1 {AXE_D}"] + SMP, 18, 26, HEAL), 27, 35, TOTEM), offhand=TOTEM, gear=DIA,
    rules={"build": True, "max-build-height": 24})
kit("debuff", "<dark_green>Debuff", "POTION_SMP", "SPIDER_EYE", ["FLAT"], "Healing pots plus poison, slowness and weakness.",
    fill([f"0 {SWORD_D}", "1 ender_pearl x16", "2 splash_potion potion:strong_poison", "3 splash_potion potion:strong_slowness",
          "4 splash_potion potion:weakness", "5 splash_potion potion:strong_swiftness", "6 cooked_beef x64",
          "7 splash_potion potion:strong_poison", "8 splash_potion potion:long_slowness", "9 splash_potion potion:long_weakness"],
         10, 35, HEAL), gear=DIA)
kit("mole", "<#8b5a2b>Mole", "POTION_SMP", "DIAMOND_SHOVEL", ["MOLE"], "Dig, tunnel and ambush underground. Natural regen is optional per server.",
    [f"0 {SWORD_D}", "1 diamond_pickaxe efficiency:5 unbreaking:3", "2 diamond_shovel efficiency:5 unbreaking:3",
     "3 golden_apple x64", "4 cobblestone x64", "5 ender_pearl x16", "6 water_bucket", "7 dirt x64", "8 torch x64", "9 cooked_beef x64"],
    gear=DIA3, rules={"build": True, "natural-regen": True, "max-build-height": 8})

# ------------------------------------------------------------------ HYBRID
kit("crystalmace", "<gradient:#d65cff:#3fd0d4>Crystal Mace", "HYBRID", "MACE", ["CRYSTAL"], "Crystal PvP plus a mace.",
    fill(list(CRYSTAL_BASE[:9]) + [f"9 {MACE_D}", f"10 {MACE_B}", "11 wind_charge x64", "12 end_crystal x64", "13 obsidian x64",
                                   "14 respawn_anchor x64", "15 glowstone x64"], 27, 35, TOTEM), offhand=TOTEM, gear=NETH, rules=BUILD)
kit("cartmace", "<gradient:#ff5555:#3fd0d4>Cart Mace", "HYBRID", "TNT_MINECART", ["CRYSTAL"], "TNT carts and a mace.",
    fill(fill([f"0 {SWORD_N}"] + CART + ["4 golden_apple x64", "5 ender_pearl x16", f"6 {MACE_D}", "7 wind_charge x64", f"8 {PICK}",
                                         f"11 {MACE_B}", "12 obsidian x64"], 18, 26, "tnt_minecart"), 27, 35, TOTEM),
    offhand=TOTEM, gear=NETH, rules=BUILD)
kit("spearcrystal", "<gradient:#55ffff:#d65cff>Spear Crystal", "HYBRID", "END_CRYSTAL", ["CRYSTAL"], "Crystals with a spear for reach.",
    fill(list(CRYSTAL_BASE[:9]) + [f"9 {spear()}", "10 end_crystal x64", "11 obsidian x64", "12 respawn_anchor x64", "13 glowstone x64"],
         27, 35, TOTEM), offhand=TOTEM, gear=NETH, rules=BUILD)
kit("axeuhc", "<gold>Axe UHC", "HYBRID", "GOLDEN_AXE", ["UHC"], "UHC with an axe and shield. No natural regeneration.",
    UHC, offhand="shield unbreaking:3", gear=DIA, rules={"build": True, "natural-regen": False, "max-build-height": 24})
kit("smpcrystal", "<gradient:#55ff55:#d65cff>SMP Crystal", "HYBRID", "RESPAWN_ANCHOR", ["SMP", "CRYSTAL"], "SMP kit plus crystals and anchors.",
    fill(fill([f"0 {SWORD_N}", f"1 {AXE_N}", "2 end_crystal x64", "3 obsidian x64", "4 golden_apple x64", "5 ender_pearl x16",
               "6 respawn_anchor x64", "7 glowstone x64", "8 experience_bottle x64", "9 end_crystal x64", "10 obsidian x64",
               f"11 {PICK}", "12 splash_potion potion:strong_strength", "13 splash_potion potion:strong_swiftness"], 18, 26, HEAL),
         27, 35, TOTEM), offhand=TOTEM, gear=NETH, rules=BUILD)
kit("chaos", "<gradient:#ff4d4d:#ffd24d:#4dff88:#4dc3ff>Chaos", "HYBRID", "NETHER_STAR", ["CRYSTAL", "FLAT"], "Everything at once: mace, spear, crystals, carts and pots.",
    fill([f"0 {SWORD_N}", f"1 {MACE_D}", "2 end_crystal x64", "3 obsidian x64", "4 golden_apple x64", "5 ender_pearl x16",
          f"6 {spear()}", "7 wind_charge x64", "8 respawn_anchor x64", "9 glowstone x64", "10 tnt_minecart", "11 rail x64",
          "12 bow power:5 flame:1", "13 arrow x64", f"14 {PICK}", f"15 {MACE_B}", "16 splash_potion potion:strong_strength",
          "17 experience_bottle x64", f"18 {HEAL}", f"19 {HEAL}", f"20 {HEAL}", f"21 {HEAL}"], 27, 35, TOTEM),
    offhand=TOTEM, gear=NETH, rules=BUILD)


def q(s):
    return "'" + s.replace("'", "''") + "'"


def main():
    assert len(KITS) == 31, len(KITS)
    ids = [k["id"] for k in KITS]
    assert len(set(ids)) == 31
    out = ["# ApexPvP kits (generated by scripts/gen_kits.py — 31 kits in 5 categories).",
           "# items: '<slot 0-35|helmet|chestplate|leggings|boots|offhand> <material>[|fallback] [xAMOUNT] [enchant:level] [potion:type] [name:Text] [unbreakable]'",
           "# gear: armour material/enchants. Mace and crystal kits are always forced to maxed netherite (spec section 6).",
           "# rules: build, natural-regen, hunger, fall-damage, boxing-hits, sumo, void-death, fast-crystal, max-build-height,",
           "#        block-explosions, no-damage, pearl-cooldown-ticks (-1 = vanilla).",
           "# Admins can replace any kit in game with /apexpvp kit save <id> (stored in kit-overrides.yml).",
           "kits:"]
    for k in KITS:
        out.append(f"  {k['id']}:")
        out.append(f"    name: {q(k['name'])}")
        out.append(f"    description: {q(k['desc'])}")
        out.append(f"    category: {k['cat']}")
        out.append(f"    icon: {k['icon']}")
        out.append(f"    ranked: {'true' if k['ranked'] else 'false'}")
        out.append(f"    arena-tags: [{', '.join(k['tags'])}]")
        if k["gear"]:
            g = dict(k["gear"])
            mats = " ".join(it.split()[1] for it in k["items"]) + " " + (k["offhand"] or "")
            mace, crystal, cart, anchor = "mace" in mats.split(), "end_crystal" in mats, "tnt_minecart" in mats, "respawn_anchor" in mats
            if mace or crystal:  # mirrors GearFactory.enforce so the file says exactly what players get
                g.update(material="NETHERITE", protection=4, unbreaking=3, mending=True)
            explosive = k["cat"] == "EXPLOSIVE" or crystal or cart or anchor
            feather = mace or crystal or cart or k["cat"] == "HYBRID"
            out.append("    gear:")
            out.append(f"      material: {g['material']}")
            out.append(f"      protection: {g['protection']}")
            out.append(f"      unbreaking: {g['unbreaking']}")
            out.append(f"      mending: {'true' if g['mending'] else 'false'}")
            if explosive:
                out.append("      blast-leggings: true")
            if feather:
                out.append("      feather-falling: 4")
        if k["rules"]:
            out.append("    rules:")
            for rk, rv in k["rules"].items():
                out.append(f"      {rk}: {str(rv).lower() if isinstance(rv, bool) else rv}")
        if k["effects"]:
            out.append("    effects: [" + ", ".join(q(e) for e in k["effects"]) + "]")
        items = sorted(k["items"], key=lambda s: int(s.split()[0]))
        slots = [int(s.split()[0]) for s in items]
        assert len(slots) == len(set(slots)), (k["id"], slots)
        assert all(0 <= s <= 35 for s in slots), k["id"]
        if items:
            out.append("    items:")
            for it in items:
                out.append(f"      - {q(it)}")
        else:
            out.append("    items: []")
        if k["offhand"]:
            out.append(f"    offhand: {q(k['offhand'])}")
    path = os.path.join(os.path.dirname(__file__), "..", "src", "main", "resources", "kits.yml")
    with open(path, "w", encoding="utf-8") as f:
        f.write("\n".join(out) + "\n")
    print("wrote", os.path.normpath(path), len(KITS), "kits")


if __name__ == "__main__":
    main()
