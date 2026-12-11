## 📱 ClientPhone `1.0.0+26.2` — 100% Client-Side Smartphone Mod for Minecraft `26.2`

A StrengthSMP / JudeLow-style in-game smartphone built natively for **Minecraft Java Edition `26.2` (Fabric, unobfuscated, Java 25)**. Runs **100% client-side** on any vanilla, Paper, Spigot, or Fabric server, and supports **both cracked/offline launchers and premium accounts** via local Ed25519 cryptographic identity.

---

### ⌨️ Default Keybinds

| Key | Action | Customizable In |
| --- | --- | --- |
| **`P`** | **Open / Close Smartphone** | `Options -> Controls -> Key Binds -> ClientPhone` |
| **`[`** | **Answer Incoming Call** (works directly from HUD without opening phone) | `Options -> Controls -> Key Binds -> ClientPhone` |
| **`]`** | **Decline / Hang Up Call** | `Options -> Controls -> Key Binds -> ClientPhone` |
| **`ESC`** | Close Phone Screen | Built-in |

---

### 📦 Release Assets

- **`clientphone-1.0.0+26.2.jar`** — Drop into `.minecraft/mods/` (bundles pure-Java `concentus` `1.0.2` Jar-in-Jar).
- **`clientphone-relay-1.0.0.tar.gz`** — Self-hostable Node.js/TypeScript WebSocket relay (`ws://` / `wss://`) with `Dockerfile` and Render/Fly.io/Cloudflare Tunnel configs.

---

### ⚙️ Requirements

- **Minecraft Java Edition `26.2`** + **Java `25`**
- **Fabric Loader `0.19.5`+** and **Fabric API `0.161.1+26.2`+**
- **Simple Voice Chat `2.6.27+26.2`+** (`voicechat >= 2.6.0`)
- *(Optional)* **Mod Menu `20.0.4`+**

---

### ✨ Features Included

- **Cracked / Offline + Premium Identity:** Local Ed25519 keypair + memorable **Friend Code** (`XXXX-1234`) in `.minecraft/config/clientphone/identity.json` — zero Mojang `sessionserver` checks.
- **Dual-Mode Voice Calling (`Mode A` + `Mode B`):**
  - **Mode A (Simple Voice Chat Server):** Automatically creates/joins password-protected private SVC groups (`ISOLATED` or `OPEN`), syncs mute/deafen, per-caller volume (`0%–200%`), and green speaking rings.
  - **Mode B (Concentus Opus Fallback):** Streams 48 kHz VOIP Opus audio + low-FPS POV/Selfie FaceTime video over the WebSocket relay on non-SVC servers, cross-server calls, singleplayer, or the main menu.
  - **`➕ Add Person` Group Calls:** Merge additional contacts into an active call at any time.
- **Messages App:** 1-on-1 DMs & Group Chats saved locally in `.minecraft/config/clientphone/chats/`, live typing indicators, **`📍 Send Coords`** (`X, Y, Z` + dimension), and inline JPEG photos with full-phone lightbox.
- **Camera / Selfie App:** Rear POV ↔ Front Selfie (`THIRD_PERSON_FRONT`) toggle, clean HUD-free capture saved to `.minecraft/screenshots/clientphone/`, and 1-click Send to Chat.
- **Contacts & Block List:** Add by Friend Code or IGN, **Server Tab-List Auto-Suggest** chips, live online/server status, and instant Block/Unblock silencing.
- **HUD Overlay & Settings:** Dynamic Island notification toasts, persistent **Incoming Call HUD Banner**, Do Not Disturb, 5 built-in wallpapers + custom photo wallpaper, 3 custom `.ogg` ringtones, and configurable Relay `ws://` / `wss://` URL.
