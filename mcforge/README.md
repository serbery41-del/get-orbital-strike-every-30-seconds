# mcforge

Deterministic, pure-Python generation of realistic, playable Minecraft builds,
exported to **multi-region `.litematic`** (Litematica) and **Sponge `.schem`**
files for **Minecraft Java 1.21.11**. No game client, no Blender, no 3D
engines, no network after install — just seeded voxel math you can script.

Think of it as a tiny *build-script compiler*: you describe a structure once
(preset + seed + material family + pass options), and mcforge compiles it to
schematics whose directional blockstates (wall/fence/stair connections, log
axes, chains, lantern hanging) are actually correct.

**Scripts are `.mcforge`, always.** Every build script/project in this repo
is a `.mcforge` file you compile with the `mcforge` CLI (or MCP) — you never
write or run `.py` build scripts. (The mcforge *engine* is Python code;
that's the tool itself. The scripts you author are `.mcforge`.)

## Install

```bash
pip install -e .            # from the mcforge/ directory
# or, with the dev extras (pytest):
pip install -e '.[dev]'
```

Requires Python ≥ 3.11. Dependencies: `numpy`, `pillow`, `nbtlib`, `litemapy`.

## Quick start

```bash
# Build a preset (exports .litematic + .schem + preview PNG + validation JSON)
python -m mcforge.cli build --preset unstable_watchtower --seed 42 --out out/

# …or compile a .mcforge build script
python -m mcforge.cli build examples/unstable_watchtower.mcforge --out out/
python -m mcforge.cli build --script examples/unstable_watchtower.mcforge --seed 7 --out out/

# Preview / validate without rebuilding exports
python -m mcforge.cli preview --preset unstable_watchtower --seed 42 --out preview.png
python -m mcforge.cli preview --in out/unstable_watchtower_seed42.litematic --out preview.png
python -m mcforge.cli validate --script examples/unstable_watchtower.mcforge
python -m mcforge.cli validate --in out/unstable_watchtower_seed42.schem --strict

# Console-script entry point is equivalent
mcforge build --preset unstable_watchtower --seed 42 --out out/
mcforge list    # presets + material families
```

## `.mcforge` build scripts

The authoring format is a **`.mcforge` file**: a JSON document (full-line `#`
comments allowed) with one build description. Same seed ⇒ identical output.

```jsonc
// file: watchtower.mcforge   (comments start with # in real files)
{
  "format": "mcforge/1",
  "name": "unstable_watchtower",
  "preset": "unstable_watchtower",
  "seed": 42,
  "family": "UNSTABLE_CASTLE",
  "options": { "ruin_strength": 0.5, "rubble_count": 36 }
}
```

| key | meaning |
| --- | --- |
| `format` | `"mcforge/1"` (required by default; must be `mcforge/1` or `mcforge`) |
| `name` | build name used for output files (default: file stem) |
| `preset` | built-in preset to compile (default `unstable_watchtower`) |
| `seed` | integer seed; CLI `--seed` overrides it |
| `family` | material family (CLI `--family` overrides it) |
| `options` | preset pipeline options (see `mcforge.presets.DEFAULT_OPTIONS`) |
| `description`, `author` | free-form metadata copied into exports |

## Library use

```python
from mcforge import build_preset, validate, export_litematic, export_schem, render_contact_sheet
from mcforge.script import load_script, build_from_script

canvas = build_preset("unstable_watchtower", seed=42, family_name="UNSTABLE_CASTLE")
report = validate(canvas)                      # blocks, bbox, validity, clearance, floaters, lighting
export_litematic(canvas, "out/watchtower.litematic", name="watchtower")
export_schem(canvas, "out/watchtower.schem", name="watchtower")
render_contact_sheet(canvas, "out/watchtower_preview.png")

script = load_script("watchtower.mcforge")     # .mcforge script
canvas, meta = build_from_script(script, seed_override=7)
```

Lower-level pieces are importable too: `Region`/`BuildCanvas`/`bs` from
`mcforge.core.grid`, geometry helpers from `mcforge.geometry.*`, passes from
`mcforge.passes.*`, `solve_blockstates` from `mcforge.core.blockstates`.

## How it works

```
.mcforge script / preset ─► BuildCanvas (multi-region voxel dicts)
                          ─► geometry: primitives · architecture · terrain
                          ─► passes: weathering · ruins · foundations · foliage · lighting · interiors
                          ─► solve_blockstates()  (walls/fences/panes/stairs/logs/chains/lanterns)
                          ─► validate()           (validity · clearance · floating clusters · lighting)
                          ─► export .litematic (multi-region) / .schem (flattened) / .mcfunction
                          ─► preview contact sheet (Front · Side · Top · Isometric · Cutaway)
```

Key design points:

- **Semantic material families** (`UNSTABLE_CASTLE`, `DEEPSLATE_OBSIDIAN`,
  `STONE_RUIN`, `OVERGROWN_TEMPLE`, `SPRUCE_MEDIEVAL`) map roles
  (`base`, `trim`, `cracked`, `stair`, …) to concrete vanilla 1.21.11 ids —
  restyle a whole build by swapping one family name.
- **Architecture helpers**: arches with keystones, crenellations, spiral
  stairs with ≥2 blocks of headroom, buttresses, gable roofs, turrets with
  corbels/arrow slits, recessed window frames.
- **Passes** are deterministic (numpy + seeded RNG): 3D-noise weathering
  (moss/crack swaps), directional ruin erosion + rubble scatter, foundation
  drops with flare, vines/moss carpets/leaf clusters, spaced lantern
  lighting, interior floors/props/doorways.
- **Blockstate solver** runs last and computes neighbour-correct properties;
  the **validator** re-derives them independently and reports block totals,
  tight bounding box, palette/material counts, validity ratio, door/stair
  clearance, floating clusters and lighting coverage as JSON.
- Exports are trimmed to each region's tight bounding box. `.litematic`
  keeps regions separate (MinecraftDataVersion 4671); `.schem` is schema v3
  flattened into one volume (DataVersion 4671), as Sponge requires.

## Benchmark

`mcforge compare before.mcforge after.mcforge` compiles both `.mcforge`
scripts (naive raw cuboids vs full pipeline) with the same seed, exports
`.litematic`/`.schem`, previews and validation JSON into
`benchmark/artifacts/`, and writes `metrics.json`. See
`benchmark/COMPARISON.md` for the checked-in results table. The same
`compare` command regenerates the house/skull/statue timing tables
(`houses|skull|statues/artifacts/timing.json`) — no `.py` runner scripts.

## Massive capitals (1000x1000)

Three Unstable-themed capital cities at a true **1000x1000-block footprint**
(seed 42), inspired by the Unstable SMP wiki (the Desert-Empire Capitol City
near spawn, Steampunk City, Highwater City). Each is its own `.mcforge`
script in `capitals/`; artifacts (`.litematic` + `.schem` + shaded-relief
map preview + validation summary) are in `capitals/artifacts/`.

| City | Script | Blocks | Size (x,y,z) | Validity |
| --- | --- | ---: | --- | ---: |
| Capitol City (desert) | `capitals/capitol_desert.mcforge` | 2,915,778 | 1000 x 120 x 1000 | 1.000 |
| Steampunk City | `capitals/steampunk_city.mcforge` | 2,862,115 | 1000 x 99 x 1000 | 1.000 |
| Highwater City | `capitals/highwater_city.mcforge` | 2,702,217 | 1000 x 60 x 1000 | 1.000 |
| The Colossus of Spawn (single build) | `capitals/colossus.mcforge` | 34,196 | 100 x 44 x 100 | 1.000 |

```bash
mcforge build capitals/capitol_desert.mcforge --out capitals/artifacts/
```

Cities are built on a 200-block tile grid (25 regions), so litematic export
stays lean (~300-400 KiB despite ~3M blocks); the `.schem` exporter is
numpy-vectorized for >100M-cell volumes. Shrink with `"city_size": 200` in
the script options for tests/previews. Landmarks include the >100-block
Main Building, Market Street stalls, train station, Grand Hotel, gate lion
statues and arena (desert); clock tower, factory chimneys, elevated rail
ring and airship (steampunk); canals with bridges, central basin,
lighthouse and lake pier (highwater). The Colossus of Spawn is a single
custom mega-build (not a city): a ~27-block armored knight statue at the
default `city_size` 100 — gold sun emblem, point-down golden sword, heater
shield, red-plumed helm — on a three-tier plinth atop a cliff island with a
banner causeway and ruined ring wall; scale `city_size` up to 1000 to grow
the whole build (statue ~260 blocks tall).

## Development

```bash
pytest            # tests/test_mcforge.py — solver, validator, IO round-trips, .mcforge, determinism
mcforge compare benchmark/before.mcforge benchmark/after.mcforge --out benchmark/artifacts --timing benchmark/artifacts/metrics.json
```

## Layout

```
mcforge/
├── pyproject.toml
├── README.md
├── examples/unstable_watchtower.mcforge
├── mcforge/
│   ├── cli.py            # build / preview / validate / compare / place / image / diff / best / mcp / transform / list
│   ├── script.py         # .mcforge loader
│   ├── presets.py        # full-pipeline presets + naive_* raw baselines
│   ├── core/             # grid · palette · blockstates · validator
│   ├── geometry/         # primitives · architecture · terrain
│   ├── passes/           # weathering · ruins · foundations · foliage · lighting · interiors
│   ├── render/preview.py # Pillow contact sheets
│   └── io/               # litematic_io · schem_io · mcfunction_io
├── tests/test_mcforge.py
├── benchmark/            # before.mcforge · after.mcforge · COMPARISON.md · artifacts/
├── houses/               # naive_*.mcforge · unstable_mcforge_*.mcforge · artifacts/ · datapacks/
├── skull/                # naive_skull.mcforge · unstable_mcforge_skull.mcforge · artifacts/
├── capitals/             # 1000x1000 unstable capitals (.mcforge) · artifacts/
└── statues/              # naive_statues.mcforge · unstable_mcforge_statues.mcforge · artifacts/
```

## Placing a build on your server (RCON bridge)

`mcforge place` streams a finished build into a **live dedicated
server** over RCON as `/fill` + `/setblock` commands. Identical
material+blockstate cells are merged into cuboids (respecting the
vanilla 32,768-block fill cap), so even big builds are a few hundred
commands. It runs on the same machine as the server and connects to
`127.0.0.1` — the RCON password is read from an environment variable
and never leaves your machine.

Setup (one time):

1. In the server's `server.properties` (keep RCON local!):

   ```properties
   enable-rcon=true
   rcon.port=25575
   rcon.password=<a long random password>
   ```

2. On the server machine, export the password (Linux/macOS shell):

   ```bash
   export MCFORGE_RCON_PASSWORD='your-rcon-password'
   ```

Place a build — **dry-run first** (prints the plan + sample commands,
connects to nothing):

```bash
mcforge place unstable_mcforge_cottage.schem --at-player Steve --dry-run
mcforge place unstable_mcforge_cottage.schem --at-player Steve            # asks to confirm
mcforge place unstable_mcforge_cottage.schem --at 100,64,-200 --dy 1 --yes
```

Options: `--at-player NAME` anchors the build's min corner at that
player's feet (works offline or op'd, any distance); `--at x,y,z`
anchors at absolute coordinates; `--dx/--dy/--dz` shift the anchor;
`--clear` fills the bounding box with air first (replaces whatever is
there — schematic air is otherwise left alone); `--host/--port` or
`MCFORGE_RCON_HOST`/`MCFORGE_RCON_PORT` for non-default RCON settings;
`--password-env NAME` (default `MCFORGE_RCON_PASSWORD`); `--delay-ms`
(default 50) paces commands so the server isn't flooded;
`--verbose` prints every command + response. Works with `.schem`,
`.litematic`, and `.mcforge` sources.

