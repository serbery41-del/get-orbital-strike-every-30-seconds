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
import os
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
from .render.preview import render_contact_sheet, render_diff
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


def cmd_place(args) -> int:
    """Place a build into a live dedicated server over local RCON."""
    from .place import build_commands, canvas_blocks, place_commands, summarize

    if bool(args.at_player) == bool(args.at):
        print("error: give exactly one anchor: --at-player NAME or --at x,y,z",
              file=sys.stderr)
        return 2
    at = None
    if args.at:
        try:
            at = [int(v) for v in args.at.split(",")]
            assert len(at) == 3
        except (ValueError, AssertionError):
            print(f"error: --at expects x,y,z integers, got {args.at!r}", file=sys.stderr)
            return 2

    canvas = _load_any(args.file)
    blocks = canvas_blocks(canvas)
    offset = (args.dx, args.dy, args.dz)
    commands = build_commands(blocks, at_player=args.at_player, at=at,
                              offset=offset, clear=args.clear)
    summary = summarize(blocks, commands)
    anchor = (f"at player {args.at_player}" if args.at_player
              else f"at {at[0]},{at[1]},{at[2]}")
    print(f"build: {args.file}  ({summary['blocks']} blocks, "
          f"{summary['commands']} commands, bbox {summary['size']})")
    print(f"anchor: {anchor}, offset {offset}" + (", clear first" if args.clear else ""))

    if args.dry_run:
        for cmd in commands[:args.show]:
            print("  " + cmd)
        if len(commands) > args.show:
            print(f"  ... and {len(commands) - args.show} more")
        print("dry-run: no connection made")
        return 0

    password = os.environ.get(args.password_env)
    if not password:
        print(f"error: ${args.password_env} is not set. Set the RCON password "
              "in your environment (never as a CLI argument), e.g.\n"
              f"  export {args.password_env}=your-rcon-password",
              file=sys.stderr)
        return 2
    host = args.host or os.environ.get("MCFORGE_RCON_HOST", "127.0.0.1")
    port = args.port or int(os.environ.get("MCFORGE_RCON_PORT", "25575"))

    if not args.yes:
        try:
            answer = input(f"Place {summary['blocks']} blocks "
                           f"({summary['commands']} commands) via RCON "
                           f"{host}:{port}? [y/N] ")
        except EOFError:
            answer = ""
        if answer.strip().lower() not in ("y", "yes"):
            print("aborted (nothing placed)")
            return 0

    stats = place_commands(commands, host=host, port=port, password=password,
                           delay_s=args.delay_ms / 1000.0, verbose=args.verbose)
    print(f"placed: {stats['sent']} commands sent, {stats['failed']} failed")
    for failure in stats["failures"]:
        print("  FAILED: " + failure)
    return 1 if stats["failed"] else 0


def cmd_image(args) -> int:
    from .image_build import build_from_image

    canvas = build_from_image(args.file, mode=args.mode, height=args.height,
                              max_depth=args.max_depth,
                              depth_mode=args.depth_mode,
                              back_factor=args.back_factor,
                              dither=args.dither, hollow=args.hollow)
    out_dir = Path(args.out)
    out_dir.mkdir(parents=True, exist_ok=True)
    stem = f"{Path(args.file).stem}_{args.mode}"
    files = {
        "litematic": export_litematic(canvas, out_dir / f"{stem}.litematic", name=stem),
        "schem": export_schem(canvas, out_dir / f"{stem}.schem", name=stem),
        "preview": render_contact_sheet(canvas, out_dir / f"{stem}_preview.png"),
    }
    report = validate(canvas)
    print(json.dumps({"mode": args.mode, "height": args.height,
                      "total_blocks": report["total_blocks"],
                      "unique_materials": report["unique_materials"],
                      "blockstate_validity": report["blockstate_validity"],
                      "files": files}, indent=2))
    return 0


def cmd_diff(args) -> int:
    old = _load_any(args.old)
    new = _load_any(args.new)
    counts = render_diff(old, new, args.out)
    print(json.dumps({"old": args.old, "new": args.new, **counts,
                      "preview": args.out}, indent=2))
    return 0


_PRESET_FAMILIES = {
    "cottage_house": "SPRUCE_MEDIEVAL",
    "modern_house": "DEEPSLATE_OBSIDIAN",
    "skull_shrine": "DEEPSLATE_OBSIDIAN",
}


def preset_family(preset: str, explicit: Optional[str] = None) -> str:
    return explicit or _PRESET_FAMILIES.get(preset, "UNSTABLE_CASTLE")


