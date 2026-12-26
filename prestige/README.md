# Prestige — 100 modules for Minecraft 26.2 (Fabric)

Prestige is a client-side utility suite for **Minecraft 26.2** built with the
official 26.x Fabric toolchain: unobfuscated Mojang names,
`net.fabricmc.fabric-loom` (no Yarn/mappings line), **Java 25**,
Fabric Loader ≥ 0.20.1 and Fabric API `0.161.2+26.2`.

> **Authorized testing only.** Combat/movement automation is intended for
> singleplayer and private servers you own or have permission to test on.
> Prestige contains **no anti-cheat evasion or bypass functionality** —
> every action is an ordinary, server-visible client action. Using cheats on
> servers that forbid them can get you banned; check the server's rules.


## Build

Requires JDK 25 (Minecraft 26.2 requires Java 25).

```sh
cd prestige
./gradlew build              # produces build/libs/prestige-1.0.0.jar
./gradlew moduleSmokeTest    # head-less per-module test (all 100 modules)
./gradlew runClient          # dev client
```

The `moduleSmokeTest` task instantiates every module individually, verifies
the 100-module registry and per-category counts, round-trips every setting
through its JSON serializer, toggles each module, calls its tick/HUD hooks
with no client present, and exercises the configuration serializer and every
feature preset. CI (`.github/workflows/prestige-26.2.yml`) runs the full
build plus this test on JDK 25.

**Build status: green.** `./gradlew build moduleSmokeTest` passes on CI
(JDK 25 Temurin, Minecraft 26.2, Loom 1.20-SNAPSHOT, Loader 0.20.1,
Fabric API 0.161.2+26.2). Built jars are delivered through the project's Google Drive folder only.

## Use

- **Right Shift** opens the ClickGUI: one draggable dark-glass window per
  category. Left-click toggles a module, right-click expands its settings
  inline (sliders drag; choice values cycle with left/right click), and
  middle-click (or the Keybind row) captures a keybind. Mouse wheel scrolls
  the window under the cursor; ESC/Right Shift closes. The footer offers
  explicit Config Save / Load / Reset (plus automatic saves).
- Module keybinds toggle modules in-game; conflicts are highlighted by the
  Keybind Manager module.
- Chat commands (Command Manager module): `.help`, `.toggle <module>`,
  `.enable/.disable`, `.bind <module> <key>`, `.list [search]`,
  `.friend add|remove|list`, `.enemy ...`, `.waypoint add|remove|list|goto`,
  `.preset <name>`, `.config save|load`, `.gui`, `.search <text>`.
- Configuration persists to `<gameDir>/prestige/config.json` (profiles in
  `profile-1.json` … `profile-5.json`); friends/enemies/waypoints are saved
  with it. Auto-saves periodically and on shutdown.
- Schematic Viewer reads `.litematic` files from `<gameDir>/prestige/schematics/`.

See `CHECKLIST.md` for the module-by-module implementation checklist.

## Notes on this repository

Prestige lives in `prestige/` as a standalone subproject (like `null-arena/`).
The root Orbital Cannon mod and `null-arena/` target older versions and are
unaffected.
