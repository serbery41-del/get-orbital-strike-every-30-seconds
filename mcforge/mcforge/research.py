"""Subject research for image builds: learn what a thing is made of.

Given a subject name ("Statue of Liberty", "Eiffel Tower", ...), research
pulls the top Wikipedia article, extracts the facts that matter for a
Minecraft build — kind, dimensions, materials (mapped to block palettes),
distinctive features — and returns a *brief*. Briefs are merged into the
knowledge base (knowledge.py) so the next build of the same subject starts
informed. Everything degrades gracefully offline: no network -> empty brief
with a note, and the builder falls back to pure image inspection.

The text->brief step (`brief_from_text`) is pure and unit-tested with
fixtures; only `fetch_wikipedia` touches the network.
"""

from __future__ import annotations

import json
import re
import urllib.parse
import urllib.request
from typing import List, Optional

# (keywords searched in subject text, Minecraft blocks, weight)
MATERIAL_KEYWORDS = [
    (("marble",), ["quartz_block", "smooth_quartz", "calcite"], 3.0),
    (("granite",), ["polished_granite", "granite"], 3.0),
    (("limestone",), ["calcite", "smooth_stone"], 2.5),
    (("sandstone",), ["sandstone", "smooth_sandstone", "chiseled_sandstone"], 3.0),
    (("oxidized copper", "verdigris", "patina"), ["oxidized_copper", "oxidized_cut_copper"], 3.0),
    (("copper",), ["copper_block", "cut_copper", "oxidized_copper"], 2.5),
    (("bronze",), ["copper_block", "cut_copper"], 2.5),
    (("gold", "gilded"), ["gold_block", "raw_gold_block"], 2.0),
    (("iron", "steel"), ["iron_block", "raw_iron_block"], 2.0),
    (("brick",), ["bricks", "brick_stairs", "brick_slab"], 2.5),
    (("slate",), ["deepslate_tiles", "polished_deepslate", "tuff"], 2.0),
    (("obsidian",), ["obsidian", "crying_obsidian"], 2.5),
    (("ivory", "bone"), ["bone_block"], 2.0),
    (("emerald",), ["emerald_block"], 2.0),
    (("glass",), ["glass", "tinted_glass"], 1.5),
    (("thatch", "straw"), ["hay_block"], 2.0),
    (("oak",), ["oak_planks", "oak_log", "stripped_oak_log"], 2.0),
    (("pine",), ["spruce_planks", "spruce_log"], 2.0),
    (("cedar", "redwood"), ["spruce_planks", "dark_oak_planks"], 2.0),
    (("teak", "mahogany"), ["dark_oak_planks", "jungle_planks"], 2.0),
    (("bamboo",), ["bamboo_block"], 2.0),
    (("concrete",), ["gray_concrete", "white_concrete", "light_gray_concrete"], 2.0),
    (("travertine",), ["calcite", "smooth_stone"], 2.0),
    (("basalt",), ["basalt", "polished_basalt"], 2.5),
    (("volcanic",), ["basalt", "blackstone", "magma_block"], 2.0),
    (("snow", "ice"), ["snow_block", "ice", "packed_ice"], 1.5),
]

KIND_KEYWORDS = [
    (("statue", "monument", "sculpture", "effigy"), "statue"),
    (("lighthouse",), "lighthouse"),
    (("tower", "spire", "skyscraper"), "tower"),
    (("bridge",), "bridge"),
    (("cathedral", "church", "mosque", "temple", "synagogue"), "sacred_building"),
    (("castle", "fortress", "citadel"), "castle"),
    (("palace",), "palace"),
    (("house", "cottage", "cabin", "villa"), "house"),
    (("character", "mascot", "robot", "creature", "dragon"), "character"),
]

FEATURE_KEYWORDS = [
    "dome", "spire", "torch", "crown", "columns", "colonnade", "arch", "arches",
    "bridge", "beacon", "lighthouse", "waterfall", "moat", "drawbridge", "gatehouse",
    "bell", "clock", "stained glass", "rose window", "buttress", "minaret", "minarets",
    "pyramid", "obelisk", "lattice", "truss", "cantilever", "suspension cables",
    "waterwheel", "windmill sails", "sails", "chimneys", "smokestacks", "antenna",
    "balcony", "terrace", "courtyard", "reflecting pool", "fountain", "heliport",
]

