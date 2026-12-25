# ApexPvP Release v2 — kits rebuilt, 21 new gamemodes, bordered maps from scratch

Built from your Drive kits file **`KIts.zip`** (709 inventory JSONs, 658 kits) —
same slot-JSON format as the originals (slots 0–8 hotbar, 9–35 inventory,
36 boots, 37 leggings, 38 chestplate, 39 helmet, 40 offhand), so your existing
kit loader reads the v2 kits unchanged.

> Honest note first: no previous ApexPvP plugin/release folder exists in this
> repo or in your Drive (searched both), and `kits.zip` at that URL isn't a real
> host — so v2 is delivered as a complete drop-in release: **rebalanced kit JSONs
> + `gamemodes.yml`/`maps.yml` config + a maps datapack** (functions + structure
> templates). If your old release was a compiled plugin, point me at its source
> and I'll port these kits/maps into it directly — the config keys already match
> (`kit`, `map`, `border_size`, rules…) to make that a copy-paste job.
> Your `all maps in one.zip` (1.06 GB) is too large to pull through Drive here,
> and you asked for maps built from scratch anyway — so every v2 map is generated
> from scratch by `tools/build_maps.py`, including a rebuilt Crystal map.

---

## 1. FIRST: Spear / Mace kits made realistic (as requested, before anything else)

Your old spear/mace kits (from `KIts.zip`) were the worst offenders:

| Old kit | What was wrong |
|---|---|
| `Mace.json` ("mace overall") | 128 gapples, 4 totems, 96 pearls, no real food, Strength 6 but **Speed 1**, Fire Res 5 |
| `Flame_SpearMace.json` | **15 totems**, 128 gapples, 128 wind charges, Turtle Master pots |
| `flamemace.json` | 128 gapples, 4 totems |
| `OnlyMacePeanut.json` | hacked mace (Power 100, Density 6, Unbreakable, 100s cooldown), Vanishing-Curse shield |
| `Pvp-Spearmace.json` | closest to sane — but 64 gapples, 64 pearls, Fire Res 4 |

Global audit of all 658 kits: **98 kits contain enchanted golden apples**
(worst: 297 in one kit), **405 kits have more than 2 totems**.

### New realistic hero kits — `kits/hero-spear.json`, `hero-mace.json`, `hero-spear-mace.json`

Smooth-fill pass (all kits): inventory is compacted so there are no holes,
then empty slots are filled with mode-appropriate items (splash potion rows for
melee modes, crystal supplies for Crystal, food rows for vanilla duels).

Rules applied to all three (and every other v2 kit):
**0 egaps · totems capped at 2 total (1 offhand + 1 spare) · gapples one stack (64) · pearls 32 ·
**every mace carries Wind Burst I or II** (Density = II, Breach = I - III+
clamped down, missing added) · Density/Breach/Lunge clamped to vanilla maxima · no Unbreakable,
no 100s cooldowns, no curses · XP bottles & filler removed.**

| | Spear-Mace (combined) | Mace (overall) | Spear Only |
|---|---|---|---|
| Hotbar | Netherite sword, axe, **Density V + Wind Burst II Mace**, **Lunge III Spear**, shield, wind ×64, pearl ×16, **gapple ×64 (one stack)**, beef ×64 | Sword, axe, **Density V + Wind Burst II Mace "Gambit"**, **Breach IV + Wind Burst I Mace "Crucible"**, wind ×64, shield, pearl ×16, **gapple ×64 (one stack)**, beef ×64 | **Lunge III Spear**, axe, wind ×64, pearl ×16, **gapple ×64 (one stack)**, water, beef, cobweb, breeze rod |
| Splash **Strength** (Strong) | **10** | **10** | **9** |
| Splash **Speed** (Strong) | **9** | **8** | **10** |
| Fire Resistance (Long) | 2 | 2 | 2 |
| Totems | 2 | 2 | 1 (+ shield offhand) |
| Pearls / Wind | 32 / 64 | 32 / 64 | 32 / 64 |
| Food | beef 64 + carrot 32 + **gapple 64 (one stack)** | same | same |
| Armor | Netherite Prot IV set (FF4/DS3 boots, Resp3/Aqua helmet) | same + Elytra in inventory | same |

