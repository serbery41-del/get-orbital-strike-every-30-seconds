"""MCP (Model Context Protocol) server for mcforge, over stdio.

Lets any MCP client (Claude Code, Claude Desktop, ...) drive mcforge
the way AI-Builder-Minecraft's MCP mode drives its builder: ask in
natural language, the agent calls tools, mcforge builds/validates/
previews -- and, with `place`, streams the result into a live server
over local RCON.

Tools: list_presets, build_preset, build_script, build_image,
validate_file, place (dry-run by default; real placement needs
"dry_run": false *and* "confirm": true, and the RCON password from
the server-side environment).

Run:  mcforge mcp        (talks JSON-RPC on stdin/stdout)
No third-party dependencies: the small subset of MCP used here is
initialize / ping / tools/list / tools/call.
"""

from __future__ import annotations

import json
import os
import sys
from pathlib import Path
from typing import Dict, Optional

SERVER_INFO = {"name": "mcforge", "version": "1.0.0"}
PROTOCOL_VERSION = "2024-11-05"

_PRESET_FAMILIES = {
    "cottage_house": "SPRUCE_MEDIEVAL",
    "modern_house": "DEEPSLATE_OBSIDIAN",
    "skull_shrine": "DEEPSLATE_OBSIDIAN",
    "naive_cottage_house": "SPRUCE_MEDIEVAL",
    "naive_modern_house": "DEEPSLATE_OBSIDIAN",
    "naive_skull_shrine": "DEEPSLATE_OBSIDIAN",
}

