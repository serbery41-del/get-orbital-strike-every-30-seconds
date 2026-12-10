# ClientPhone Relay Server (`ws://` / `wss://`)

Lightweight, self-hostable **Node.js + TypeScript** WebSocket relay for the **ClientPhone** Minecraft `26.2` client-side smartphone mod.

Because **ClientPhone** is **100% client-side** (requiring zero server-side smartphone plugins on the Minecraft server), players connect asynchronously to this relay for:
- **Ed25519 Challenge-Nonce Identity Authentication** — binds each player's Friend Code (e.g. `JUDE-4829`) to their local Ed25519 public key in `data/registry.json`. Never contacts `sessionserver.mojang.com`, so **cracked/offline launchers and premium Microsoft accounts work identically**.
- **1-on-1 DMs & Group Chats** — text, 1-click coordinates, inline compressed JPEG selfies/photos, typing indicators, and bounded offline message delivery.
- **Contact Directory & Presence** — lookup by Friend Code or IGN, online/server status updates, and server-side block-list enforcement.
- **Call Signaling & Dual Voice Support**:
  - **Mode A (Simple Voice Chat Server Present):** relays call ring/answer/decline/merge (`Add Person`) and syncs private password-protected SVC group credentials (`call_svc_sync`) between participants.
  - **Mode B (Non-SVC / Cross-Server Fallback):** relays 20 ms pure-Java Concentus Opus voice frames (`call_audio_opus`) and low-FPS FaceTime camera frames (`call_video_frame`) across any server, singleplayer world, or main menu.

---

## 1. Local Testing (Quickstart)

Requires **Node.js 20+** (tested on Node 22).

```bash
cd clientphone/relay
npm install
npm run build
npm start
```

The relay starts immediately on:
- **WebSocket URL (enter in ClientPhone Settings):** `ws://127.0.0.1:8787/ws`
- **Health Check HTTP Endpoint:** `http://127.0.0.1:8787/health`

Run the automated end-to-end test suite (Ed25519 auth, DMs, 3-way merged call, SVC sync, Mode B Opus fanout, and block enforcement):

```bash
npm test
```

### Environment Variables

| Variable | Default | Description |
| --- | --- | --- |
| `PORT` | `8787` | HTTP + WebSocket listen port (cloud platforms inject this automatically) |
| `CLIENTPHONE_DATA_DIR` | `./data` | Directory where `registry.json` (Ed25519 public-key pins) is persisted |

---

## 2. Free Cloud Deployment (`wss://` TLS Enabled)

Deploying to any cloud platform below gives you an encrypted `wss://<your-app>.<domain>/ws` URL you can share with friends so everyone can text, send selfies, and call across any Minecraft server.

### Option A: Render.com (Free Tier — Blueprint Included)
1. Fork or push this repository to GitHub.
2. In the [Render Dashboard](https://dashboard.render.com/), click **New + -> Web Service** (or **Blueprint** to auto-detect `clientphone/relay/render.yaml`).
3. Set:
   - **Root Directory:** `clientphone/relay`
   - **Runtime:** `Node`
   - **Build Command:** `npm install && npm run build`
   - **Start Command:** `npm start`
   - **Instance Type:** `Free`
4. Once deployed, set your **Relay WS/WSS URL** inside ClientPhone (`P` -> **Settings**) to:
   ```text
   wss://<your-service-name>.onrender.com/ws
   ```

### Option B: Fly.io (Dockerfile Included)
```bash
cd clientphone/relay
fly launch --no-deploy
fly deploy
```
Fly automatically provisions TLS certificates on port 443. Set your in-game Relay URL to:
```text
wss://<your-fly-app>.fly.dev/ws
```

### Option C: Railway / Koyeb (Free Hobby / Starter)
1. Connect your GitHub repo and set the root directory to `clientphone/relay`.
2. Both platforms automatically detect `Dockerfile` (or `package.json` `build` + `start` scripts) and expose `/health`.
3. Copy the public HTTPS domain and replace `https://` with `wss://` + `/ws`:
   ```text
   wss://<your-domain>/ws
   ```

### Option D: Self-Hosted Home PC / VPS + Free Cloudflare Tunnel (`cloudflared`)
If you run `npm start` on your own machine or Minecraft host box on port `8787`, expose it over `wss://` for free without port-forwarding:
```bash
cloudflared tunnel --url http://127.0.0.1:8787
```
Cloudflare prints a `https://<random-words>.trycloudflare.com` URL — paste `wss://<random-words>.trycloudflare.com/ws` into **ClientPhone -> Settings**!
