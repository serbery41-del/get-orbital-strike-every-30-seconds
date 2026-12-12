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
