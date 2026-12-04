# Null Arena implementation plan

This project is an independent server-side mod for vanilla clients, not a new mode or release of Orbital TNT Cannon Survival. Custom items and guardians must use vanilla-compatible representations. The current code is a development slice; selected features have been tested on a disposable server, but the overall mod is incomplete.

## Intended requirements

- Require VexBot, Orbital+, and Unstable Generation artifacts. Hard dependencies are pinned to the versions whose official metadata was inspected; verify server/client support and API behavior before release. Do not claim their integration is implemented. Do not redistribute their JARs.
- Suppress join and leave announcements in chat, including bots; preserve server logs. Vanilla translation-key filtering is implemented, but other mods may send different messages and require separate handling.
- Orbital Pearl: long-range high arc, server-owned trajectory and collision, bounded temporary entity-ticking tickets, safe landing and cooldown, cleanup on timeout, logout, death, dimension change and server stop.
- Totem: carry anywhere in the player inventory; 20 owner-associated guards by default, configurable to a strict maximum of 150; a bounded global spawn queue and entity cap. Removing every marked totem removes guards and cancels queued slots.
- Totem pop: when the actual Totem of Null saves its holder from fatal damage, remove or kill only the guardians linked to that holder, cancel their queued spawns, and prevent regeneration from that consumed totem. Ensure a pop triggers exactly once. Decide and test event ordering with Orbital+'s existing Null totem behavior so it does not kill unrelated real players or create duplicate effects.
- Guard AI: defend against valid attackers and assist against valid targets the owner attacks, respecting teams, friendly fire and PvP settings. Share bounded threat scans. If the owner is in danger, guards use splash healing and turtle master potions from a per-owner shared cooldown and rate-limited supply; choose landing positions and avoid splashing enemies where feasible. Account for turtle master slowness. No repeated per-guard per-tick throwing.
- `/null landmark spawn` uses the provided full above-ground capital template with blue substitutions. It deliberately clears or replaces its entire volume, as requested; it does not register a capturable arena yet. Placement is bounded per tick and gives a destructive warning. Use a licensed user-provided template for an exact build, otherwise make an original recreation. Operator controls include status, remove and capture inspection; persist ownership and construction state safely across restart.
- VexBot agents assess, navigate to, capture and defend landmarks using verified integrations, with timeout/backoff and combat fallback. Do not claim this works until tested with a real compatible VexBot.
- Anvil cannon: a special fishing rod releases 45 visible damaging, gravity-affected anvils in a rotating circle, as a nuke-like barrage. Keep ordinary rods and Orbital+ rods unaffected. Decide whether activation should be on aim-and-use or cast-and-reel; current prototype implements aim-and-use, not bobber targeting. Bound work across ticks and test placement, damage, falling behavior, chunk tracking and mod interactions.
- Persist configuration and landmark state; validate on load and command use. Restrict world-changing controls to administrators. Add server/client, multiplayer and performance tests before releasing.

## Decisions still needed

1. The user selected a compact, modified blue Overworld capital and aim-at-the-target rod activation. Initial structure prototypes exist, but are not registered as capturable landmarks and the machine is not yet linked to the rod.
2. Should a totem pop remove only the holder's guards? The safe default above says yes, and will never kill unrelated players.
