# ApexPvP 2.8.1

Competitive PvP practice for **Paper 1.21.11** (Java 21): 50 kits in 5 categories, ranked and casual queues, duels,
parties, LT5–HT1 tiers with Elo, scored arenas, health indicators, Fast Crystal, a kit editor and native Paper Dialog
menus. Every kit can build — blocks are included and arenas regenerate after every round. Hits refresh health displays instantly, the border uses vanilla world-border damage (no push-back), three massive 224x224 solid-terrain maps (40+ layers to bedrock) and a redstone trap arena (TNT plate, piston crushers with warning lamps, lava-pit tiles, lever drawbridge, secret bunker) are bundled, and players can pick a preferred map with `/map` (also in the queue menus) for queues, duels and practice. Axe shield breaks are guaranteed and instant (no vanilla dice roll), and practice bots react every tick so stun slams land with zero perceived delay. It uses MiniMessage throughout, with no NMS and no reflection. Storage is SQLite or MySQL/MariaDB through HikariCP on a
background executor.

## 1. Install

1. Build it with `./gradlew build` (inside `apexpvp/`) or download `ApexPvP-2.8.1.jar` from the release.
   The jar is `apexpvp/build/libs/ApexPvP-2.8.1.jar`.
2. Put the jar in your server's `plugins/` folder. **Paper 1.21.11 or newer is required.** PlaceholderAPI is optional.
3. Start the server once. The plugin creates `plugins/ApexPvP/`, which contains:
   - `config.yml`: storage, lobby, arenas, match, fast crystal, health indicators, rank, queue and schematics settings
   - `messages.yml`: every message, in MiniMessage
   - `kits.yml`: the 50 kits
   - `arena-quality.yml`: weights for the arena score
   - `schematic-sources.yml`: online schematic catalogues
   - `data.db`: the SQLite database
4. On first start, ApexPvP creates the void world `apexpvp_arenas`. It then builds procedural fallback arenas for every
   arena tag that a kit needs and no arena provides yet (FLAT, SUMO, MACE, MACE_SKY, UHC, SMP, CRYSTAL, MOLE). That means
   every kit can be played right away.

## 2. Lobby spawn

Stand where players should spawn and run:

```
/apexpvp setlobby
```

Players there are in Adventure mode and get the lobby hotbar:

| Slot | Item | Action |
|------|------|--------|
| 0 | Compass | Ranked queue |
| 1 | Iron sword | Casual queue |
| 2 | Spyglass | Spectate |
| 4 | Book | Kit editor |
| 6 | Name tag | Party |
| 7 | Your head | Profile |
| 8 | Comparator | Settings |

To make a launch pad, place a light weighted pressure plate on a slime block. You can change both blocks and the power
under `lobby.launch-pads`. Use `/apexpvp build` to turn build mode on or off for yourself; it removes the lobby items so
you can edit the lobby.

## 3. Arenas: search, score and paste for each tag

Each kit asks for one or more arena tags (see `arena-tags` in `kits.yml`):

| Tag | Used by |
|-----|---------|
| FLAT | sword, axe, boxing, iron, rod, spear, flatcrystal, creeper, nethpot, diapot, debuff, chaos |
| SUMO | sumo |
| MACE | mace, spearmace, macepot |
| MACE_SKY | elytramace, windkb |
| UHC | uhc, axeuhc |
| SMP | smp, diasmp, smpcrystal |
| CRYSTAL | crystal, anchor, cart, crystalcart, crystalmace, cartmace, spearcrystal, smpcrystal, chaos |
| MOLE | mole |

### Search

```
/apexpvp schem search crystal --tag CRYSTAL
/apexpvp schem browse                       (dialog: name, score "88/100 — A+", tags, paste button)
```

The search always includes the 8 built-in procedural arenas (`builtin:FLAT` … `builtin:MOLE`). To add your own
catalogue, host an `index.json` (format in `catalog/example-index.json`) on an allowed HTTPS host. Then enable it in
`schematic-sources.yml`.

### Get a schematic onto the server

- **From a URL or a catalogue id:** `/apexpvp schem fetch <https-url-or-id> <name>`.
  Only HTTPS hosts listed in `schematics.allowed-hosts` are accepted. Private and internal addresses are blocked on every
  redirect (SSRF protection). Downloads are limited by size and timeout, retried, and checked against the SHA-256 the
  catalogue lists.
