# Verification

The supplied `KIts.zip` is the only loadout source. `import-report.json` records its
SHA256 and each selected kit's source member SHA256, typed-NBT preservation and warnings.
No matching kit may fail silently. World generation aborts if a selected kit is rejected.

`validate_war.py` independently reads all 1,024 saved Anvil chunks and reconstructs
**every reset voxel** from the generated fill/setblock commands; compares all reset
blocks including air, checks command budgets/function references, lobby exclusion,
teleport floor/headroom, source kit equality and schematic version.

`smoke_war.py` is the real Fabric 26.2/VexBot integration test. It opens the generated
world, compiles functions and item components, exercises native VexBot kit loading,
exact imported gear, player selection triggers, all TP entrypoints, two-team combat,
wave controls, cleanup and a full scheduled reset. Its `server-verification.json` is
created **only after success**. Missing/failed runtime result is not proof of success.

In-client aesthetics, AI skill, every third-party custom item power and every possible
combat interaction aren't verified. No WorldEdit binary is bundled; schematic is Sponge
v3/DataVersion4903. Do not claim this original map is the real creators' save.

## Completed run — supplied archive

**PASS**, real GitHub Actions run:
https://github.com/serbery41-del/get-orbital-strike-every-30-seconds/actions/runs/48985255319

Tested implementation commit: `e5a3ff6bb358fbc367a137812875a26bc82c30d6`.
Fabric Loader 0.19.5, Fabric API 0.161.1+26.2, VexBot 3.3.0+mc26.2, Java 25.

- Four importer regression tests passed (slots, multiline books, typed NBT, fail-closed fields).
- All 1,024 saved chunks read back; **58,720,256 reset voxels** match saved blocks exactly.
- All **14,973 functions** compiled on the real 26.2 server; no recorded parser errors.
- All 161 selected kit sources imported; all priority names found; zero rejected kits.
- Native `/vexbot givekit war_spoke99accuracy` worked. Exact component predicates passed
  for named/enchantmented sword, fully stocked nested shulker, boots, custom-data offhand
  Totem and charged ender-chest crossbow. Datapack hero kits also matched source items.
- First-join initialization, kit selection triggers, spectator-to-deploy, all five TP
  functions and cooldowns passed. Both the physical gold side pad and stone button worked.
- Both bot factions equipped their source kits; all ten actors were present. Stop removed
  them; wave mode advanced to wave two after one side was eliminated.
- Public reset completed after deliberately changing three map zones. Restored probes
  matched the original saved blocks. A lobby marker survived unchanged, proving exclusion.
  Dropped item and end-crystal cleanup passed.

The supplied ZIP's `Reports/server-verification.json` records the exact source archive
and generated datapack SHA256 values. The locally delivered datapack was independently
hashed and matched that tested CI datapack **exactly**. The save is a pristine generated
world, not the destructive test copy. Reports are intentionally separate from any claim
of in-client graphical verification or perfect AI behavior.