def _score_canvas(canvas) -> Tuple[float, Dict[str, object]]:
    report = validate(canvas)
    v = report["blockstate_validity"]
    floating = sum(r["floating_clusters"] for r in report["regions"].values())
    headroom = sum(r["clearance"]["stairs_without_headroom"]
                   for r in report["regions"].values())
    lighting = (sum(r["blocks"] * r["lighting_coverage"]
                    for r in report["regions"].values())
                / max(1, report["total_blocks"]))
    score = round(v["validity_ratio"] * 10000 - v["invalid_blocks"] * 25
                  - floating * 150 - headroom * 75 + lighting * 250, 1)
    metrics = {"blocks": report["total_blocks"],
               "validity_ratio": v["validity_ratio"],
               "invalid_blocks": v["invalid_blocks"],
               "floating_clusters": floating,
               "stairs_without_headroom": headroom,
               "lighting_coverage": round(lighting, 4)}
    return score, metrics


def cmd_best(args) -> int:
    if args.preset not in PRESETS:
        print(f"error: unknown preset {args.preset!r} (known: {sorted(PRESETS)})",
              file=sys.stderr)
        return 2
    try:
        seeds = [int(s) for s in args.seeds.split(",") if s.strip()]
    except ValueError:
        print(f"error: --seeds expects comma-separated integers, got {args.seeds!r}",
              file=sys.stderr)
        return 2
    if not seeds:
        return 2
    family = preset_family(args.preset, args.family)
    rows = []
    for seed in seeds:
        canvas = build_preset(args.preset, seed=seed, family_name=family)
        score, metrics = _score_canvas(canvas)
        rows.append({"seed": seed, "score": score, **metrics})
    rows.sort(key=lambda r: -r["score"])
    winner = rows[0]
    # rebuild winner deterministically (builds are pure functions of seed)
    best_canvas = build_preset(args.preset, seed=winner["seed"], family_name=family)
    out_dir = Path(args.out)
    out_dir.mkdir(parents=True, exist_ok=True)
    stem = f"{args.preset}_best_seed{winner['seed']}"
    files = {
        "litematic": export_litematic(best_canvas, out_dir / f"{stem}.litematic", name=stem),
        "schem": export_schem(best_canvas, out_dir / f"{stem}.schem", name=stem),
        "preview": render_contact_sheet(best_canvas, out_dir / f"{stem}_preview.png"),
    }
    (out_dir / "scores.json").write_text(json.dumps(
        {"preset": args.preset, "family": family, "scores": rows}, indent=2) + "\n",
        encoding="utf-8")
    for row in rows:
        print(f"seed {row['seed']:>6}  score {row['score']:>9}  "
              f"blocks {row['blocks']:>6}  valid {row['validity_ratio']:.3f}  "
              f"float {row['floating_clusters']}  light {row['lighting_coverage']:.3f}")
    print(json.dumps({"winner_seed": winner["seed"], "winner_score": winner["score"],
                      "files": files}, indent=2))
    return 0


def cmd_mcp(args) -> int:
    from .mcp_server import McpServer

    McpServer().run()
    return 0


