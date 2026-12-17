# Homebase — independent Paper encounter prototype 0.2.0

**Not the commercial Homebase plugin and not affiliated with homebasemc.com.** Original source. This is an early implementation, **not a production-ready replacement for all 161 advertised modules**. Back up your world and use a disposable test server first.

## Requirements / installation

- Paper **1.21.11**, Java **21**. No Fabric, Spigot, or future-version compatibility claim.
- Put `homebase-0.2.0.jar` in `plugins/` and start once to create configuration/directories.
- Supply your own external prerequisite at exactly:

  ```text
  plugins/Homebase/maps/all maps in one.zip
  ```

  The plugin checks only file metadata (regular, non-empty, not a symlink). This is **not** an integrity, licence, identity, or compatibility check. The archive is not distributed, downloaded, opened, extracted, or installed by this project. It is excluded from normal ZIP scans. Its contents and internal map format are unknown.
- Without that file the plugin loads an explanatory, locked control panel; operational commands/modules remain locked. After supplying it, restart or wait up to five seconds for the metadata check.
- Put **separate supported schema-1 map packages**, such as the original examples, in the same maps directory. The large prerequisite is not itself a supported schema-1 package.
- Optional: install a compatible **Citizens** release for Paper 1.21.11. Only Citizens' documented API is used; no Citizens binaries are bundled. Compatibility of actual NPC spawning/combat is experimental and requires runtime testing with your Citizens build.
- `/homebase`, Maps, Refresh, select a package, choose location/world/rotation/policy, Preview, Install, Confirm. Installation never happens on library refresh.
- To activate a defended map, open Installed encounters and Activate defenders. Defenders require loaded chunks and safe spawns. Enter the region in Survival to participate. Clear wave 1 before wave 2.

> Download a map and put the `.zip` in `plugins/Homebase/maps` on your server to have that structure in your server. Some of the structures come with bots defending them!

This instruction applies to **the documented package format**, not arbitrary world-save ZIPs.

## Implemented source features

- Seven real module switches: Maps, Bots, Combat, Items, Kits, Teams, Staff. Not dozens of placeholder toggles.
- Admin-only native dialog screens, owner-bound expiring callbacks, rechecked permissions, frozen placement confirmation, four concurrent bounded particle previews, paginated map/instance lists.
- Async secure ZIP scans and schematic decoding; bounded ZIP/NBT input; duplicate IDs disabled; immutable installed package snapshots and hashes.
- Sponge v3 **block-only subset** reader, 0/90/180/270 rotations including directional block data, matching transformed entry/spectator/spawn coordinates and encounter bounds.
- One placement at a time; async sequential chunk loading; chunk tickets; bounded block preflight and mutation; persisted baseline before editing; cancellation with incremental reversal; overlap, border, height, occupied-region and collision checks.
- REJECT/PRESERVE/REPLACE policies; reset and conservative rollback. Tile entities/containers are deliberately refused. No silent deletion of their inventories or text.
- Installed instances persist independently from the source library. Interrupted operations/encounters become ERROR on restart, not automatically re-pasted or rewarded.
- Experimental Citizens player-NPC adapter; melee/archer/heavy/captain roles; reaction/strafe difficulty, fair reach/LOS, bounded chase, return-home navigation, consecutive waves, timeout, no block editing, no NPC loot, completion ledger before weighted rewards.
- Kits preserve the native serialized item data from 41 inventory/armor/offhand slots; preview before destructive application, blocked in combat. Ender chest unchanged.
- PvP combat tags and command-teleport block; combat logout audit only; plugin-owned scoreboard teams and same-team friendly-fire prevention; banned item use/crafting/bow/melee checks; staff announcements and audit log.

## Important limitations / safety

