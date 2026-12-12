# SpokeIsHere vs ClownPierce War — Java 26.2

An original, dedicated 512×512 land-war replacement for the earlier simulator layout.
The old played save is **never overwritten automatically**. Import the new save or
back up your old world before manually replacing it. Requires Java 25 / Minecraft
Java 26.2; scenarios require separately installed Fabric API and VexBot for 26.2.
No mod JARs are bundled. Do not use Carpet or HeroBot.

## Install

1. Extract `Spoke_vs_Clown_War/` into `.minecraft/saves/` (level.dat directly inside).
2. Extract `vexbot_kits/*.json` into the **instance/server root** `vexbot_kits/`, not the
   world's datapacks folder. Restart VexBot/server so its kit cache loads them.
3. Open the world. The enclosed protected lobby is at **0.5 180 0.5**.
4. Click the signs, press their floor buttons, or stand on their **gold pads**. Chat menus are clickable. Imported
   kit names preserve archive spelling, including `clownpeirce` and `SpokeIsHeret`.

**Kit selection replaces inventory, armor, offhand AND ender chest.** Back up your
inventory first. The importer clears empty source slots too; this is not additive loot.
Selecting a Spoke/Clown-side kit also sets that side's shared next-match hero loadout.
Support bots use actual `NullSpokeArmy` / `lawsoliderHQ_*` kits, never synthetic gear.
All 161 imported war/support/utility kits are accessible through paginated chat menus.

## Controls / direct commands

- `/function unstable_war:ui/home` — personal clickable menu.
- `/trigger uw_menu set 1` Spoke; `2` Clown; `3` kit catalogue; `4` war mode menu.
- `uw_menu` 5 deploy, 6 battlefield center, 7 spectate, 8 reset, 9 return lobby.
- `uw_menu` 10 duel, 11 5v5, 12 ten waves of 5v5, 13 stop.
- `/function unstable_war:war/start_duel`, `war/start_skirmish`, `war/start_waves`.
- `/function unstable_war:war/stop` — stops scheduled spawns and removes simulator bots.
- `/function unstable_war:reset_map` — restores arena **Y−64..159**, leaving lobby intact.
- `/function unstable_war:tp/to_lobby`
- `/function unstable_war:tp/to_spoke_side`
- `/function unstable_war:tp/to_clown_side`
- `/function unstable_war:tp/to_arena_center`
- `/function unstable_war:tp/spectate_war`

Player commands require a player executor. From console, use
`execute as YOUR_PLAYER run function unstable_war:tp/to_lobby` (replace YOUR_PLAYER).
Trigger commands are non-OP after initialization; destructive war controls are intentionally
available to everyone **in this dedicated simulator save**. Not intended for public survival.
Physical return pads are at −144/92/−64, 144/82/64 and 0/70/10 (feet coordinates).

Teleport requests are dimension-explicit, center X/Z on .5, await loaded chunks, repair
landing pads and clear headroom. Slow Falling + Resistance give a short safe-landing
window instead of trying the invalid `data modify entity <player> Motion` command.
Cooldown is 60 ticks. Pending/combat/menu tags/scores are cleared on arrival. First join
and respawn return humans to the lobby; fake players are explicitly excluded.
Spectate changes mode; deploy returns spectators to Survival. Landing-pad chunk tickets
are intentionally retained so pads remain safe; arena reset may remove coincident tickets.

## Actual map

West/north: Spoke's dark-prismarine/deepslate/obsidian ridge, four towers, perches and
stepped launch ramps. East/south: Clown's crimson/blackstone siege bastion, thick walls,
wide breach gate, staging courtyard and cover. The land between has broken ruins,
obsidian cover, irregular craters, water/trident trenches, cobweb lanes, accessible mace
drop towers and three advance routes. Each side has safe deployment and return pads.
Lobby has reinforced floor/roof, enclosed glass walls, signs, debounced buttons and matching gold trigger pads.

## Real kit importer — no guessed stats

```sh
python -m pip install -r requirements.txt
python build_war.py --kits /path/to/KIts.zip --output .
# Back up a played save before using --overwrite.
python validate_war.py --output .
```

Standalone import:
`python import_kits_from_zip.py KIts.zip --output imported --datapack unstable_war_26_2`

