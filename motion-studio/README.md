# Leafmotion Studio

An experimental, locally running motion-template studio inspired by creator-focused motion libraries. This is a separate app; it does not modify the Minecraft mods. It is not ccLeaf and has no connection to ccLeaf.

## Run from source

Requires **Node.js 22.13 or later**, Linux x86-64, and npm. The included Linux FFmpeg package is used by default. On another platform set `FFMPEG_PATH` to a native ffmpeg with libx264, libvpx-vp9, prores_ks, GIF and audio encoders; the included package may not install on other platforms.

```sh
npm ci --legacy-peer-deps
npm run dev
# open http://localhost:3000
```

For a production build run `npm run typecheck`, `npm run build`, and `npm start`. Integration tests require a running server: `npm test`. To also run a 720p transparent WebM export check, set `TEST_RENDER=1` and, if necessary, `TEST_FFMPEG=/path/to/ffmpeg`. The source app binds all interfaces by default for the development preview; restrict network access for private use.

## Linux AppImage

The experimental AppImage bundles Node and the app but **not FFmpeg**. Install FFmpeg separately with `libx264`, `libvpx-vp9` and `prores_ks`, or set `FFMPEG_PATH`. Make the file executable and run it. It opens your browser and listens only on `127.0.0.1:33557`; use `PORT` to change the port. Stop it with Ctrl+C. Without FUSE, run with `--appimage-extract-and-run`. SQLite data is stored under `$XDG_DATA_HOME/leafmotion`, or `~/.local/share/leafmotion`. `scripts/package-linux.sh` builds an AppImage after `npm run build` if `appimagetool` is available, and `--prepare` creates just the AppDir. Packaging excludes local data and FFmpeg.

## Included

- 213 customizable templates: the original 13 plus 200 hand-written starting presets across 20 reusable motion layouts. Browse by category, search or page through the library; hover to preview. All use deterministic frame-based SVG/Remotion rendering.
- A beginner-friendly Easy mode guides you through changing words, choosing a style and downloading. Switch to All controls for the full editor. Supports local Latin fonts, text, color, images (on supported templates), entrance style, scale and position, undo/redo, themes, scrubbing, loop and playback speed. GIF uploads are still images.
- Local SQLite collections with saved/remixable variants, rename, move, duplicate and delete. The default collection is protected from deletion. Back up the data directory. Node's SQLite API is experimental. A Prisma schema is included, but the running app uses Node SQLite; Prisma client generation was blocked in this environment by the unavailable Prisma binary host.
- Frame-by-frame server-side FFmpeg exports: H.264 MP4 with a chosen solid background, VP9 WebM and ProRes 4444 MOV with alpha, and GIF with binary transparency. Aspect ratios center the widescreen composition. Exports can be cancelled; downloads stream without loading the whole file in memory. 4K/60 rendering may be slow and resource intensive.
- Four procedural sound styles shared between preview and export. Browsers require a user gesture for playback; scrubbing is not sample-accurate.

## Limitations and safety

This is **not a production clone**. It does not include 500+ templates, cloud workers, browser-side export, full schema-generated controls, accounts, access controls, paid subscriptions or trials. Pricing is illustrative only. Collection links only work for people with access to the same server; collections are not private. Cross-origin write checks do not replace authentication. Do not expose the unauthenticated app or render API to the public internet. Rendering is limited to one job per server; job status is process-local and completed files expire after 30 minutes. Large exports and NLE compatibility have not been comprehensively tested. Remotion may require a commercial license: https://www.remotion.dev/license.

`npm audit` reports vulnerabilities in transitive dependencies; review and update before deployment. The local `.agents/skills/` notes document requested toolchains but are not installed autonomous agents. Some requested libraries are installed but not used in the runtime.