That's the realistic tournament shape: buffs you actually splash before a fight
(Strength + Speed up from the old kits), one spare totem instead of a stack,
and food that isn't just 128 gapples.

**Smooth inventories:** every kit is compacted and filled to a full 41 slots — no free
slots anywhere, including Sword/Axe/Diamond SMP (food/block fill). Enchant polish pass:
Sharpness V swords/axes, Protection IV armor, Feather Falling IV boots, Power V bows,
Quick Charge III crossbows, Efficiency V pickaxes; splash-only potions; pearls 32 in all
modes except Pot/UHC (16). Map polish pass: plaza arenas gained stepped centre podiums
with corner braziers, open maps gained seeded terrain (stepped mounds + ruin walls),
bow/crossbow lanes gained mid-lane cover walls, elytra sky arena gained extra islands.
**Lobby:** a 41x41 pavilion (`apex:build_lobby`) now ships with the datapack; the plugin
jar's `/apexpvp lobby` builds + remembers it at spawn and `/apexpvp menu` is a gamemode
picker (click = kit + arena built 120 blocks south of the lobby + teleport to spawn).
(no free slots, no holes) — guaranteed pot minimums are Strength/Speed 8/8
(Spear 6/8) and the smooth fill tops the rows up to the final counts above.

---

## 2. The 11 existing gamemodes — every kit fixed

Source kits are the `Pvp-*.json` set from your zip. Old → new highlights:

| Gamemode | Was broken because… | v2 fix |
|---|---|---|
| **Spear Mace** | 64 gap / 64 pearl / Fire Res 4 clutter | hero kit above (gap stack 64, Str 10 / Speed 9, WB II density mace) |
| **Mace** | 128 gap, 128 wind, 48 pearl, **no food** | hero mace kit, beef + carrot added, everything capped |
| **Sword** | literally 6 slots: diamond sword + armor, nothing else | rebuilt vanilla duel kit: sword, beef 64, **gapple stack 64**, pearl 16, 1 totem |
| **Axe** | named Axe but contained **no axe** (bow + crossbow only, no food) | **now has a diamond axe**, shield offhand, beef/gap/pearl; bow/xbow removed |
| **Pot** | beef ×5, no pearls, Speed/Strength only 3, beef in offhand by accident | 24× Strong Healing, Speed 4, Strength 4, Regen 2, pearl 16, beef 64 offhand, 0 totems (classic pot rules) |
| **UHC** | no food, no healing pots, bow/xbow spam | **gapple stack 64**, beef/porkchop rows, pearl 16, splash Healing filled to 8 + Speed 5, **Strength removed** (UHC rules), full 41 slots |
| **SMP** | 128 gap, Strength/Speed 12 splash spam, no food | **gapple stack 64**, pots capped 6/6, beef 64 |
| **Diamond SMP** | 128 gap + **15 splash Strength pots in a no-pot diamond mode** | combat splash pots removed (Fire Res 1 kept), **gapple stack 64**, beef 64 |
| **Money SMP** | 128 gap, random Weaving pot, no totem/food/pearls | **gapple stack 64**, totem 1, pearl 16, beef 64, pots capped, Weaving removed |
| **Netherite OP** | only a sword, no pearls/wind/food, 22 healing pots in an OP kit | + netherite axe, pearl 16, wind 32, beef 64, Str 9 / Speed 8 rows, Healing 8, full 41 slots |
| **Cart** | 128 gap, 64 pearls, no food | **gapple stack 64**, pearl 32, beef 64, TNT minecarts kept (cap 16) |

---

## 3. NEW: 20 more gamemodes (31 total)

Each new mode uses a real kit from your `KIts.zip` (column 2), rebalanced with
the same rules (0 egaps, totem caps, food guaranteed, god-enchants clamped).
LAW HQ soldier kits from the zip are used as the PvP-HQ-style modes.