def cmd_transform(args) -> int:
    from .transform import transform_canvas

    from .place import canvas_blocks

    canvas = _load_any(args.file)
    out = transform_canvas(canvas, rotate=args.rotate, mirror=args.mirror)
    out_path = Path(args.out)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    files = {
        "schem": export_schem(out, out_path, name=out_path.stem),
        "litematic": export_litematic(out, out_path.with_suffix(".litematic"),
                                      name=out_path.stem),
    }
    def dims(c):
        blocks = canvas_blocks(c)
        if not blocks:
            return None
        return [max(p[i] for p in blocks) - min(p[i] for p in blocks) + 1
                for i in range(3)]
    print(json.dumps({"source": args.file, "rotate": args.rotate,
                      "mirror": args.mirror, "size_before": dims(canvas),
                      "size_after": dims(out), "files": files}, indent=2))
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

    p_place = sub.add_parser(
        "place", help="place a .schem/.litematic/.mcforge build into a live "
                      "dedicated server over local RCON (/fill + /setblock)")
    p_place.add_argument("file", help="build file to place (.schem/.litematic/.mcforge)")
    p_place.add_argument("--at-player", default=None,
                         help="anchor the build's min corner at this player's feet")
    p_place.add_argument("--at", default=None, help="absolute anchor as x,y,z")
    p_place.add_argument("--dx", type=int, default=0, help="x offset from anchor")
    p_place.add_argument("--dy", type=int, default=0, help="y offset from anchor")
    p_place.add_argument("--dz", type=int, default=0, help="z offset from anchor")
    p_place.add_argument("--clear", action="store_true",
                         help="fill the bounding box with air first (replaces "
                              "whatever is there; schematic air is otherwise kept)")
    p_place.add_argument("--dry-run", action="store_true",
                         help="print the plan and sample commands, connect to nothing")
    p_place.add_argument("--show", type=int, default=10,
                         help="commands shown in dry-run (default: 10)")
    p_place.add_argument("--yes", action="store_true",
                         help="skip the confirmation prompt")
    p_place.add_argument("--host", default=None,
                         help="RCON host (default: $MCFORGE_RCON_HOST or 127.0.0.1)")
    p_place.add_argument("--port", type=int, default=None,
                         help="RCON port (default: $MCFORGE_RCON_PORT or 25575)")
    p_place.add_argument("--password-env", default="MCFORGE_RCON_PASSWORD",
                         help="env var holding the RCON password "
                              "(default: MCFORGE_RCON_PASSWORD)")
    p_place.add_argument("--delay-ms", type=int, default=50,
                         help="pause between commands in ms (default: 50)")
    p_place.add_argument("--verbose", action="store_true",
                         help="print every command and server response")
    p_place.set_defaults(func=cmd_place)

    p_image = sub.add_parser(
        "image", help="voxelize an image into pixel art or an extruded statue")
    p_image.add_argument("file", help="source image (.png/.jpg/...)")
    p_image.add_argument("--mode", choices=["statue", "pixelart"], default="statue",
                         help="extruded relief (statue) or flat wall (pixelart)")
    p_image.add_argument("--height", type=int, default=48,
                         help="build height in blocks (default: 48)")
    p_image.add_argument("--max-depth", type=int, default=None,
                         help="statue extrusion depth cap (default: height//3)")
    p_image.add_argument("--depth-mode", choices=["combined", "luminance", "distance"],
                         default="combined",
                         help="statue depth source: silhouette+luminance (combined), "
                              "darkness only (luminance), or pure silhouette rounding (distance)")
    p_image.add_argument("--back-factor", type=float, default=0.65,
                         help="back bulge as a fraction of front depth (default: 0.65)")
    p_image.add_argument("--dither", action="store_true",
                         help="Floyd-Steinberg dithering into the block palette")
    p_image.add_argument("--hollow", action="store_true",
                         help="keep only front/back shells of thick columns (saves blocks)")
    p_image.add_argument("--out", default="image-out", help="output directory")
    p_image.set_defaults(func=cmd_image)

    p_diff = sub.add_parser(
        "diff", help="compare two builds: added/removed/changed counts + preview")
    p_diff.add_argument("old", help="old build (.schem/.litematic/.mcforge)")
    p_diff.add_argument("new", help="new build (.schem/.litematic/.mcforge)")
    p_diff.add_argument("--out", default="diff_preview.png", help="diff preview PNG")
    p_diff.set_defaults(func=cmd_diff)

    p_best = sub.add_parser(
        "best", help="build a preset at several seeds, score them, export the winner")
    p_best.add_argument("--preset", required=True, help="built-in preset name")
    p_best.add_argument("--seeds", default="1,2,3,4,5",
                        help="comma-separated seeds (default: 1,2,3,4,5)")
    p_best.add_argument("--family", default=None, help="material family override")
    p_best.add_argument("--out", default="best-out", help="output directory")
    p_best.set_defaults(func=cmd_best)

    p_mcp = sub.add_parser(
        "mcp", help="run the MCP stdio server (build/image/place tools for AI agents)")
    p_mcp.set_defaults(func=cmd_mcp)

    p_transform = sub.add_parser(
        "transform", help="rotate/mirror a build file and re-export it")
    p_transform.add_argument("file", help="source .schem/.litematic/.mcforge")
    p_transform.add_argument("--rotate", type=int, choices=[0, 90, 180, 270],
                             default=90, help="clockwise degrees from above (default: 90)")
    p_transform.add_argument("--mirror", choices=["x", "z"], default=None,
                             help="mirror across x or z (after rotation)")
    p_transform.add_argument("--out", default="transformed.schem",
                             help="output .schem path (default: transformed.schem)")
    p_transform.set_defaults(func=cmd_transform)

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