- **Unverified map/encounter gameplay is experimental.** See VERIFICATION.md for exactly which checks actually ran.
- No advanced mace, shield-timing, healing, crit or pearl AI. No claim that NPCs fight like skilled humans. Heavy/captain use the same melee controller with configured stats/equipment.
- No WorldEdit, recipe editor, enchantment caps, homes/TPA, nine SMP modes, anti-cheat, vanish system, full moderation suite or player-authored teams UI. Those are not advertised as implemented.
- WorldGuard detected → structure operations **fail closed**. A WorldGuard adapter is not implemented. Other protection plugins need to cancel `StructureAuthorizeEvent`; they are **not automatically supported**.
- Map packages cannot run commands, install plugins, load custom entities, or carry arbitrary block entity NBT. Custom data/enchantment reward definitions are not yet supported; captured player kits do preserve native item data.
- Reset/rollback refuse players inside the region rather than teleporting them to an unverified location. Move them out first. Players cannot enter regions during editing/error recovery.
- Rollback only accepts blocks matching the saved pre/post-install states, otherwise it refuses to overwrite later edits. A durable baseline covers the entire accepted region. Reversal of a failed operation is also conflict-checked.
- Physics, player editing, pistons, liquids and common explosion/entity mutations are blocked in INSTALLING/RESETTING/ERROR regions. This is not a full transaction against arbitrary world-editing third-party plugins. Block-state-only recovery does not restore entity state, ticks, fluids in adjacent chunks, biomes or tile entities.
- A damaged instance directory blocks new world edits until the administrator repairs it. Never delete recovery files without inspecting/backing up the region.
- Completion is **at-most-once**: terminal state saved before rewards. A crash may lose rewards; it must not duplicate them. Only online, eligible players still in the region receive rewards. Overflow is not queued. Make inventory space.
- Server restart stops active NPC encounters into ERROR; inspect then rollback/reinstall. No silent wave resume. In-memory Citizens registry avoids saving NPCs into Citizens' persistent registry.
- The external archive's removal blocks new operations and stops encounters; it does not intentionally interrupt the placement engine's safe recovery.
- Display name/message prefix are configurable. Commands/permission namespace are centralized in `Names.java` and `plugin.yml` and require a rebuild to rename. No unsafe runtime command-map edits.

## Commands / permissions

Root access requires `homebase.admin` (default op); action-specific permissions are also checked. Children: `homebase.maps`, `.bots`, `.kits`, `.modules`, `.staff`. `homebase.exempt` defaults **false**, including for operators, and excludes players from bot targeting.

```text
/homebase                         control panel (also /hb)
/homebase status                  diagnostic status; works while locked
/homebase maps refresh            async scan, no world changes
/homebase cancel                  cancel placement and reverse applied blocks if safe
/homebase kit save <name>          capture your 41-slot loadout
/homebase kit give <name> confirm  REPLACES current loadout
/homebase team <name|leave>        join/create a plugin-owned scoreboard team
/homebase announce <message>      staff announcement, max 200 characters
```

All operational commands require the external prerequisite. Numeric/list settings are edited in `config.yml` followed by a restart. Do not use Bukkit `/reload` on a production server.

## Build / examples

```sh
python3 homebase/scripts/make_examples.py
mvn -B -f homebase/pom.xml verify
```

JAR: `homebase/target/homebase-0.2.0.jar`. Requires Maven 3.9+ / Java 21 and Maven Central + Paper's repository. Paper's API is a snapshot; dependency coordinates and build-plugin versions are declared, but byte-identical future snapshot resolution is not guaranteed.

Original examples: `examples/training-court.zip` (no defenders), `examples/void-citadel.zip` (two waves, three defenders, weighted emerald/diamond completion loot). Generated from original geometry, not from the user's archive.

GitHub workflow `.github/workflows/homebase.yml` compiles, runs regression tests and a disposable real Paper startup/locked-prerequisite smoke test, then uploads JAR/bundle/test reports as an artifact. No public GitHub Release is created automatically.

## Native dialog revision

The control panel is now built from Minecraft's **native dialogs**, not inventory menus. Action details appear as tooltips; information cards are readable dialog bodies. Buttons have owner-bound, expiring, single-use callbacks and main-thread permission checks. Escape closes the screen. Kit item previews do not move inventory items.

New **Pearl cannon rules** dialog: allow/block at runtime, persists across restart. Config: `combat.allow-pearl-cannons: true` (default preserves vanilla), `combat.blocked-pearl-speed-cap: 3.0` blocks/tick fallback while blocked. The Combat module and external archive prerequisite must be active. BLOCKED removes ender pearls in a priming blast radius (2 × explosive radius + 1, capped at 64 blocks) and within `combat.pearl-blast-exclusion-radius` (default 16) of entity/block explosion events. This can remove ordinary pearls thrown near an explosion too, even behind walls. Throws outside these zones and TNT explosions themselves are not disabled. Paper 1.21.11 does not emit its explosion knockback event for non-living pearls, so this does not rely on that unsuitable event. Already-fast loaded pearls are removed without refunds. Elevated custom-plugin throws or unusually fast legitimate throws can also exceed the cap. Cross-world/inactive-chunk cannons and third-party velocity setters require live testing; this is not a universal cannon detector.

**SMP scope correction:** all nine original Homebase modes are still missing. Their exact roster/full rules are not available in the readable public page; the dialog explicitly shows this as unfinished status instead of nonfunctional switches. Strength's weapon/passive/ultimate details are also unspecified. This revision does not claim those requested modes were delivered.