Note: RCON needs a dedicated server. For singleplayer/LAN worlds,
import the `.schem`/`.litematic` with WorldEdit or Litematica instead.

## Image builds (pixel art + statue relief)

Voxelize any image — no ML model needed, colour+depth from the pixels:

```bash
mcforge image photo.png --mode statue   --height 48 --out out/
mcforge image logo.png    --mode pixelart --height 64 --out out/
```

`pixelart` builds a flat wall (nearest wool/concrete/terracotta per
pixel). `statue` extrudes the subject (everything unlike the corner
background colour) toward the viewer with a smoothed luminance depth
map — a carved relief you can validate and place like any build.

## Diff & best-of

Compare two builds (the offline cousin of in-game edit previews):

```bash
mcforge diff old.schem new.schem --out diff_preview.png
# {"added": 870, "removed": 333, "changed": 641, "unchanged": 200, ...}
```

Generate several seeds, score them (validity, floaters, headroom,
lighting), export the winner:

```bash
mcforge best --preset cottage_house --seeds 1,2,3,42 --out best-out
# scores.json + <preset>_best_seed<N>.{schem,litematic} + preview
```

## MCP server (drive mcforge from an AI agent)

```bash
mcforge mcp     # JSON-RPC on stdio
```

Tools: `list_presets`, `build_preset`, `build_script`, `build_image`,
`validate_file`, `place`. Point any MCP client at
`mcforge mcp` on the server machine and the agent can design, build,
preview and (with explicit confirmation + `MCFORGE_RCON_PASSWORD` in
the server environment) place builds over RCON. Real placement
defaults to dry-run; `place` requires `"dry_run": false` **and**
`"confirm": true`.

