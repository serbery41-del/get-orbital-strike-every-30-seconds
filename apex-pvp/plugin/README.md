# ApexPvP plugin (Paper 1.21.11)

The v2 content as a real plugin: **32 gamemode kits**, the **bordered-map
datapack**, and **player custom kits** — one jar, no manual file copying.

## Install

1. Drop `ApexPvP-plugin-paper-1.21.11.jar` into `plugins/`.
2. Restart once. On first enable the plugin extracts:
   - editable kit copies → `plugins/ApexPvP/kits/*.json` (edit these to tweak
     a gamemode kit; they're re-read on every use)
   - the maps datapack → `<world>/datapacks/ApexPvP/` (loads on restart).
3. Run `/apexpvp list` to see all gamemodes.

The plain-file zip (`ApexPvP-Release-v2.zip`, same release) still exists for
servers that prefer raw datapack/kit files with no plugin.

## Commands

| Command | What it does |
|---|---|
| `/apexpvp kit <gamemode> [player]` | Load a gamemode kit (perm `apexpvp.kit`) |
| `/apexpvp map <gamemode\|map> [player]` | Build that bordered arena at the target's feet (datapack function), then teleport them to spawn A (perm `apexpvp.map`, op) |
| `/apexpvp list` | All 32 gamemodes + maps + totem caps |
| `/apexpvp reload` | Re-read bundled gamemode data (perm `apexpvp.reload`, op) |
| `/apexkit create <name> [base]` | Copy a gamemode kit into your custom library + load it as the editor |
| `/apexkit edit <name>` | Load a saved custom kit back into your inventory |
| `/apexkit save <name>` | Validate current inventory against the base caps, report any fixes, store it |
| `/apexkit load <name>` | Equip a saved custom kit |
| `/apexkit list` | Your kits, bases, slot counts |
| `/apexkit rename <old> <new>` · `/apexkit delete <name>` | Manage your library |
| `/apexkit share <name> <player>` | Send a copy to another player |
| `/apexkit reset <name>` | Restore the untouched base gamemode layout |

Aliases: `/apex` for `/apexpvp`, `/akit` for `/apexkit`. Full tab completion.

## Custom-kit rules (enforced on save)

From the base gamemode (`gamemodes.yml` rules): **no enchanted golden
apples**, totem cap (Crystal/Anchor 15, heroes 2, Pot/UHC 0…), golden apples
≤ one stack, ender pearls / wind charges caps, splash potions ≤ 12 per type,
drinkable potions auto-converted to splash, vanilla enchant levels only (no
curses), maces get/clamp **Wind Burst I or II**, **armor locked** to the base
kit. Anything fixed is listed in chat; the cleaned kit is then saved,
compacted to full-41 style (no holes). Limit: 10 per player
(`max-custom-kits-per-player`), stored in
`plugins/ApexPvP/custom-kits/<uuid>/`.

## Kit JSON loader notes

Loads the exact slot format of `kits/*.json`: enchantments, splash/drinkable
and tipped-arrow potion types, loaded-crossbow projectiles, shulker-box
contents (Anchor's spare mace, Cart's TNT minecarts…), custom names/lore.
Cosmetic-only components (armor trims, firework data…) are dropped.

## Building

```bash
mvn -f apex-pvp/plugin/pom.xml package   # Java 21, needs repo.papermc.io
```

The pom bundles `../kits`, `../maps/structures`, `../datapack`,
`../gamemodes.yml` and `../maps/maps.yml` at package time, so the jar always
matches the generated v2 content. Releases: push a tag `apexpvp-v*` and CI
(`.github/workflows/apex-release.yml`) builds the jar + zip and publishes
the GitHub Release with both attached.

## Permissions

`apexpvp.use` / `apexpvp.kit` / `apexkit.use` default **true**;
`apexpvp.map` / `apexpvp.reload` default **op**.
