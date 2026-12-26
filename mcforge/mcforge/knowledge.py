"""Persistent subject knowledge base: what mcforge has learned about builds.

Entries are keyed by normalized subject name (aliases included) and hold the
facts the image builder and presets can reuse: subject kind, source type,
material keywords mapped to Minecraft blocks, real-world dimensions,
distinctive features, and provenance. Research (see research.py) writes into
it; image builds read from it and can record what they built, so knowledge
accumulates across runs instead of being re-derived every time.

Storage is a single JSON file (``MCFORGE_KNOWLEDGE`` env var overrides the
path; default ``knowledge.json`` next to this module).
"""

from __future__ import annotations

import json
import os
import re
import time
from pathlib import Path
from typing import Any, Dict, Iterable, List, Optional

VERSION = 1


def normalize(subject: str) -> str:
    return re.sub(r"[^a-z0-9]+", " ", subject.lower()).strip()


def default_path() -> Path:
    env = os.environ.get("MCFORGE_KNOWLEDGE")
    return Path(env) if env else Path(__file__).with_name("knowledge.json")


def _now() -> str:
    return time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())


def _uniq(seq: Iterable[str]) -> List[str]:
    seen, out = set(), []
    for s in seq:
        if s and s not in seen:
            seen.add(s)
            out.append(s)
    return out


class KnowledgeBase:
    def __init__(self, path=None):
        self.path = Path(path) if path else default_path()
        self.data: Dict[str, Any] = {"version": VERSION, "subjects": {}}
        self.load()

    # ------------------------------------------------------------------ io

    def load(self) -> None:
        try:
            raw = json.loads(self.path.read_text(encoding="utf-8"))
            if isinstance(raw, dict) and isinstance(raw.get("subjects"), dict):
                self.data = raw
        except (OSError, ValueError):
            pass  # missing/corrupt KB: start empty, never crash a build over it

    def save(self) -> None:
        self.path.parent.mkdir(parents=True, exist_ok=True)
        tmp = self.path.with_suffix(".json.tmp")
        tmp.write_text(json.dumps(self.data, indent=2, ensure_ascii=False), encoding="utf-8")
        tmp.replace(self.path)

    # ------------------------------------------------------------------ lookups

    def subjects(self) -> Dict[str, dict]:
        return self.data["subjects"]

    def get(self, subject: str) -> Optional[dict]:
        if not subject:
            return None
        key = normalize(subject)
        entry = self.subjects().get(key)
        if entry:
            return entry
        for e in self.subjects().values():
            if key in (normalize(a) for a in e.get("aliases", [])):
                return e
        return None

    def list_subjects(self) -> List[str]:
        return sorted(e.get("subject", k) for k, e in self.subjects().items())

    # ------------------------------------------------------------------ learning

    def learn(self, entry: dict) -> dict:
        """Merge a researched/observed entry into the KB (idempotent-ish)."""
        subject = str(entry.get("subject") or "").strip()
        if not subject:
            raise ValueError("knowledge entry needs a subject")
        key = normalize(subject)
        cur = self.subjects().get(key) or {
            "subject": subject, "aliases": [], "kind": "subject", "source_type": "unknown",
            "materials": [], "dimensions": {}, "features": [], "notes": [], "sources": [],
            "builds": 0, "learned_at": _now(),
        }
        cur["subject"] = subject
        cur["aliases"] = _uniq([*cur.get("aliases", []), *entry.get("aliases", [])])
        if entry.get("kind") and entry["kind"] != "subject":
            cur["kind"] = entry["kind"]
        if entry.get("source_type") and entry["source_type"] != "unknown":
            cur["source_type"] = entry["source_type"]
        by_kw = {m["keyword"]: m for m in cur.get("materials", [])}
        for m in entry.get("materials", []):
            kw = m.get("keyword")
            if not kw:
                continue
            old = by_kw.get(kw)
            if old is None:
                by_kw[kw] = {"keyword": kw, "blocks": list(m.get("blocks", [])), "weight": float(m.get("weight", 1.0))}
            else:
                old["blocks"] = _uniq([*old.get("blocks", []), *m.get("blocks", [])])
                old["weight"] = max(old.get("weight", 0.0), float(m.get("weight", 1.0)))
        cur["materials"] = sorted(by_kw.values(), key=lambda m: -m.get("weight", 0.0))
        for k, v in (entry.get("dimensions") or {}).items():
            cur.setdefault("dimensions", {})[k] = v
        cur["features"] = _uniq([*cur.get("features", []), *entry.get("features", [])])
        cur["notes"] = _uniq([*cur.get("notes", []), *entry.get("notes", [])])[:40]
        cur["sources"] = _uniq([*cur.get("sources", []), *entry.get("sources", [])])
        cur["updated_at"] = _now()
        self.subjects()[key] = cur
        return cur

    def record_build(self, subject: str, note: str = "") -> dict:
        entry = self.get(subject)
        if entry is None:
            entry = self.learn({"subject": subject})
        entry["builds"] = int(entry.get("builds", 0)) + 1
        if note:
            entry["notes"] = _uniq([*entry.get("notes", []), note])[:40]
        entry["updated_at"] = _now()
        return entry

    # ------------------------------------------------------------------ briefs

    @staticmethod
    def to_brief(entry: dict) -> dict:
        """KB entry -> the brief dict the image builder consumes."""
        return {
            "subject": entry.get("subject"),
            "kind": entry.get("kind", "subject"),
            "materials": entry.get("materials", []),
            "dimensions": entry.get("dimensions", {}),
            "features": entry.get("features", []),
            "from_knowledge": True,
        }
