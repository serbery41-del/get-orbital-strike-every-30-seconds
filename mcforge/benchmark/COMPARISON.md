# mcforge before/after benchmark

Same watchtower concept, same seed (42), two builds:

- **BEFORE — `unstable_python`** — `before.mcforge` → `naive_watchtower` preset: raw cuboids only
  (hollow-box shell, flat slab roof, straight unsolved stair run, floating
  chimney stub). No weathering/ruin/foundation/foliage/lighting passes and
  **no blockstate solving**.
- **AFTER — `unstable_mcforge`** — `after.mcforge` → `unstable_watchtower` preset (family
  `UNSTABLE_CASTLE`): parametric architecture (arch doorway, window
  frames, buttresses, corbel turret, crenellations, spiral stair), terrain
  with foundation drop, numpy weathering, ruin erosion + rubble, foliage,
  spaced lantern lighting, interactive props — then every directional
  blockstate solved and the result validated.

Exports, previews and full validation JSON are in `benchmark/artifacts/`
(`unstable_python.litematic/.schem/unstable_python_preview.png` vs
`unstable_mcforge.litematic/.schem/unstable_mcforge_preview.png`).
Reproduce with `mcforge compare benchmark/before.mcforge benchmark/after.mcforge --out benchmark/artifacts --timing benchmark/artifacts/metrics.json` (both builds are `.mcforge` scripts; there is no `.py` runner).

| Metric | BEFORE — unstable_python (naive cuboids) | AFTER — unstable_mcforge (full mcforge pipeline) |
| --- | ---: | ---: |
| Total blocks | 2,128 | 8,241 |
| Unique materials (palette) | 10 | 32 |
| Unique blockstates | 10 | 50 |
| Managed directional blocks checked | 116 | 246 |
| Invalid directional blockstates | 116 | 0 |
| Directional validity ratio | 0.000 | 1.000 |
| Stairs checked | 8 | 67 |
| Stairs without headroom | 0 | 0 |
| Doors checked | 0 | 0 |
| Doors blocked | 0 | 0 |
| Floating clusters | 1 | 0 |
| Floating blocks | 3 | 0 |
| Lighting coverage (weighted) | 0.010 | 0.440 |
| .litematic size | 998 B | 3.7 KiB |
| .schem size | 659 B | 3.0 KiB |

## Reading the numbers

- **Validity ratio** is the share of solver-managed blocks (walls, fences,
  panes, iron bars, stairs, logs, chains, lanterns) whose directional
  properties match their neighbours. The naïve build places them bare, so
  almost all are invalid; the pipeline solves them, so all are valid.
- **Stairs without headroom** counts treads blocked within 2 cells above.
  Both builds pass on this seed (the naive run stops below its lid), but
  the pipeline validates 67 spiral-stair treads vs 8 naive ones and
  guarantees headroom structurally (bracketed treads + a clearing pass).
- **Floating clusters** counts 6-connected components that never reach the
  region floor (the naïve chimney stub; unsupported stair runs would too).
  Foundations + bracketed treads keep the pipeline build at zero.
- **Lighting coverage** is the fraction of walkable surface cells within
  Manhattan distance 7 of a light source, weighted by region size.

Table regenerated with `mcforge compare` (see above); prose kept in sync by hand.