### Image builder v2 (depth modes, rounded backs, hollowing, dithering)

```bash
mcforge image photo.png --mode statue --height 64 \
    --depth-mode combined --back-factor 0.65 --dither --out out/
mcforge image photo.png --mode statue --depth-mode distance --hollow  # shell only, fewer blocks
```

- `--depth-mode combined|distance|luminance`: silhouette distance
  transform modulated by luminance / pure silhouette rounding /
  pure darkness relief.
- `--back-factor F`: the statue bulges behind its centre plane by
  F x the front depth (default 0.65) instead of having a flat back.
- `--hollow`: keep only front/back shells (2 layers) of thick
  columns — same look, far fewer blocks on big pieces.
- `--dither`: Floyd–Steinberg dithering into the block palette for
  smoother gradients.

### Redstone machines (signal simulation + Rules A–E validation)

```bash
mcforge machine --machine impulse_sorter --out out/
mcforge machine --machine storage_factory --param sorters=4 --facing east --out out/
mcforge machine --machine hopper_clock --param items=20 --out out/
mcforge list    # includes the machine library
```

mcforge now *simulates* redstone instead of placing it decoratively:
power sources (torches with inversion, repeaters refreshing to 15,
comparators in compare/subtract mode, container reads), dust decay
(-1/step with step-up/down rules), strong vs weak power — iterated to a
fixed point. Every machine is validated before export with structured,
repair-ready diagnostics:

- **A** support/attachment integrity (dust, repeaters, torches, levers)
- **B** signal decay (`ERR_SIGNAL_DECAY` — "insert a repeater near …")
- **C** piston push graph (12-block limit, immovable blocks, slime/honey
  adhesion, fragile blocks in the path)
- **D** Java quasi-connectivity audit (floating BUD states)
- **E** tileable-slice cross-talk (parallel runs above strength 3)

Machine library (coordinate-mapped primitives with named ports, composable
via `--facing` rotation): NOT/AND/OR/XOR gates, RS NOR latch, copper-bulb
T flip-flop, repeater clock, observer clock, Etho hopper clock, 1-wide
impulse sorter, auto-crafter, silent dropper elevator, 2-way flying
machine, 3×3 slime piston door, 8×8 slime/honey vault door (16 row segments,
shown open with panels in side pockets), and a composite **storage factory**
(multi-sorter array under an ice stream with lamp fill indicators and a
clocked trash dropper). MCP: `build_redstone`, `validate_redstone`,
`redstone_knowledge`. Static-analysis simplifications: momentary sources
treated as on, comparator container reads assume nominal fill (sorter
baseline 2), repeater locking not modelled; hopper filter contents and
crafter slot masks are tile data set in Litematica after placement.