The supplied archive has 666 kit JSON files and 43 `.icon.json` files. We inspect all
kit root schemas, import the 161 matching Spoke/Clown/Law/army/Null/bandit/mafia/PvP/
echest/cart definitions, and log every imported name. Numeric slots **0..8 hotbar,
9..35 inventory, 36 boots, 37 leggings, 38 chest, 39 helmet, 40 offhand**; `ender`
is slots 0..26. `vexbot:nbt` is decoded and compared to the JSON view, preserving native
NBT byte/int-array/custom-data types. Missing source slots clear their destination.
Nested shulkers, charged projectiles, custom names, potion effects, trims, enchantments,
existing item damage, books and ender-chest contents are retained, not "upgraded".
Unknown root/item fields fail that kit and abort world generation. Icons are ignored.

`Reports/import-report.json` includes source/archive SHA256, schema, missing priority kits,
rejections and warning locations. `Reports/kit-catalogue.json` maps names to function IDs.
All listed priority kits were found in the supplied archive. Native definitions are
prefixed `war_` to avoid replacing users' existing VexBot kits. Datapack equipment functions
are generated from the SAME parsed item data and work on humans and VexBot fake players.

**Custom mod powers are NOT recreated.** Preserved custom_data flags, orbital-themed
items and special totems require their original mods to do more than their vanilla item.
Three command-block-bearing source items are preserved and flagged; the importer and
runtime tests never place, activate or execute commands embedded in those items. Only
place command-block items if you trust the source. Written book content is inert data.

## VexBot API and match lifecycle

Auto `/vexbot settings advancedspawn true`. Uses native VexBot `spawn`, `settings`, `team`,
`targets addteam`, `kill`, plus vanilla exact-slot equipment commands. This VexBot 3.x
reference has **`givekit`**, not the requested nonexistent `kit` or `ai` aliases; we do
not manufacture unsupported commands. Native kit JSON is provided for manual VexBot
use as well. Teams `spoke_team` and `clown_team` target one another. Simulated actors
are named UW_Spoke/UW_Clown and UW_S01..04/UW_C01..04. Only those bots are killed.
Vanilla player tags separately track survivors (VexBot teams aren't vanilla teams).
AI begins after kits are applied and team membership is assigned. Warmup prevents early
round completion. Waves respawn both factions after a side is eliminated, max 10 rounds;
this isn't a deterministic recreation of the real creators' combat skill.

Human viewers are ignored by team targeting by default, so spectators/players aren't
instantly attacked by the bot army; heroes fight bot factions. You may join the combat
manually, but don't expect a custom player-targeting AI implementation in a datapack.

Reset clears scheduled equips/spawns, leftover simulator bots and battle-volume drops,
crystals, TNT and projectiles. It intentionally affects all combat entities of those types
within this dedicated arena, not outside it or above it. Every reset function is scheduled
one tick apart, ≤48 commands and ≤8,192 positions per batch, each fill ≤4,096 positions.
All terrain AND air is restored. Expect multiple minutes at normal 20 TPS; no claim of
zero lag on weak hardware. Never interrupt/reset the server midway through a rebuild.

## Verification

See `VERIFICATION.md` and the shipped reports. Static checks are not an in-game test.
A successful real-server report verifies compilation, actual kit item application, native
VexBot kit loading, both teams, all teleport entrypoints, selectors and full arena reset.
It does not verify every external mod power, AI tactic or graphical appearance in-client.

### Re-running CI with a supplied archive

The CI fixture is encrypted rather than publishing the supplied archive as plaintext in
Git. Its ephemeral decryption key is not stored in this repository. For a future run,
re-encrypt your local `KIts.zip` to `test-fixtures/kits.enc` with `openssl enc
-aes-256-cbc -salt -pbkdf2 -pass file:YOUR_LOCAL_KEY_FILE`, commit that ciphertext, and
dispatch the war workflow on your branch with the corresponding `fixture_key`. The
runner masks the key before use. Local generation needs only the original ZIP, no key.

For a command block use `execute as @p run function unstable_war:tp/to_lobby` (or another
TP function); console/command-block executors are not players, so bare `@s` is rejected
instead of teleporting an arbitrary nearest player.
