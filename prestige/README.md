# Prestige + BOB CLIENT — 149 modules (incl. Grim test suite) for Minecraft 26.2 (Fabric)

Prestige is a client-side utility suite for **Minecraft 26.2** built with the
official 26.x Fabric toolchain: unobfuscated Mojang names,
`net.fabricmc.fabric-loom` (no Yarn/mappings line), **Java 25**,
Fabric Loader ≥ 0.20.1 and Fabric API `0.161.2+26.2`.

> **Authorized testing only.** Combat/movement automation is intended for
> singleplayer and private servers you own or have permission to test on.
> Prestige contains **no anti-cheat evasion or bypass functionality** —
> every action is an ordinary, server-visible client action. Using cheats on
> servers that forbid them can get you banned; check the server's rules.


## BOB CLIENT — Grim compatibility & testing suite (in Prestige)

The **BOB CLIENT** testing suite adds 49 client-side analyzers for Grim
AntiCheat compatibility testing on an **authorized private test server**
(Combat Testing, Movement Testing, Packet Diagnostics, Inventory Testing,
Grim Analysis), an automated scenario framework (8 reproducible scenarios
with expected-vs-actual checks and JSON/text reports), a GRIM TEST DASHBOARD,
evidence bundles, and Test Scenarios / Session Reports views in the ClickGUI.
The latency/loss simulators are a transparent test harness: while explicitly
enabled they delay/drop only your own outbound movement packets, and every
affected packet is counted. There is **no anti-cheat evasion or bypass
functionality**, and — because actual Grim violation levels are server-side —
all detection signals are labelled as client-observable proxies (teleport
corrections, disconnects, keepalive/transaction health), never fabricated.
Reports and evidence are written to the mod config folder
(`prestige/reports`, `prestige/evidence`). The mod ships with a logo
(`assets/prestige/icon.png`) and the standard config/profile system.

## Build

Requires JDK 25 (Minecraft 26.2 requires Java 25).

```sh
cd prestige
./gradlew build              # produces build/libs/prestige-1.0.0.jar
./gradlew moduleSmokeTest    # head-less per-module test (all 149 modules)
./gradlew runClient          # dev client
```

The `moduleSmokeTest` task instantiates every module individually, verifies
the 149-module registry and per-category counts, round-trips every setting
through its JSON serializer, toggles each module, calls its tick/HUD hooks
with no client present, and exercises the configuration serializer and every
feature preset. CI (`.github/workflows/prestige-26.2.yml`) runs the full
build plus this test on JDK 25.

**Build status: green.** `./gradlew build moduleSmokeTest` passes on CI
(JDK 25 Temurin, Minecraft 26.2, Loom 1.20-SNAPSHOT, Loader 0.20.1,
Fabric API 0.161.2+26.2). The ClickGUI is branded **BOB MADRID**; built jars
are delivered through the project's Google Drive folder only.

## Use

- **Right Shift** opens the ClickGUI: category tabs, module search, per-module
  settings (click value: left = increase/next, right = decrease/previous),
  keybind capture (“Bind” row on an expanded module) and text entry.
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
