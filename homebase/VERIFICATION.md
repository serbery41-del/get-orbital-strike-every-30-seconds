# Verification status

Initial status: source implemented; CI build/runtime verification pending.

## Automated checks authored

`CoreTest`: geometry, rotations/bounds, overlap, original example package decoding, ZIP traversal/absolute paths, symlink entries, executable entries, compression bombs, entry-count limit, missing manifests, malformed/oversized schematics, journal roundtrip/duplicates, missing/empty prerequisite, invalid coordinates, YAML aliases, invalid IDs/missing structure.

`smoke_paper.py`: downloads a real Paper 1.21.11 build on CI, verifies checksum when provided, starts the actual plugin without the external prerequisite, checks operational commands fail closed, stops/restarts cleanly, and verifies no structure instance or placeholder archive was created. Records exact build/hash in verification.json.

## Not yet runtime verified

Successful installation/reset/rollback in a live world, Citizens spawning/navigation/combat/waves/rewards, multi-user inventories and permission changes, protection-plugin integration, full destructive-event coverage, load testing, crash-injection testing, client visual testing. The author's large private map archive has not been downloaded/opened; its format is unknown. No production-ready claim.

No dummy `all maps in one.zip` is used to unlock the plugin in CI. Automated positive prerequisite tests are intentionally not a substitute for a real owner-supplied archive.