- **From a file:** drop `.schem` (Sponge v2/v3), `.schematic` (legacy MCEdit) or `.litematic` into
  `plugins/ApexPvP/schematics/incoming/`. Then run `/apexpvp schem import <file>`.

### Score

```
/apexpvp schem score <name>
```

The score is out of 100, with 25 points each for:

- **Symmetry:** neither spawn is favoured.
- **Footprint and line of sight:** size, aspect ratio and the right amount of cover.
- **Palette:** variety without clutter.
- **Performance:** block entities, entities, redstone, total blocks and liquids.

The thresholds live in `arena-quality.yml`. The reasons for any lost points are listed.

### Paste

```
/apexpvp schem paste <name> <arenaName> <TAG> [TAG…] [--force]
```

Example: `/apexpvp schem paste my_crystal crystal1 CRYSTAL FLAT`.

- Arenas that score below `schematics.min-quality-score` (70) are refused unless you add `--force`.
- Arenas are pasted on a 256-block grid in `apexpvp_arenas`, sliced across ticks (`paste.blocks-per-tick`).
- Spawns are found automatically. You can adjust them with `/apexpvp arena tp <name>` and
  `/apexpvp arena setspawn <name> <1|2>`.

Other arena commands: `arena list`, `arena info <name>`, `arena repaste <name>`, `arena delete <name>` and
`arena fallback [TAG] [copies]`.

Arenas are reset after every round, one block at a time from the snapshot taken before each block first changed
(`reset.blocks-per-tick: 500`). Arena chunks stay loaded while a match runs.

## 4. Fast Crystal and health indicators

`config.yml`:

```yaml
fast-crystal:
  enabled: true                 # server-wide switch
  player-toggleable: true       # players may use /fastcrystal or /settings
  min-break-ticks: 0            # crystal age before it can be hit (0 = instant)
  instant-obsidian-place: true
  clear-phantom-crystals: true

health-indicators:
  enabled: true
  format: '<red>❤ <white><hp>'  # shown under names in matches, e.g. ❤ 14.5
```

Each player can change these settings for themselves with `/settings`. They can also use `/fastcrystal` and `/hi`
(`/healthindicators`). The server defaults for every personal setting are under `defaults:`. They cover:

- action-bar HP and combo
- damage numbers
- tablist HP
- lobby visibility (ALL / PARTY_ONLY / NONE)
- armor trim (Settings → Armor Trims: material + pattern stamped on your kit armor before every game)
- sidebar
- duel requests, party invites and private messages
- sounds and kill effects
- the auto-rematch prompt
- the matchmaking ping limit: 50–300 ms, or 0 for unlimited

## 5. SQLite to MySQL/MariaDB

SQLite is the default and needs no setup. To switch, set this in `config.yml`:

```yaml
storage:
  type: MYSQL        # or MARIADB
  mysql:
    host: db.example.com
    port: 3306
    database: apexpvp
    username: apex
    password: 'secret'
    use-ssl: false
    pool-size: 6
```

Create the empty database first. The tables (`apex_players`, `apex_ratings`, `apex_matches`, `kit_layouts`) are created
automatically. Restart the server; storage is not hot-swapped by `/apexpvp reload`. Existing SQLite data is not copied over.
If you need it, export the four tables from `data.db` with any SQLite tool and import them; the column names are
identical.

## 6. Kits

There are 50 kits (the v2 gamemodes, plus the Ranked SMP and Unstable FFA kits):

- **CLASSIC:** sword, axe, bow, crossbow, shield, iron, sumo, boxing, combo, archer
- **AERIAL:** mace, mace-only, spear, spear-mace, elytra-mace, elytra-pot, wemmbu, flame, prison-break
- **EXPLOSIVE:** crystal, anchor, cart, cart-mace, tnt
- **POTION_SMP:** pot, debuff, nethop, uhc, uhc-shieldless, gapple, hcf, smp, diasmp, moneysmp, lifesteal, forest, mole, custom_smp, ranked_smp
- **HYBRID:** crystal-mace, ocean, law-hq, law-raid, null-army, commander, parrot-army, mafia, chaos, spear-clip, unstable