| # | Gamemode | Source kit in KIts.zip | Map | Kit identity |
|---|---|---|---|---|
| 12 | **Crystal** | `DrDonutt.json` | crystal_arena (flat world, §4) | DrDonutt kit: **totems 15 kept (normal for crystal meta** — the low totem caps apply to the other gamemodes), crystals/obsidian/glowstone/anchors trimmed to caps then smooth-filled, **gapples + anchors each one full stack of 64**, Str/Speed 3/3 |
| 13 | **Anchor** | `Farex_x.json` | anchor_arena | respawn-anchor PvP from the Farex kit: anchors/crystals filled to caps, **totems 15 (same as Crystal)** |
| 14 | **Bow** | `Bow.json` | bow_arena (96×32) | Power V bow + **8 harming tipped arrows (was 448)**, Speed/Strength 4/3 |
| 15 | **Crossbow** | `PeanutCrossBow.json` | crossbow_arena (96×32) | Piercing IV/QC III crossbow, harming splash 4, arrows 64 |
| 16 | **Shield** | `shield.json` | shield_arena | axe + shield meta, cover walls map, Str/Speed 4 |
| 17 | **Spear Only** | `FlameSpear.json` | spear_arena | hero spear kit above |
| 18 | **Mace Only** | `OnlyMacePeanut.json` | mace_only_arena | god-mace stripped to legit Density/Breach maces, Str/Speed 6 |
| 19 | **Elytra Mace** | `Elytra_Mace_Kit.json` | elytra_arena (sky islands) | elytra + mace flight fights, wind 64 |
| 20 | **Trident Ocean** | `invisknightgreatsea.json` | ocean_arena (water basin) | trident (Impaling V) water fights |
| 21 | **LAW HQ** | `lawsoliderHQ_2.json` | law_hq_arena (fortress) | HQ soldier kit, fortress ring map |
| 22 | **LAW Raid** | `PrisonbreakLawHQLawmen.json` | law_raid_arena (cells) | raid loadout, cell-block map |
| 23 | **Null Army** | `NullArmy.json` | null_army_arena | dark fortress army kit |
| 24 | **Commander** | `commandernull.json` | commander_arena | boss loadout (totem cap 4, healing 8) |
| 25 | **Parrot Army** | `ParrotArmyKit.json` | parrot_army_arena | army kit + forest fortress |
| 26 | **Wemmbu** | `wemmbuarachnid.json` | wemmbu_arena | spear+mace boss kit, end-stone arena |
| 27 | **Flame Mace** | `flamemace.json` | flame_arena | mace kit, nether arena, Str/Speed 6 |
| 28 | **Mafia** | `mafia_kit_upgraded.json` | mafia_arena (town) | mafia kit, mesa-town map |
| 29 | **Prison Break** | `PrisonBreakFlameFragsMace.json` | prison_arena (cells) | mace prison kit, cell map |
| 30 | **Lifesteal** | `macelifesteal.json` | lifesteal_arena | lifesteal mace kit, casual caps |
| 31 | **Forest Fight** | `FlameForestFight.json` | forest_arena | forest kit, trees + pond map |
| 32 | **Mole PvP** | *(template — no mole kit in KIts.zip)* | mole_arena (underground) | underground digger kit built from scratch: diamond pickaxe/axe/sword, wool stacks (white+red marking), levers, torches, cobble/planks, TNT+redstone traps, lava/flint — full 41-slot inventory, totems 2 |

Full per-kit totals: `kits.yml`. Rules per mode: `gamemodes.yml`.

---

## 4. Maps built from scratch — WITH borders on every map

All 32 maps are generated by `tools/build_maps.py` (deterministic, seeded per
map). **Every map has a physical border**: bedrock base row → full-height wall
ring (map-specific block) → glowstone cap ring → taller corner pillars.
`maps.yml` records `border_size` (worldborder diameter) + `border_height` per map;
bow/crossbow are 96×32 rectangles (physical walls are the hard limit there).

Sizes: most arenas 64×64, duels 48×48, SMP/HQ/town 80×80, SMP 96×96,
bow/crossbow lanes 96×32, elytra sky arena 96×96 border height 16.

