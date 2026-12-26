"""Interactive build-brief questions for image builds.

Before voxelizing, mcforge can ask what the image actually is — a photo of a
real place, a Minecraft screenshot, a drawing, a custom design — because the
right strategy differs: photos get researched for real materials, Minecraft
screenshots get matched block-for-block, custom designs skip research and
lean on symmetry/support. Agents driving mcforge over MCP pass the same
answers as tool parameters instead of answering prompts.
"""

from __future__ import annotations

SOURCE_TYPES = {
    "1": "photo", "photo": "photo", "real": "photo",
    "2": "minecraft", "minecraft": "minecraft", "screenshot": "minecraft", "mc": "minecraft",
    "3": "drawing", "drawing": "drawing", "render": "drawing", "art": "drawing",
    "4": "custom", "custom": "custom", "statue": "custom", "character": "custom",
}


def _ask(ask, prompt: str, default: str = "") -> str:
    try:
        return ask(prompt).strip()
    except EOFError:
        return default


def ask_questions(subject=None, image_path=None, ask=input, say=print) -> dict:
    """Run the question flow. `ask`/`say` are injectable for tests/agents."""
    say("mcforge image build — quick brief first so I build the right thing:")
    if not subject:
        subject = _ask(ask, "What is it called? (subject name, e.g. 'Eiffel Tower' — Enter to skip) ")
    say("What kind of image is this?")
    say("  1) photo of a real place/thing   2) Minecraft build screenshot")
    say("  3) drawing / render              4) custom statue/character design")
    raw = _ask(ask, "Source [1]: ", "1").lower()
    source_type = SOURCE_TYPES.get(raw, "photo")

    research = False
    if source_type == "minecraft":
        say("Minecraft screenshot: I'll match its blocks directly, no research needed.")
    elif subject:
        ans = _ask(ask, f"Research '{subject}' online for its materials/proportions? [Y/n] ", "y").lower()
        research = ans not in ("n", "no")
    else:
        say("No subject name given — skipping research (image inspection only).")

    raw = _ask(ask, "Is it symmetric left-right? [auto/y/n] ", "auto").lower()
    symmetry = True if raw in ("y", "yes") else False if raw in ("n", "no") else "auto"

    raw = _ask(ask, "Add support pillars under overhangs so nothing floats? [Y/n] ", "y").lower()
    support = raw not in ("n", "no")

    raw = _ask(ask, "Build height in blocks [48]: ", "48")
    try:
        height = max(4, int(raw))
    except ValueError:
        height = 48

    return {"subject": subject or None, "source_type": source_type,
            "research": research, "symmetry": symmetry, "support": support,
            "height": height}


def format_answers(answers: dict) -> str:
    lines = [
        f"subject: {answers.get('subject') or '(unnamed)'}",
        f"source: {answers.get('source_type', 'photo')}",
        f"research: {'yes' if answers.get('research') else 'no'}",
        f"symmetry: {answers.get('symmetry', 'auto')}",
        f"support pillars: {'yes' if answers.get('support', True) else 'no'}",
        f"height: {answers.get('height', 48)}",
    ]
    return "\n".join(lines)
