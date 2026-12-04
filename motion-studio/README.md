# Leafmotion Studio

A local, experimental motion-template studio inspired by creator-focused motion libraries. This is a separate application; it does not modify the Minecraft mods in this repository. It is not ccLeaf and has no connection to ccLeaf. The generated glass-ribbon hero image is included in `public/images`.

## Run locally

Requires **Node.js 22.13 or later**, Linux x86-64, and npm. The bundled Linux FFmpeg binary is used by default. On another platform set `FFMPEG_PATH` to a compatible native ffmpeg executable with libx264, libvpx-vp9, prores_ks, GIF and audio encoders; the included package may not install on other platforms.

```sh
npm ci --legacy-peer-deps
npm run dev
# open http://localhost:3000
```

For a production build run `npm run typecheck`, `npm run build`, and `npm start`. The integration tests require a running local server: `npm test`. The app binds to all interfaces by default for preview. For private use, restrict access at the network or reverse proxy layer.

## What works

- Eight deterministic frame-driven SVG/Remotion preview templates, searchable category browsing and hover previews.
- Editable text, colors, a numeric value, motion speed, limited image upload, temporal undo/redo, theme swatches, scrubbing and canvas backdrops. GIF uploads are still images. The font choices currently resolve to system sans or monospace fallbacks, not bundled branded font files.
- Local SQLite collections and saved/remixable variants, including a collection picker. Storage is at `data/studio.sqlite`; back it up. Node's built-in SQLite API is currently experimental. The provided Prisma schema describes the intended data model, but the running application uses Node SQLite rather than Prisma. Generating Prisma's client was blocked in this environment by the unavailable Prisma binary host.
- Real server-side frame-by-frame FFmpeg exports with a local synthesized sound: H.264 MP4 (solid dark background), VP9 WebM with alpha, ProRes 4444 MOV with alpha, and GIF. The chosen aspect ratio is filled by centering the widescreen composition. PNG/GIF outputs and 4K/60 fps can be slow and resource-intensive. Rendering is limited to one job per server; job status is stored in process memory and downloads expire after 30 minutes. Keep the server running until the download completes. Previews use a simple procedural tone on request; audio is not continuously synced during scrubbing.
- Pricing is an illustrative comparison only: no accounts, billing, subscriptions or trials exist.

## Important limitations

This is a **prototype**, not a production clone. It does not include 500+ templates, cloud workers, browser-side FFmpeg fallback, advanced template-specific controls, full schema-generated inspector, offline bundled fonts, real-time audio scrubbing, user accounts, access controls, rate limits beyond one concurrent render, or an AppImage. Sharing a collection link only works for people with access to the same server; all collections on that server are readable and editable by those users. Do not expose this unauthenticated server or its export API to the public internet. Back up data; deleting or editing collections cannot currently be undone. No promise of 4K/60 performance or full NLE compatibility has been verified. Remotion may require a commercial license depending on your use: https://www.remotion.dev/license.

`npm audit` currently reports vulnerabilities in transitive toolchain dependencies; review and update before considering deployment. Some installed libraries and the local `.agents/skills/` notes were requested for the broader architecture but are not used in the current runtime. These notes are project documentation, not installed autonomous agents.