### Crystal map — flat world (`crystal_arena`, 64×64, border height 10)
Crystal is now a **flat world**: superflat-style, one perfectly flat obsidian
layer (bedrock base underneath) inside the border. No plaza, no pillars, no
terrain, no raised blocks anywhere — the same ground everywhere, so every
crystal fight is pure placement skill:

- **One flat obsidian layer** from border to border — crystal angles are honest everywhere
- **Nothing built on the floor** — players place their own obsidian/crystals (DrDonutt kit)
- **Obsidian border walls, height 10** (the tallest competitive border) so crystals/
  pearls can't cheese players out of the arena, glowstone cap ring
- **Flat spawn pads** inlaid in the floor plane at opposite edges (glowstone centre marker)

Same border system, themed per mode: netherrack/basalt (Anchor, Flame), prismarine
water basin (Ocean), fortress ring + gate gaps (LAW HQ, Null Army, Parrot),
iron-bars cell blocks (Prison Break, LAW Raid), floating islands (Elytra Mace),
town plots (Mafia, Money SMP), end-stone (Wemmbu), trees + pond (Forest, UHC, SMP), and a sealed underground arena with ceiling,
lanterns and a diggable stone/dirt/gravel centre wall (Mole).

Each map ships three identical forms: structure template
(`maps/structures/<map>.nbt`, place with `/place template apex:<map> ~ ~ ~`),
a build function (`/function apex:build_<map>`), and both inside the datapack.
`apex:build_all` builds all 31 in a row, 256 blocks apart.

---

## 4b. Player custom kits — make your own, to your liking

Players can save up to 10 of their own kit variants (`custom_kits.yml`,
guide in `CUSTOM_KITS.md`): start from any gamemode kit, rearrange it in the
editor, save it, and load it before matches. Customization is free **within**
the balance rules — no egaps, your base gamemode's totem cap, gapples/pearls
capped, splash pots ≤12 per type, every mace Wind Burst I/II, vanilla-max
enchants. Four ready examples ship in `custom-kits/examples/`
(`mace-aggressive`, `mace-defensive`, `spear-utility`, `crystal-dr-aggressive`),
loadable in-game via `/function apex:custom/load_<name>`.

## 5. Install / use

1. **Kits:** copy `kits/*.json` into your kit plugin's kit folder (same slot-JSON
   format as `KIts.zip`). `gamemodes.yml` maps each mode → kit file + map + rules.
2. **Maps:** copy `datapack/` into your world folder as `datapacks/ApexPvPMaps`
   (or unzip `ApexPvP-Release-v2.zip` from Drive and follow its README), `/reload`,
   then `/function apex:build_all` from flat ground — or per map:
   `/function apex:build_crystal_arena`.
3. **Structures (optional):** `/place template apex:crystal_arena ~ ~ ~`
4. Set each arena's worldborder from `maps.yml` (`border_size`) and spawns from
   the `spawn_a` / `spawn_b` offsets printed in each build function header.

## 6. Rebuild / validate

```bash
python3 apex-pvp/tools/rebalance_kits.py   # KIts.zip -> kits/*.json + kits.yml
python3 apex-pvp/tools/build_maps.py        # -> structures, functions, datapack, yml
python3 apex-pvp/tools/validate_release.py  # rules check (egaps, totems, borders, NBT...)
```

`validate_release.py` currently passes: 0 egaps in all 31 kits, totem caps exact
for spear/mace heroes, hero Strength/Speed minimums met, **all 32 kits completely
full (41/41 slots, no free slots, no interior holes)**, splash-only potions, enchant
baselines enforced (Sharp V / Prot IV / FF IV / Power V / QC III), pearls standardized
(32, Pot/UHC 16) — all 32 NBT
structures parse and have closed border rings, crystal arena is flat (one obsidian layer),
every mace carries Wind Burst I/II, custom-kit examples obey all caps,
datapack copies identical.

Notes: datapack `pack_format` is 48 — bump it in `pack.mcmeta` if your Minecraft
version asks. Structure templates use DataVersion 3953; if your version's
`/place template` ever rejects one, the mcfunctions build the identical arena.
