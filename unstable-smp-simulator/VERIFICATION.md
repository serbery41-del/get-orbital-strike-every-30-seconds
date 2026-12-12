# Verification status

## Local static checks

The generator wrote all 1,024 Anvil chunks, modern `level.dat`, 20 stocked chests,
four equipped armor stands, four control signs, all six scheduled sector builders,
and a full-volume Sponge v3 schematic. `validate_world.py` independently reads the
saved region NBT, unpacks block-state arrays and checks every chunk, landmark probes,
all function references and per-batch fill/command bounds.

## Runtime checks

`smoke_server.py` installs a disposable real Fabric **26.2** server with Java **25**,
downloads version-matched Fabric API and VexBot (not redistributed), opens the generated
save, checks landmark blocks, starts a duel and a Law wave, checks bot loadouts, mutates
blocks across the map, then invokes **`/function unstable_sim:rebuild_all`** and verifies
restoration including chest contents. GitHub Actions publishes the world ZIP only if
this test passes. The release's `server-verification.json` records the actual mod
versions used and whether the full public reset passed. A missing result is **not**
proof of runtime success. Read the result before asserting crash-free compatibility.

The tests cannot establish exact replay fidelity to an unsupplied original SMP map,
or guarantee each VexBot combat maneuver, pearl clutch, formation or combo succeeds.
Those are explicitly left to the external bot engine and normal Minecraft physics.