TOOLS = [
    {"name": "list_presets",
     "description": "List built-in mcforge presets and material families.",
     "inputSchema": {"type": "object", "properties": {}}},
    {"name": "build_preset",
     "description": "Build a preset at a seed; exports .schem+.litematic+preview "
                    "and returns a validation summary.",
     "inputSchema": {"type": "object",
                     "properties": {"preset": {"type": "string"},
                                    "seed": {"type": "integer", "default": 42},
                                    "family": {"type": "string"},
                                    "out_dir": {"type": "string"}},
                     "required": ["preset"]}},
    {"name": "build_script",
     "description": "Build from a .mcforge script file; exports and validates "
                    "like build_preset.",
     "inputSchema": {"type": "object",
                     "properties": {"path": {"type": "string"},
                                    "out_dir": {"type": "string"}},
                     "required": ["path"]}},
    {"name": "build_image",
     "description": "Voxelize an image into pixel art (flat) or an extruded "
                    "statue relief, export and validate it. With `subject`, "
                    "the subject is looked up in (and optionally researched "
                    "into) the persistent knowledge base; researched materials "
                    "bias block choice, symmetry is detected/completed, and "
                    "support pillars ground overhangs.",
     "inputSchema": {"type": "object",
                     "properties": {"path": {"type": "string"},
                                    "mode": {"type": "string", "enum": ["statue", "pixelart"],
                                             "default": "statue"},
                                    "height": {"type": "integer", "default": 48},
                                    "depth_mode": {"type": "string",
                                                   "enum": ["combined", "luminance", "distance"],
                                                   "default": "combined"},
                                    "back_factor": {"type": "number", "default": 0.65},
                                    "dither": {"type": "boolean", "default": False},
                                    "hollow": {"type": "boolean", "default": False},
                                    "subject": {"type": "string"},
                                    "research": {"type": "boolean", "default": False},
                                    "symmetry": {"type": "string",
                                                 "enum": ["auto", "yes", "no"],
                                                 "default": "auto"},
                                    "support": {"type": "boolean", "default": True},
                                    "learn": {"type": "boolean", "default": False},
                                    "source_type": {"type": "string",
                                                    "enum": ["photo", "minecraft", "drawing", "custom"],
                                                    "default": "photo"},
                                    "out_dir": {"type": "string"}},
                     "required": ["path"]}},
    {"name": "research_subject",
     "description": "Research a build subject (KB first, then Wikipedia): "
                    "kind, real materials mapped to Minecraft blocks, "
                    "dimensions, features. Learned into the knowledge base.",
     "inputSchema": {"type": "object",
                     "properties": {"subject": {"type": "string"},
                                    "online": {"type": "boolean", "default": True}},
                     "required": ["subject"]}},
    {"name": "knowledge_list",
     "description": "List subjects stored in the mcforge knowledge base.",
     "inputSchema": {"type": "object", "properties": {}}},
    {"name": "knowledge_get",
     "description": "Return the full knowledge-base entry for a subject (or null).",
     "inputSchema": {"type": "object",
                     "properties": {"subject": {"type": "string"}},
                     "required": ["subject"]}},
    {"name": "ask_questions",
     "description": "The image-build clarifying-question flow (what is it? photo, "
                    "Minecraft screenshot, drawing, or custom build? research it? "
                    "symmetric? support pillars?) — returns the question list an "
                    "agent should put to the user, with suggested answers.",
     "inputSchema": {"type": "object",
                     "properties": {"subject": {"type": "string"}}}},
    {"name": "build_redstone",
     "description": "Build a redstone machine from the validated primitive library "
                    "(impulse_sorter, hopper_clock, t_flipflop, rs_latch, observer_clock, "
                    "repeater_clock, auto_crafter, dropper_elevator, flying_machine, "
                    "piston_door_3x3, storage_factory, logic gates). Runs the redstone "
                    "validator (signal decay, piston push limits, quasi-connectivity, "
                    "support integrity, cross-talk) and returns structured diagnostics "
                    "with repair suggestions. Exports .litematic/.schem/preview.",
     "inputSchema": {"type": "object",
                     "properties": {"machine": {"type": "string"},
                                    "params": {"type": "object"},
                                    "facing": {"type": "string",
                                               "enum": ["north", "east", "south", "west"],
                                               "default": "north"},
                                    "out_dir": {"type": "string"}},
                     "required": ["machine"]}},
    {"name": "validate_redstone",
     "description": "Run the redstone rule-checker (Rules A-E) over an existing "
                    ".schem/.litematic and return errors/warnings with fix suggestions.",
     "inputSchema": {"type": "object",
                     "properties": {"path": {"type": "string"}},
                     "required": ["path"]}},
    {"name": "redstone_knowledge",
     "description": "The redstone fundamentals mcforge simulates with (signal rules, "
                    "delays, sorter filter math, piston limits, quasi-connectivity).",
     "inputSchema": {"type": "object", "properties": {}}},
    {"name": "validate_file",
     "description": "Validate an existing .schem/.litematic file and return "
                    "the blockstate/floating/clearance report summary.",
     "inputSchema": {"type": "object",
                     "properties": {"path": {"type": "string"}},
                     "required": ["path"]}},
    {"name": "place",
     "description": "Place a build file into a live dedicated server over local "
                    "RCON. Dry-run by default (returns the command plan). Real "
                    "placement requires dry_run=false and confirm=true, and "
                    "MCFORGE_RCON_PASSWORD set in this server's environment.",
     "inputSchema": {"type": "object",
                     "properties": {"path": {"type": "string"},
                                    "at_player": {"type": "string"},
                                    "at": {"type": "string",
                                           "description": "absolute anchor x,y,z"},
                                    "dx": {"type": "integer", "default": 0},
                                    "dy": {"type": "integer", "default": 0},
                                    "dz": {"type": "integer", "default": 0},
                                    "clear": {"type": "boolean", "default": False},
                                    "dry_run": {"type": "boolean", "default": True},
                                    "confirm": {"type": "boolean", "default": False},
                                    "host": {"type": "string"},
                                    "port": {"type": "integer"}},
                     "required": ["path"]}},
]


def _summary(canvas, stem: str, out_dir: Path) -> Dict[str, object]:
    from . import export_litematic, export_schem, render_contact_sheet, validate

    out_dir.mkdir(parents=True, exist_ok=True)
    files = {
        "litematic": export_litematic(canvas, out_dir / f"{stem}.litematic", name=stem),
        "schem": export_schem(canvas, out_dir / f"{stem}.schem", name=stem),
        "preview": render_contact_sheet(canvas, out_dir / f"{stem}_preview.png"),
    }
    report = validate(canvas)
    v = report["blockstate_validity"]
    return {
        "stem": stem,
        "blocks": report["total_blocks"],
        "materials": report["unique_materials"],
        "validity_ratio": v["validity_ratio"],
        "invalid_blocks": v["invalid_blocks"],
        "floating_clusters": sum(r["floating_clusters"]
                                  for r in report["regions"].values()),
        "files": files,
    }


