#!/usr/bin/env python3
"""Validate and package the unstable_sim_pack datapack. Pure stdlib.

Checks: every JSON file parses; no mcfunction line starts with a slash;
every unstable_sim function reference resolves to a real file; every
scoreboard objective used anywhere is created in load.mcfunction; no stub
markers. Packages pack.mcmeta + data/ into dist/unstable_sim_pack.zip.
Exit 0 only when there are no errors.
"""
import json
import re
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
FUNC_DIR = ROOT / "data/unstable_sim/function"
LOAD_FILE = FUNC_DIR / "load.mcfunction"
DIST = ROOT / "dist"
ZIP_PATH = DIST / "unstable_sim_pack.zip"
STUB_WORDS = ("todo", "fixme", "placeholder")
FUNC_REF = re.compile(r"function\s+unstable_sim:([a-z0-9_/.-]+)")
OBJ_ADD = re.compile(r"scoreboard objectives add (\S+) (\S+)")
OBJ_PLAYERS = re.compile(r"scoreboard players (?:set|add|remove|get|enable|reset) \S+ (\S+)")
OBJ_OPERATION = re.compile(r"scoreboard players operation \S+ (\S+) \S+ \S+ (\S+)")
OBJ_EXECUTE = re.compile(r"\bscore (\S+) (\S+)")


def main():
    errors = []
    warnings = []

    json_files = sorted(ROOT.rglob("*.json")) + [ROOT / "pack.mcmeta"]
    for path in json_files:
        try:
            json.loads(path.read_text(encoding="utf-8"))
        except Exception as exc:
            errors.append(f"bad JSON {path.relative_to(ROOT)}: {exc}")

    functions = sorted(FUNC_DIR.rglob("*.mcfunction"))
    texts = {}
    for path in functions:
        texts[path] = path.read_text(encoding="utf-8")

    for path, text in texts.items():
        rel = path.relative_to(ROOT)
        for lineno, line in enumerate(text.splitlines(), 1):
            stripped = line.strip()
            if stripped.startswith("/"):
                errors.append(f"{rel}:{lineno} leading slash is illegal in a datapack: {stripped[:60]}")
            low = stripped.lower()
            for word in STUB_WORDS:
                if word in low:
                    errors.append(f"{rel}:{lineno} stub marker '{word}' found")
            for target in FUNC_REF.findall(line):
                dest = FUNC_DIR / (target + ".mcfunction")
                if not dest.is_file():
                    errors.append(f"{rel}:{lineno} missing function unstable_sim:{target}")

    # Tag files point at load/tick functions; treat them like references.
    for tag in ("load", "tick"):
        tag_path = ROOT / f"data/minecraft/tags/function/{tag}.json"
        if tag_path.is_file():
            for value in json.loads(tag_path.read_text(encoding="utf-8")).get("values", []):
                if value.startswith("unstable_sim:"):
                    dest = FUNC_DIR / (value.split(":", 1)[1] + ".mcfunction")
                    if not dest.is_file():
                        errors.append(f"tag {tag}.json points at missing function {value}")

    created = {}
    if LOAD_FILE.is_file():
        for name, kind in OBJ_ADD.findall(texts.get(LOAD_FILE, "")):
            created[name] = kind
    else:
        errors.append("load.mcfunction is missing")

    used = {}
    for path, text in texts.items():
        for lineno, line in enumerate(text.splitlines(), 1):
            objs = set(OBJ_PLAYERS.findall(line))
            for m in OBJ_OPERATION.finditer(line):
                objs.add(m.group(1))
                objs.add(m.group(2))
            for m in OBJ_EXECUTE.finditer(line):
                objs.add(m.group(2))
            for obj in objs:
                used.setdefault(obj, []).append(f"{path.relative_to(ROOT)}:{lineno}")

    for obj, where in sorted(used.items()):
        if obj not in created:
            errors.append(f"objective '{obj}' used (first at {where[0]}) but never created in load.mcfunction")
    for obj in sorted(created):
        if created[obj] == "trigger" and obj not in used:
            warnings.append(f"trigger objective '{obj}' is created but never polled")

    triggers = sum(1 for kind in created.values() if kind == "trigger")
    print("unstable_sim_pack validation")
    print(f"  functions ........ {len(functions)}")
    print(f"  json files ....... {len(json_files)}")
    print(f"  objectives ....... {len(created)} ({triggers} triggers)")
    print(f"  errors ........... {len(errors)}")
    print(f"  warnings ......... {len(warnings)}")
    for warning in warnings:
        print(f"  WARN {warning}")
    for error in errors:
        print(f"  ERROR {error}", file=sys.stderr)

    if errors:
        print("FAILED: fix the errors above; no zip written.", file=sys.stderr)
        return 1

    DIST.mkdir(exist_ok=True)
    with zipfile.ZipFile(ZIP_PATH, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as zf:
        for path in [ROOT / "pack.mcmeta", *sorted((ROOT / "data").rglob("*"))]:
            if path.is_file():
                info = zipfile.ZipInfo(path.relative_to(ROOT).as_posix(), date_time=(1980, 1, 1, 0, 0, 0))
                info.compress_type = zipfile.ZIP_DEFLATED
                zf.writestr(info, path.read_bytes())
    print(f"wrote {ZIP_PATH.relative_to(ROOT)} ({ZIP_PATH.stat().st_size} bytes)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