_DIM_PATTERNS = [
    ("height_m", re.compile(r"(\d+(?:\.\d+)?)\s*(?:metres|meters|m)\s+(?:tall|high|in height)", re.I)),
    ("length_m", re.compile(r"(\d+(?:\.\d+)?)\s*(?:metres|meters|m)\s+long", re.I)),
    ("width_m", re.compile(r"(\d+(?:\.\d+)?)\s*(?:metres|meters|m)\s+(?:wide|across)", re.I)),
    ("height_m", re.compile(r"(\d+(?:\.\d+)?)\s*(?:feet|ft)[\s,]+(?:tall|high|in height)", re.I)),
]


def _kind_of(text_low: str) -> str:
    for words, kind in KIND_KEYWORDS:
        if any(w in text_low for w in words):
            return kind
    return "subject"


def _materials_of(text_low: str) -> List[dict]:
    out = []
    for words, blocks, weight in MATERIAL_KEYWORDS:
        hits = [w for w in words if w in text_low]
        if hits:
            out.append({"keyword": hits[0], "blocks": blocks, "weight": weight})
    return sorted(out, key=lambda m: -m["weight"])


def _dimensions_of(text: str) -> dict:
    dims = {}
    for key, pat in _DIM_PATTERNS:
        if key in dims:
            continue
        m = pat.search(text)
        if m:
            v = float(m.group(1))
            if "feet" in m.group(0).lower() or m.group(0).lower().rstrip().endswith(("ft", "feet")):
                v = round(v * 0.3048, 1)
            dims[key] = v
    return dims


def brief_from_text(subject: str, text: str, source: str = "text") -> dict:
    """Pure text -> brief mapping (no network)."""
    low = (subject + " " + (text or "")).lower()
    features = [f for f in FEATURE_KEYWORDS if f in low]
    return {
        "subject": subject,
        "kind": _kind_of(low),
        "materials": _materials_of(low),
        "dimensions": _dimensions_of(text or ""),
        "features": features,
        "source": source,
        "from_knowledge": False,
    }


def fetch_wikipedia(subject: str, timeout: float = 12.0) -> Optional[str]:
    """Top Wikipedia article extract for the subject, or None offline/blocked."""
    q = urllib.parse.urlencode({
        "action": "query", "generator": "search", "gsrsearch": subject, "gsrlimit": 1,
        "prop": "extracts", "explaintext": 1, "format": "json", "formatversion": "2",
    })
    req = urllib.request.Request(
        f"https://en.wikipedia.org/w/api.php?{q}",
        headers={"User-Agent": "mcforge/1.0 (educational voxel builder; research)"})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            data = json.load(r)
        pages = data.get("query", {}).get("pages", [])
        if pages:
            return (pages[0].get("extract") or "")[:30000]
    except Exception:
        return None
    return None


def research(subject: str, kb=None, *, online: bool = True, learn: bool = True) -> dict:
    """Full pipeline: KB hit -> online research -> brief (optionally learned)."""
    if kb is not None:
        hit = kb.get(subject)
        if hit is not None:
            brief = kb.to_brief(hit)
            brief["source"] = "knowledge_base"
            return brief
    text = fetch_wikipedia(subject) if online else None
    if text:
        brief = brief_from_text(subject, text, source="wikipedia")
        brief["sources"] = [f"Wikipedia: {subject}"]
    else:
        brief = brief_from_text(subject, "", source="offline")
        brief["notes"] = ["no online source reached; brief from subject name only"]
    if learn and kb is not None:
        kb.learn({
            "subject": brief["subject"], "kind": brief["kind"],
            "materials": brief["materials"], "dimensions": brief["dimensions"],
            "features": brief["features"], "sources": brief.get("sources", []),
            "notes": brief.get("notes", []),
        })
        kb.save()
    return brief


def preferred_blocks(brief: Optional[dict]) -> List[str]:
    """Flattened, weight-ordered preferred block palette from a brief."""
    if not brief:
        return []
    out: List[str] = []
    for m in brief.get("materials", []):
        for b in m.get("blocks", []):
            if b not in out:
                out.append(b)
    return out


def foundation_block(brief: Optional[dict]) -> Optional[str]:
    blocks = preferred_blocks(brief)
    return blocks[0] if blocks else None
