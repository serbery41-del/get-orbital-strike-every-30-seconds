# Leafmotion Studio 0.5.0-dev — experimental Linux preview

A locally running creator studio inspired by motion-template libraries. This is not ccLeaf and is not affiliated with it.

## What is new

- New top-left counter with editable starting and finishing whole numbers, including counting down. Use it in the template editor or as a layer in Studio.
- Interface colors can be changed between Violet, Ocean, Sunset and Leaf; graphics retain their own independent color controls.

- 74 browsable assets: 13 original graphics, a new top-left counter, one example from each of 20 older layouts, and 40 new assets in 20 themed creative packs. Each pack has a title and a distinct companion overlay. Repeated old layout variants are hidden from browsing but old links and saved collections remain usable.
- Create in Studio: import one local video, trim its start and project length, stack and customize motion layers, preview on a timeline and record a silent 720p WebM in real time. Studio projects and videos are not saved when the page reloads, and Studio exports do not include audio. The existing single-template editor still offers transparent and audio exports.
- Easy mode guides beginners through changing words, picking colors and downloading; All controls preserves the advanced editor. Search, category filters and pagination make the expanded library easier to browse.
- Bundled fonts, scale and positioning controls, slide/bounce/fade entrances, a verified-badge toggle, looping controls and playback speed.
- Four locally synthesized sound styles, collection rename/duplicate/move/delete, custom MP4 background colors, 16/24/25/30/60 FPS, and cancellable renders.
- Streaming downloads to reduce memory usage and cross-origin checks on state-changing requests.

## Linux x86-64 AppImage

The AppImage bundles Node.js and the app, but **does not bundle FFmpeg**. Install an FFmpeg build with `libx264`, `libvpx-vp9`, and `prores_ks` to export video; alternatively set `FFMPEG_PATH` to your own executable. Run `chmod +x Leafmotion-x86_64.AppImage` and double-click or run it from a terminal. The app opens a browser and listens only on `127.0.0.1:33557`; if the port is busy use `PORT=33558 ./Leafmotion-x86_64.AppImage`. Press Ctrl+C in the terminal to stop. If FUSE is unavailable, use `./Leafmotion-x86_64.AppImage --appimage-extract-and-run`. Files are stored in `$XDG_DATA_HOME/leafmotion` or `~/.local/share/leafmotion`.

## Important limitations

This is a prototype, not a complete ccLeaf clone. There are no accounts, access controls, paid plans, cloud sharing or browser-side export fallback. Collection links work only for others who can access the same local server. Pricing is illustrative; no charges or trials are active. Higher-resolution/60 FPS rendering may take substantial time and is not comprehensively tested. GIF images are treated as stills. Font availability covers bundled Latin characters; other scripts depend on system fallbacks. Sound playback requires a browser user gesture and is not sample-accurate while scrubbing. Remotion may require a commercial license; see https://www.remotion.dev/license. npm reports dependency vulnerabilities. Avoid exposing the app to the public internet.
