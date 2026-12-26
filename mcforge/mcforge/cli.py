"""mcforge command line interface.

Compile a build and export it::

    python -m mcforge.cli build --preset unstable_watchtower --seed 42 --out out/
    python -m mcforge.cli build watchtower.mcforge --out out/
    python -m mcforge.cli build --script watchtower.mcforge --seed 7 --out out/

Render a contact-sheet preview or validate playability::

    python -m mcforge.cli preview --preset unstable_watchtower --seed 42 --out preview.png
    python -m mcforge.cli preview --in build.litematic --out preview.png
    python -m mcforge.cli validate --script watchtower.mcforge
    python -m mcforge.cli validate --in build.schem --out validation.json

A ``.mcforge`` file is mcforge's build-script format (JSON with ``#``
comment lines): preset, seed, material family and pipeline options.
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path
from typing import Dict, Optional, Tuple

from .core.grid import BuildCanvas
from .core.palette import FAMILIES
from .core.validator import validate
from .io.litematic_io import export_litematic, load_litematic
from .io.mcfunction_io import export_mcfunction
from .io.schem_io import export_schem, load_schem
from .presets import PRESETS, build_preset
from .render.preview import render_contact_sheet
from .script import SCRIPT_SUFFIX, build_from_script, load_script


def _add_source_args(parser: argparse.ArgumentParser) -> None:
    parser.add_argument("script_pos", nargs="?", default=None,
                        help="path to a .mcforge build script")
    parser.add_argument("--script", default=None,
                        help="path to a .mcforge build script")
    parser.add_argument("--preset", default=None,
                        help=f"built-in preset (known: {', '.join(sorted(PRESETS))})")
    parser.add_argument("--seed", type=int, default=None,
                        help="integer seed (overrides the script seed)")
    parser.add_argument("--family", default=None,
                        help="material family (overrides the script family)")
    parser.add_argument("--in", dest="input_path", default=None,
                        help="existing .litematic/.schem/.mcforge to load")


def _load_any(path_str: str) -> BuildCanvas:
    p = Path(path_str)
    if p.suffix == ".litematic":
        return load_litematic(p)
    if p.suffix == ".schem":
        return load_schem(p)
    if p.suffix == SCRIPT_SUFFIX:
        canvas, _ = build_from_script(load_script(p))
        return canvas
    raise ValueError(f"unsupported input extension for {p} (use .litematic, .schem or .mcforge)")


def _resolve_canvas(args) -> Tuple[BuildCanvas, Dict[str, object]]:
    script_path = getattr(args, "script", None) or getattr(args, "script_pos", None)
    input_path = getattr(args, "input_path", None)
    preset = getattr(args, "preset", None)
    seed = getattr(args, "seed", None)
    family = getattr(args, "family", None)

    sources = [bool(script_path), bool(input_path), bool(preset)]
    if sum(sources) != 1:
        raise SystemExit(
            "error: give exactly one source: a .mcforge script, --preset, or --in <file>"
        )

    if input_path:
        canvas = _load_any(input_path)
        p = Path(input_path)
        return canvas, {"name": p.stem, "source": str(p)}

    if script_path:
        script = load_script(script_path)
        canvas, meta = build_from_script(script, seed_override=seed,
                                         family_override=family)
        meta["author"] = script.author
        return canvas, meta

    assert preset is not None
    used_seed = 42 if seed is None else seed
    used_family = family or "UNSTABLE_CASTLE"
    canvas = build_preset(preset, seed=used_seed, family_name=used_family)
    return canvas, {
        "name": preset,
        "preset": preset,
        "seed": used_seed,
        "family": used_family,
        "author": "mcforge",
    }


def _output_file(out_arg: str, default_name: str, suffix: str) -> Path:
    p = Path(out_arg)
    if p.suffix == suffix:
        p.parent.mkdir(parents=True, exist_ok=True)
        return p
    p.mkdir(parents=True, exist_ok=True)
    return p / default_name


def cmd_build(args) -> int:
    canvas, meta = _resolve_canvas(args)
    out_dir = Path(args.out)
    out_dir.mkdir(parents=True, exist_ok=True)

    seed = meta.get("seed")
    base = str(meta.get("name", "build"))
    stem = f"{base}_seed{seed}" if isinstance(seed, int) else base
    author = str(meta.get("author", "mcforge"))

    files: Dict[str, str] = {}
    if args.format in ("both", "litematic"):
        files["litematic"] = export_litematic(
            canvas, out_dir / f"{stem}.litematic", name=stem, author=author)
    if args.format in ("both", "schem"):
        files["schem"] = export_schem(
            canvas, out_dir / f"{stem}.schem", name=stem, author=author)
    if args.format == "mcfunction":
        files["mcfunction"] = export_mcfunction(canvas, out_dir / f"{stem}.mcfunction")

    report = validate(canvas)
    if not args.no_preview:
        files["preview"] = render_contact_sheet(canvas, out_dir / f"{stem}_preview.png")
    if not args.no_validate:
        vpath = out_dir / f"{stem}_validation.json"
        vpath.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
        files["validation"] = str(vpath)

    summary = {
        "name": base,
        "seed": seed,
        "preset": meta.get("preset"),
        "family": meta.get("family"),
        "total_blocks": report["total_blocks"],
        "unique_materials": report["unique_materials"],
        "unique_blockstates": report["unique_blockstates"],
        "blockstate_validity": report["blockstate_validity"],
        "files": files,
    }
    print(json.dumps(summary, indent=2))
    return 0


def cmd_preview(args) -> int:
    canvas, meta = _resolve_canvas(args)
    name = str(meta.get("name", "build"))
    seed = meta.get("seed")
    default_name = f"{name}_seed{seed}_preview.png" if isinstance(seed, int) else f"{name}_preview.png"
    out = _output_file(args.out, default_name, ".png")
    result = render_contact_sheet(canvas, out)
    print(result)
    return 0


def cmd_validate(args) -> int:
    canvas, meta = _resolve_canvas(args)
    report = validate(canvas)
    report["source"] = {k: meta.get(k) for k in
                        ("name", "preset", "seed", "family", "script", "source")
                        if meta.get(k) is not None}
    text = json.dumps(report, indent=2)
    if args.out:
        out = _output_file(args.out, "validation.json", ".json")
        out.write_text(text + "\n", encoding="utf-8")
    print(text)

    if getattr(args, "strict", False):
        validity = report["blockstate_validity"]
        failures = validity["invalid_blocks"]
        for region_report in report["regions"].values():
            failures += region_report["floating_clusters"]
            failures += region_report["clearance"]["stairs_without_headroom"]
            failures += region_report["clearance"]["doors_blocked"]
        if failures:
            print(f"validation failed: {failures} issue(s)", file=sys.stderr)
            return 1
    return 0


def cmd_list(args) -> int:
    payload = {
        "presets": sorted(PRESETS),
        "families": sorted(FAMILIES),
        "script_suffix": SCRIPT_SUFFIX,
    }
    print(json.dumps(payload, indent=2))
    return 0


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="mcforge",
        description="Deterministic procedural Minecraft schematic generation "
                    "(.litematic / .schem, MC Java 1.21.11).",
    )
    sub = parser.add_subparsers(dest="command", required=True)

    p_build = sub.add_parser("build", help="compile a preset or .mcforge script and export it")
    _add_source_args(p_build)
    p_build.add_argument("--out", default="out", help="output directory (default: out/)")
    p_build.add_argument("--format", choices=["both", "litematic", "schem", "mcfunction"],
                         default="both", help="export format(s) (default: both)")
    p_build.add_argument("--no-preview", action="store_true", help="skip the preview PNG")
    p_build.add_argument("--no-validate", action="store_true", help="skip validation.json")
    p_build.set_defaults(func=cmd_build)

    p_preview = sub.add_parser("preview", help="render a contact-sheet preview PNG")
    _add_source_args(p_preview)
    p_preview.add_argument("--out", default="preview.png",
                           help="PNG path, or a directory (default: preview.png)")
    p_preview.set_defaults(func=cmd_preview)

    p_validate = sub.add_parser("validate", help="print a playability validation report as JSON")
    _add_source_args(p_validate)
    p_validate.add_argument("--out", default=None,
                            help="also write the JSON report to this file/dir")
    p_validate.add_argument("--strict", action="store_true",
                            help="exit 1 if any invalid blockstate / floater / clearance issue")
    p_validate.set_defaults(func=cmd_validate)

    p_list = sub.add_parser("list", help="list presets and material families")
    p_list.set_defaults(func=cmd_list)
    return parser


def main(argv=None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    try:
        return int(args.func(args))
    except (ValueError, KeyError, FileNotFoundError) as exc:
        print(f"mcforge: error: {exc}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())
