# 📱 ClientPhone — 100% Client-Side Smartphone Mod for Minecraft 26.2 (Fabric)

**ClientPhone** brings a StrengthSMP / JudeLow-style in-game smartphone to **Minecraft Java Edition `26.2`** (`Fabric`, unobfuscated Mojang mappings, **Java 25**, **Blaze3D OpenGL + Vulkan compatible**) — operating **100% client-side** on any vanilla, Paper, Spigot, or Fabric server, and working seamlessly on **both cracked/offline launchers and premium accounts**.

---

## ✨ Architecture & Highlights

- **Minecraft `26.2` Native Unobfuscated Build**
  - Built with `net.fabricmc.fabric-loom` (`1.18.2`), **Gradle `9.7.1`** (`9.5+`), **Java 25**, **Fabric Loader `0.19.5`**, and **Fabric API `0.161.1+26.2`**.
  - Strictly `"environment": "client"` (`ClientModInitializer` only).
  - **100% Blaze3D / `GuiGraphicsExtractor` Rendering** — zero raw `GL11` calls, ensuring full compatibility with Minecraft `26.2`'s OpenGL and experimental **Vulkan** backends.
- **Cracked / Offline + Premium Cryptographic Identity (`identity/`)**
  - Generates a local **Ed25519 keypair** + memorable **Friend Code** (e.g. `JUDE-4829`) saved in `.minecraft/config/clientphone/identity.json` and paired dynamically with `Minecraft.getInstance().getUser().getName()`.
  - Authenticates to the relay via **Ed25519 challenge-nonce signatures** — never queries `sessionserver.mojang.com` or touches Microsoft/Mojang access tokens.
- **Dual-Mode Voice Engine (`voice/`)**
  - **Mode A — Native Simple Voice Chat Group Sync:** When connected to a server running **Simple Voice Chat (`2.6.27+26.2`)** with peers on the same server, answering a call automatically creates/joins a private password-protected SVC group (`ISOLATED` or `OPEN` proximity) and syncs mic mute, deafen, per-caller volume (`0%–200%`), and live green speaking rings.
  - **Mode B — Pure-Java Concentus Opus Fallback:** On non-SVC servers, cross-server calls, singleplayer, or the main menu, automatically captures/plays 48 kHz mono VOIP audio encoded with bundled pure-Java **Concentus (`1.0.2`, Jar-in-Jar)** over the WebSocket relay, complete with multi-caller mixing and per-caller volume sliders.
- **Built-in Smartphone OS & HUD (`ui/`)**
  - **Controls:** Press **`P`** to open/close the draggable, non-pausing smartphone; press **`[`** to Answer or **`]`** to Decline/Hang Up calls directly from the HUD.
  - **HUD Overlay (`HudElementRegistry`):** Dynamic Island top-of-screen text toasts (suppressed in **Do Not Disturb**), persistent **Incoming Call Banner** with Answer/Decline buttons when the phone is closed, and an active-call mini status pill.
  - **💬 Messages App:** 1-on-1 DMs & multi-member Group Chats persisted in `.minecraft/config/clientphone/chats/`, live typing indicators, **1-click `📍 Send Coords`** (`X, Y, Z` + dimension), inline compressed JPEG photos/selfies loaded onto GPU `DynamicTexture`s on the render thread, and click-to-enlarge full-phone lightbox.
  - **📞 Phone / FaceTime App:** 1-on-1 voice/video calls + **`➕ Add Person`** to merge additional friends into an active group call, low-FPS POV/Selfie camera streaming, Mute, Deafen, Toggle Camera, Rear/Selfie PiP flip, Per-Caller Volume slider, and Hang Up.
  - **👥 Contacts App:** Add by Friend Code or IGN, **Server Tab-List Auto-Suggest** chips, live online/server status, and immediate **Block / Unblock** silencing DMs, toasts, and calls.
  - **📷 Camera / Selfie App:** Rear POV ↔ Front Selfie (`THIRD_PERSON_FRONT`) toggle, **clean HUD-free capture** saved to `.minecraft/screenshots/clientphone/`, gallery preview, and 1-click Send to Chat.
  - **⚙ Settings & Mod Menu:** Custom wallpapers (`Aurora`, `Midnight`, `Sunset`, `Emerald`, `Cyber`, or custom captured photo), custom ringtones (`Classic`, `Synth`, `Marimba`) + volume slider, Mic Gain, Do Not Disturb, SVC group privacy toggle, and Relay WS/WSS URL configuration.

---

## 📂 Project Structure

```text
clientphone/
├── build.gradle / gradle.properties / settings.gradle   # Fabric Loom 1.18.2 (MC 26.2, Java 25)
├── src/main/java/dev/clientphone/
│   ├── ClientPhoneMod.java                              # ClientModInitializer, keybinds, tick & lifecycle hooks
│   ├── identity/                                        # Ed25519 keypair + Friend Code + challenge signing
│   ├── config/                                          # Persistent settings.json + Mod Menu config screen
│   ├── storage/                                         # Contacts, block list, chats/*.json & media/*.jpg
│   ├── network/                                         # Async Java 25 java.net.http.WebSocket client
│   ├── voice/                                           # Mode A SVC plugin/bridge + Mode B Concentus Opus engine
│   └── ui/                                              # Blaze3D GuiGraphicsExtractor PhoneScreen, HUD, Camera, Sounds
├── src/main/resources/
│   ├── fabric.mod.json
│   └── assets/clientphone/                              # Custom Ogg Vorbis ringtones/SFX, wallpapers, lang, icon
├── src/test/java/dev/clientphone/                       # JUnit 5 suite (Ed25519, Concentus Opus, storage, MC 26.2 API)
└── relay/                                               # Self-hostable Node.js/TypeScript WS/WSS relay + tests + Dockerfile
```

---

## 🛠 Building & Testing

### Build the Fabric `26.2` Mod JAR (Requires JDK 25)
```bash
cd clientphone
./gradlew build
```
Output JAR (with `io.github.jaredmdobson:concentus` bundled Jar-in-Jar):
```text
clientphone/build/libs/clientphone-1.0.0+26.2.jar
```
Drop into `.minecraft/mods/` alongside **Fabric API (`0.161.1+26.2`)** and **Simple Voice Chat (`2.6.27+26.2`)**.

### Run & Test the Relay Server
See [`relay/README.md`](relay/README.md) for local startup and 1-click free `wss://` cloud deployment (Render, Fly.io, Railway, Cloudflare Tunnel).
