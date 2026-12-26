"""Build both houses twice (plain Python + mcforge) and time all four.

- cottage: spruce medieval, 9 rooms (unstable_python_cottage / unstable_mcforge_cottage)
- modern: flat-roof deepslate mansion, 12 rooms (unstable_python_modern / unstable_mcforge_modern)

Reports build time, export+preview time, block counts and validation for
each. Run:  python houses/time_both.py
"""

from __future__ import annotations

import importlib.util
import json
import time
from pathlib import Path

HERE = Path(__file__).resolve().parent
ARTIFACTS = HERE / "artifacts"


def _load_python_builder():
    spec = importlib.util.spec_from_file_location(
        "unstable_python_houses", HERE / "unstable_python_houses.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def _export_all(canvas, stem: str, label: str, build_s: float) -> dict:
    from mcforge import export_litematic, export_schem, render_contact_sheet, validate

    ARTIFACTS.mkdir(parents=True, exist_ok=True)
    t0 = time.perf_counter()
    lm = export_litematic(canvas, ARTIFACTS / f"{stem}.litematic", name=stem)
    sc = export_schem(canvas, ARTIFACTS / f"{stem}.schem", name=stem)
    pv = render_contact_sheet(canvas, ARTIFACTS / f"{stem}_preview.png")
    export_s = time.perf_counter() - t0

    report = validate(canvas)
    (ARTIFACTS / f"{stem}_validation.json").write_text(
        json.dumps(report, indent=2) + "\n", encoding="utf-8")
    validity = report["blockstate_validity"]
    return {
        "label": label,
        "stem": stem,
        "build_seconds": round(build_s, 3),
        "export_preview_seconds": round(export_s, 3),
        "total_seconds": round(build_s + export_s, 3),
        "total_blocks": report["total_blocks"],
        "unique_materials": report["unique_materials"],
        "validity_ratio": validity["validity_ratio"],
        "invalid_blocks": validity["invalid_blocks"],
        "floating_clusters": sum(r["floating_clusters"] for r in report["regions"].values()),
        "lighting_coverage": round(
            sum(r["blocks"] * r["lighting_coverage"] for r in report["regions"].values())
            / max(1, report["total_blocks"]), 4),
        "litematic_bytes": Path(lm).stat().st_size,
        "schem_bytes": Path(sc).stat().st_size,
        "preview": str(pv),
    }


def main() -> int:
    from mcforge.script import build_from_script, load_script

    results = []
    py = _load_python_builder()

    for stem, fn in (("unstable_python_cottage", py.build_cottage),
                     ("unstable_python_modern", py.build_modern)):
        style = "cottage" if "cottage" in stem else "modern"
        t0 = time.perf_counter()
        canvas_py = fn(42)
        results.append(_export_all(canvas_py, stem,
                                   f"{style} (plain Python)", time.perf_counter() - t0))

    for stem, script_name in (("unstable_mcforge_cottage", "unstable_mcforge_cottage.mcforge"),
                              ("unstable_mcforge_modern", "unstable_mcforge_modern.mcforge")):
        style = "cottage" if "cottage" in stem else "modern"
        script = load_script(HERE / script_name)
        t0 = time.perf_counter()
        canvas_mc, _meta = build_from_script(script)
        results.append(_export_all(canvas_mc, stem,
                                   f"{style} (mcforge pipeline)", time.perf_counter() - t0))

    (ARTIFACTS / "timing.json").write_text(json.dumps(results, indent=2) + "\n", encoding="utf-8")
    print(f"{'build':34s} {'build':>8s} {'export':>8s} {'total':>8s} {'blocks':>7s} {'valid':>6s} {'float':>6s}")
    for r in results:
        print(f"{r['label']:34s} {r['build_seconds']:7.3f}s {r['export_preview_seconds']:7.3f}s "
              f"{r['total_seconds']:7.3f}s {r['total_blocks']:7d} {r['validity_ratio']:6.3f} "
              f"{r['floating_clusters']:6d}")
    print(f"\nartifacts in {ARTIFACTS}")
    return 0

if __name__ == "__main__":
    raise SystemExit(main())