Mace and crystal kits are always forced to maxed netherite: Protection IV, Unbreaking III and Mending. Explosive kits
get Blast Protection IV leggings. Mace, crystal, cart and hybrid kits get Feather Falling IV boots.

There is no natural regeneration in uhc. Mole has a `build` + `block-explosions` rule set you can change. Spear kits fall back
to a trident if the spear item is missing.

To change a kit in game, run `/apexpvp kit admin <id>` and edit the kit's slots (storage, armour, offhand)
freely in the window — swap items in/out, change enchantments, anything — then hit **Save** to store it as the
server-wide override for everyone. (Or lay out your own inventory and run `/apexpvp kit save <id>`.) To undo it, run
`/apexpvp kit reset <id>`.

Custom SMP is the flagship Minemen-style mode: no crystals — KB I sword, a Density V mace on a 15-second cooldown
(`mace-cooldown-ticks` in the kit rules), TNT minecarts on a stack of rails, and stocked shulker restocks on natural
terrain arenas. To regenerate `kits.yml`, the bundled arena templates and `BundledMaps.java` from the v2
content tree, run `python3 scripts/gen_v2_content.py`.

Players arrange their own hotbar with `/kiteditor`. The editor has Save, Reset and 3 presets. The layout is checked
against the kit's real items, saved to the `kit_layouts` table and applied every round.

## 7. Ranks

- **Tiers:** LT5 (0–899), HT5 900, LT4 1000, HT4 1100, LT3 1200, HT3 1300, LT2 1400, HT2 1500, LT1 1650, HT1 1800+.
- **Placement:** 5 placement matches at K=64. After that, K=32 for tiers 3–5 and K=24 for tiers 1–2.
- **Promotion shield:** a promotion gives a 3-loss shield that holds the new tier's floor.
- **Decay:** tier 2 and above lose `rank.decay.per-day` Elo per day after 14 idle days.
- **Matchmaking:** starts within ±100 Elo and widens by 50 every 5 s, up to ±600. Each player's ping limit is respected.
- **Rating changes:** Elo changes once per match, whether it is BO1, BO3 or BO5.

## 8. Commands

| Command | Aliases |
|---------|---------|
| `/duel <player> [kit] [bo1\|bo3\|bo5] [arena]` | |
| `/accept [player]` | |
| `/decline [player]` | |
| `/party` | `/p` |
| `/spectate [player]` | `/spec` |
| `/leave` | |
| `/hub` | `/lobby` |
| `/profile [player]` | `/stats`, `/tier` |
| `/leaderboard [kit]` | `/lb`, `/top` |
| `/kiteditor [kit]` | `/editkit` |
| `/queue [ranked\|casual\|leave] [kit]` | |
| `/ping [player]` | |
| `/rematch` | |
| `/inv [player]` | |
| `/settings` | |
| `/fastcrystal` | |
| `/healthindicators` | `/hi` |
| `/practice [lunge\|slam\|spar] [kit] [easy\|normal\|hard]` | `/train` — solo bot drills: spear lunges, stun slams, free spar |

Admin commands require `apexpvp.admin`:

- `/apexpvp reload | setlobby | build | info | jobs`
- `/apexpvp kit list | admin | save | reset | give`
- `/apexpvp we pos1|pos2 [x y z] · set <block> · replace <from> <to> · copy · cut · paste · info · clear` — built-in mini WorldEdit for building arenas (selections capped at 150,000 blocks; paste uses the ticked paster)
- `/apexpvp arena …`
- `/apexpvp schem …`
- `/apexpvp match list | end <id>`

PlaceholderAPI placeholders start with `%apexpvp_`.

## 9. Verification

CI (`.github/workflows/apexpvp.yml`) does the following:

- Compiles the plugin.
- Runs the unit tests: Elo and tiers, quality scorer (every fallback arena ≥ 70), player settings, kits.yml, plugin.yml,
  tag suggester, packed coordinates, the downloader's SSRF and host checks, and the catalogue parser.
- Starts a real Paper 1.21.11 server with two protocol bots. The bots play a casual duel and a ranked queue match, run
  every player command and reload the plugin. The run then checks the SQLite rows.