class McpServer:
    """JSON-RPC dispatch for the subset of MCP mcforge needs."""

    def __init__(self, default_out: str = "mcforge-out"):
        self.default_out = Path(default_out)

    # -- transport ---------------------------------------------------------
    def handle(self, msg: Dict) -> Optional[Dict]:
        method = msg.get("method", "")
        msg_id = msg.get("id")
        params = msg.get("params") or {}
        if msg_id is None:  # notification (e.g. initialized) -> no reply
            return None
        try:
            if method == "initialize":
                result = {
                    "protocolVersion": params.get("protocolVersion", PROTOCOL_VERSION),
                    "capabilities": {"tools": {}},
                    "serverInfo": SERVER_INFO,
                }
            elif method == "ping":
                result = {}
            elif method == "tools/list":
                result = {"tools": TOOLS}
            elif method == "tools/call":
                result = self._call_tool(params.get("name", ""),
                                         params.get("arguments") or {})
            else:
                return {"jsonrpc": "2.0", "id": msg_id,
                        "error": {"code": -32601, "message": f"unknown method {method!r}"}}
        except Exception as exc:  # tool failures become isError results
            result = {"content": [{"type": "text",
                                   "text": f"error: {exc}"}], "isError": True}
            return {"jsonrpc": "2.0", "id": msg_id, "result": result}
        return {"jsonrpc": "2.0", "id": msg_id, "result": result}

    def run(self, instream=None, outstream=None) -> None:
        instream = instream or sys.stdin
        outstream = outstream or sys.stdout
        for line in instream:
            line = line.strip()
            if not line:
                continue
            try:
                msg = json.loads(line)
            except ValueError:
                continue
            resp = self.handle(msg)
            if resp is not None:
                outstream.write(json.dumps(resp) + "\n")
                outstream.flush()

    # -- tools -------------------------------------------------------------
    def _out_dir(self, args: Dict) -> Path:
        return Path(args.get("out_dir") or self.default_out)

    def _call_tool(self, name: str, args: Dict) -> Dict:
        payload = self._dispatch_tool(name, args)
        return {"content": [{"type": "text", "text": json.dumps(payload, indent=2)}]}

    def _dispatch_tool(self, name: str, args: Dict) -> Dict:
        from .core.palette import FAMILIES
        from .presets import PRESETS, build_preset

        if name == "list_presets":
            return {"presets": sorted(PRESETS), "families": sorted(FAMILIES)}
        if name == "build_preset":
            preset = args["preset"]
            if preset not in PRESETS:
                raise ValueError(f"unknown preset {preset!r}; known: {sorted(PRESETS)}")
            seed = int(args.get("seed", 42))
            canvas = build_preset(
                preset, seed=seed,
                family_name=args.get("family") or _PRESET_FAMILIES.get(
                    preset, "UNSTABLE_CASTLE"))
            return _summary(canvas, f"{preset}_seed{seed}", self._out_dir(args))
        if name == "build_script":
            from .script import build_from_script, load_script
            canvas, meta = build_from_script(load_script(args["path"]))
            return _summary(canvas, str(meta.get("name", "script")), self._out_dir(args))
        if name == "build_image":
            from .image_build import build_from_image
            from .knowledge import KnowledgeBase
            from .research import research as research_subject_fn
            mode = args.get("mode", "statue")
            subject = args.get("subject")
            kb = KnowledgeBase()
            brief = None
            if subject:
                hit = kb.get(subject)
                brief = kb.to_brief(hit) if hit is not None else None
                if args.get("research") and brief is None:
                    brief = research_subject_fn(subject, kb=kb)
                if args.get("source_type"):
                    kb.learn({"subject": subject, "source_type": args["source_type"]})
                    kb.save()
            sym = args.get("symmetry", "auto")
            symmetry = True if sym == "yes" else False if sym == "no" else "auto"
            canvas = build_from_image(
                args["path"], mode=mode, height=int(args.get("height", 48)),
                depth_mode=args.get("depth_mode", "combined"),
                back_factor=float(args.get("back_factor", 0.65)),
                dither=bool(args.get("dither", False)),
                hollow=bool(args.get("hollow", False)),
                brief=brief, symmetry=symmetry,
                support=bool(args.get("support", True)))
            if subject and args.get("learn"):
                kb.record_build(subject, f"image {mode} via MCP")
                kb.save()
            stem = f"{Path(args['path']).stem}_{mode}"
            return _summary(canvas, stem, self._out_dir(args))
        if name == "research_subject":
            from .knowledge import KnowledgeBase
            from .research import research as research_subject_fn
            kb = KnowledgeBase()
            return research_subject_fn(args["subject"], kb=kb,
                                       online=bool(args.get("online", True)))
        if name == "knowledge_list":
            from .knowledge import KnowledgeBase
            return {"subjects": KnowledgeBase().list_subjects()}
        if name == "knowledge_get":
            from .knowledge import KnowledgeBase
            entry = KnowledgeBase().get(args["subject"])
            return entry if entry is not None else {"subject": args["subject"], "known": False}
        if name == "ask_questions":
            subject = args.get("subject")
            return {
                "when": "Before building from an image, ask the user these questions.",
                "questions": [
                    {"id": "subject", "question": "What is it called? What does the image depict?",
                     "suggested": subject or None},
                    {"id": "source_type", "question": "What kind of image is it?",
                     "options": ["photo — photo of a real place/thing (will research materials/proportions)",
                                 "minecraft — Minecraft build screenshot (matched block-for-block, no research)",
                                 "drawing — drawing/render (style-driven)",
                                 "custom — custom statue/character design (no research; symmetry/support friendly)"],
                     "suggested": "photo"},
                    {"id": "research", "question": "Research the subject online for its real materials and dimensions?",
                     "suggested": bool(subject)},
                    {"id": "symmetry", "question": "Is it symmetric left-right, or should that be auto-detected?",
                     "options": ["auto", "yes", "no"], "suggested": "auto"},
                    {"id": "support", "question": "Add support pillars under overhangs so nothing floats?",
                     "suggested": True},
                    {"id": "height", "question": "Build height in blocks?", "suggested": 48},
                ],
            }
        if name == "build_redstone":
            from .redstone import build_machine, machine_notes, validate_redstone
            params = args.get("params") or {}
            facing = args.get("facing", "north")
            canvas = build_machine(args["machine"], params, facing=facing)
            report = validate_redstone(canvas)
            summary = _summary(canvas, f"{args['machine']}_{facing}", self._out_dir(args))
            summary["redstone"] = {k: report[k] for k in
                                   ("redstone_blocks", "wire_cells", "powered_wire_cells",
                                    "pistons_checked", "error_count", "warning_count")}
            summary["redstone_errors"] = report["errors"]
            summary["redstone_warnings"] = report["warnings"]
            summary["notes"] = machine_notes(args["machine"], params)
            return summary
        if name == "validate_redstone":
            from .place import load_canvas
            from .redstone import validate_redstone as _validate_redstone
            report = _validate_redstone(load_canvas(args["path"]))
            return {k: report[k] for k in
                    ("redstone_blocks", "wire_cells", "powered_wire_cells",
                     "pistons_checked", "errors", "warnings", "error_count", "warning_count")}
        if name == "redstone_knowledge":
            from .redstone import KNOWLEDGE, MACHINES
            return {"knowledge": KNOWLEDGE,
                    "machines": {k: v["desc"] for k, v in sorted(MACHINES.items())}}
        if name == "validate_file":
            from .core.validator import validate as _validate
            from .place import load_canvas
            report = _validate(load_canvas(args["path"]))
            v = report["blockstate_validity"]
            return {"blocks": report["total_blocks"],
                    "materials": report["materials"],
                    "validity_ratio": v["validity_ratio"],
                    "invalid_blocks": v["invalid_blocks"],
                    "violations_sample": v["violations_sample"][:5],
                    "floating_clusters": sum(r["floating_clusters"]
                                              for r in report["regions"].values())}
        if name == "place":
            return self._tool_place(args)
        raise ValueError(f"unknown tool {name!r}")

    def _tool_place(self, args: Dict) -> Dict:
        from .place import build_commands, canvas_blocks, load_canvas
        from .place import place_commands, summarize

        dry_run = bool(args.get("dry_run", True))
        confirm = bool(args.get("confirm", False))
        if not dry_run and not confirm:
            raise ValueError("refusing to place without confirm=true "
                             "(set dry_run=true to preview the plan)")
        at = None
        if args.get("at"):
            at = [int(v) for v in str(args["at"]).split(",")]
        blocks = canvas_blocks(load_canvas(args["path"]))
        commands = build_commands(
            blocks, at_player=args.get("at_player"), at=at,
            offset=(int(args.get("dx", 0)), int(args.get("dy", 0)),
                    int(args.get("dz", 0))),
            clear=bool(args.get("clear", False)))
        summary = summarize(blocks, commands)
        if dry_run:
            return {"dry_run": True, "summary": summary,
                    "sample_commands": commands[:10]}
        password = os.environ.get("MCFORGE_RCON_PASSWORD")
        if not password:
            raise ValueError("MCFORGE_RCON_PASSWORD is not set in the MCP "
                             "server environment; cannot place for real")
        stats = place_commands(
            commands,
            host=args.get("host") or os.environ.get("MCFORGE_RCON_HOST", "127.0.0.1"),
            port=int(args.get("port") or os.environ.get("MCFORGE_RCON_PORT", "25575")),
            password=password)
        return {"dry_run": False, "summary": summary, "result": stats}


def main() -> int:
    McpServer().run()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
