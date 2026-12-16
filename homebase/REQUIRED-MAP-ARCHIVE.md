# Required external map archive — user requirement

The user identified the existing Drive file **all maps in one.zip** (1,060,938,267 bytes). Only its name, MIME type, ID, and size were retrieved from Drive metadata. Its contents have **not** been downloaded, opened, extracted, sampled, repackaged, or inspected.

Required server location:

```text
plugins/Homebase/maps/all maps in one.zip
```

- Keep this external to the source repository, plugin JAR, examples, and releases.
- No automatic download, public upload, or substitution with a dummy archive.
- `RequiredMapArchive.require` performs a metadata-only regular-file/non-empty check. It rejects a symlink. Presence does not verify identity, integrity, or contents.
- Library refresh and new placement/reset operations invoke this prerequisite check.
- Ordinary ZIP package scanning explicitly excludes this reserved filename. This large bundle must not be fed into the small-package ZIP reader or parsed implicitly.
- Plugin startup must invoke the same check before enabling operational modules; retain an actionable installation error if absent. The plugin entrypoint is still unfinished, so this startup wiring is pending.
- Removing the archive blocks new operations. Do not interrupt a running world's rollback/recovery merely because an external prerequisite disappeared.
- Do not assume that the bundle uses this project's proposed `map.yml` / Sponge package format. Compatibility with its actual internal layout is unverified and must not be claimed without separate authorization to inspect it.

## Current implementation status

The overall plugin is **in progress**, not a compiled or verified deliverable. No JAR has been built and no Paper runtime tests have run. The current work contains package-validation, geometry, persistence, and placement source, but the plugin entrypoint, menus, encounter engine, and test suite remain unfinished. This note documents the changed requirement, not completion of the plugin.
