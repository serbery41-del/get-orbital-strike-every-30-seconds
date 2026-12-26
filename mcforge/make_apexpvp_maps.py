"""(Re)build the massive ApexPvP template maps with mcforge.

    python3 mcforge/make_apexpvp_maps.py [out_dir]

Defaults to apexpvp/src/main/resources/templates. Maps are 224x224 solid
terrain (40+ layers to bedrock) — the largest footprint the default arena
grid spacing (256) accepts.
"""
import sys, time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))
from mcforge.apexpvp_maps import MAPS, build_massive_map
from mcforge.trap_map import build_trap_map
from mcforge.io.litematic_io import export_litematic
from mcforge.render.preview import render_contact_sheet

def main() -> int:
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).parent.parent / "apexpvp/src/main/resources/templates"
    out.mkdir(parents=True, exist_ok=True)
    for map_id, theme, seed, _tag, _disp in MAPS:
        t0 = time.time()
        canvas = build_massive_map(theme, seed=seed, size=224)
        gen = time.time() - t0
        path = export_litematic(canvas, out / f"{map_id}.litematic", name=map_id)
        print(f"{map_id}: {canvas.total_blocks()} blocks, gen {gen:.1f}s, "
              f"{Path(path).stat().st_size / 1e6:.2f} MB -> {path}")
    trap = build_trap_map()
    tpath = export_litematic(trap, out / "trap_arena.litematic", name="trap_arena")
    print(f"trap_arena: {trap.total_blocks()} blocks, {Path(tpath).stat().st_size / 1e6:.2f} MB -> {tpath}")
    return 0

if __name__ == "__main__":
    raise SystemExit(main())
