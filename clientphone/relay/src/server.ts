import http from "node:http";
import crypto from "node:crypto";
import fs from "node:fs";
import path from "node:path";
import { pathToFileURL } from "node:url";
import { WebSocketServer, WebSocket } from "ws";

export const AUTH_DOMAIN = "CLIENTPHONE-AUTH-v1";

interface RegisteredIdentity {
  friendCode: string;
  publicKey: string;
  ign: string;
  updatedAt: number;
}

interface ClientSession {
  ws: WebSocket;
  nonce: string;
  authenticated: boolean;
  friendCode: string;
  ign: string;
  publicKey: string;
  serverStatus: string;
  watchCodes: Set<string>;
  watchIgns: Set<string>;
  blockedTokens: Set<string>;
}

interface CallMemberState {
  friendCode: string;
  ign: string;
  joined: boolean;
  muted: boolean;
  deafened: boolean;
  cameraEnabled: boolean;
}

interface ActiveCallRoom {
  callId: string;
  hostCode: string;
  members: Map<string, CallMemberState>;
  svcSync?: {
    groupUuid: string;
    groupName: string;
    password: string;
  };
}

export interface RelayServerOptions {
  port?: number;
  host?: string;
  dataDir?: string;
}

export interface RunningRelay {
  httpServer: http.Server;
  wss: WebSocketServer;
  port: number;
  close: () => Promise<void>;
}

export function startRelayServer(options: RelayServerOptions = {}): Promise<RunningRelay> {
  const host = options.host ?? "0.0.0.0";
  const requestedPort = options.port ?? Number(process.env.PORT ?? 8787);
  const dataDir = options.dataDir ?? process.env.CLIENTPHONE_DATA_DIR ?? path.resolve(process.cwd(), "data");
  fs.mkdirSync(dataDir, { recursive: true });
  const registryPath = path.join(dataDir, "registry.json");

  const registry = new Map<string, RegisteredIdentity>();
  if (fs.existsSync(registryPath)) {
    try {
      const parsed = JSON.parse(fs.readFileSync(registryPath, "utf8")) as RegisteredIdentity[];
      for (const item of parsed) {
        if (item?.friendCode && item?.publicKey) {
          registry.set(item.friendCode.toUpperCase(), item);
        }
      }
    } catch {
      // Ignore corrupt initial cache
    }
  }

  function persistRegistry(): void {
    try {
      const tmp = `${registryPath}.tmp`;
      fs.writeFileSync(tmp, JSON.stringify(Array.from(registry.values()), null, 2), "utf8");
      fs.renameSync(tmp, registryPath);
    } catch {
      // Non-fatal
    }
  }

  const sessionsByCode = new Map<string, ClientSession>();
  const offlineInbox = new Map<string, string[]>();
  const calls = new Map<string, ActiveCallRoom>();

  const httpServer = http.createServer((req, res) => {
    if (req.url === "/health" || req.url === "/") {
      res.writeHead(200, { "content-type": "application/json; charset=utf-8" });
      res.end(
        JSON.stringify({
          service: "clientphone-relay",
          status: "ok",
          onlineUsers: sessionsByCode.size,
          registeredIdentities: registry.size,
          activeCalls: calls.size,
        })
      );
      return;
    }
    res.writeHead(404, { "content-type": "application/json" });
    res.end(JSON.stringify({ error: "Not found" }));
  });

  const wss = new WebSocketServer({
    server: httpServer,
    maxPayload: 2 * 1024 * 1024, // 2 MiB ceiling for compressed photos
  });

  function sendJson(ws: WebSocket, payload: unknown): void {
    if (ws.readyState === WebSocket.OPEN) {
      ws.send(JSON.stringify(payload));
    }
  }

  function enqueueOrSend(targetCode: string, payloadObj: unknown): void {
    const code = targetCode.toUpperCase();
    const live = sessionsByCode.get(code);
    const serialized = JSON.stringify(payloadObj);
    if (live && live.ws.readyState === WebSocket.OPEN) {
      live.ws.send(serialized);
      return;
    }
    const q = offlineInbox.get(code) ?? [];
    q.push(serialized);
    if (q.length > 50) q.shift();
    offlineInbox.set(code, q);
  }

  function isBlockedByRecipient(recipientCode: string, senderCode: string, senderIgn: string): boolean {
    const rec = sessionsByCode.get(recipientCode.toUpperCase());
    if (!rec) return false;
    return (
      rec.blockedTokens.has(senderCode.toUpperCase()) ||
      (senderIgn.length > 0 && rec.blockedTokens.has(senderIgn.toUpperCase()))
    );
  }

  function findCodeByCodeOrIgn(query: string): string | null {
    const q = query.trim();
    if (!q) return null;
    const upper = q.toUpperCase();
    if (registry.has(upper) || sessionsByCode.has(upper)) {
      return upper;
    }
    const lower = q.toLowerCase();
    for (const s of sessionsByCode.values()) {
      if (s.ign.toLowerCase() === lower) return s.friendCode;
    }
    for (const r of registry.values()) {
      if (r.ign.toLowerCase() === lower) return r.friendCode;
    }
    return null;
  }

  function pushPresenceSnapshot(viewer: ClientSession): void {
    const users: Array<Record<string, unknown>> = [];
    const seen = new Set<string>();

    const appendUser = (code: string) => {
      const norm = code.toUpperCase();
      if (seen.has(norm)) return;
      seen.add(norm);
      const live = sessionsByCode.get(norm);
      const reg = registry.get(norm);
      if (live) {
        users.push({
          friendCode: live.friendCode,
          ign: live.ign,
          publicKey: live.publicKey,
          online: true,
          serverStatus: live.serverStatus,
        });
      } else if (reg) {
        users.push({
          friendCode: reg.friendCode,
          ign: reg.ign,
          publicKey: reg.publicKey,
          online: false,
          serverStatus: "Offline",
        });
      }
    };

    for (const c of viewer.watchCodes) appendUser(c);
    for (const ign of viewer.watchIgns) {
      const resolved = findCodeByCodeOrIgn(ign);
      if (resolved) appendUser(resolved);
    }

    sendJson(viewer.ws, { type: "presence_batch", users });
  }

  function notifyWatchersOf(changedCode: string, changedIgn: string): void {
    const upperCode = changedCode.toUpperCase();
    const upperIgn = changedIgn.toUpperCase();
    for (const viewer of sessionsByCode.values()) {
      if (viewer.friendCode === upperCode) continue;
      if (viewer.watchCodes.has(upperCode) || viewer.watchIgns.has(upperIgn)) {
        pushPresenceSnapshot(viewer);
      }
    }
  }

  function broadcastCallState(room: ActiveCallRoom): void {
    const members = Array.from(room.members.values());
    for (const m of members) {
      const sess = sessionsByCode.get(m.friendCode);
      if (sess) {
        sendJson(sess.ws, {
          type: "call_state",
          callId: room.callId,
          members,
        });
      }
    }
  }

  function handleMemberDisconnectFromCalls(friendCode: string): void {
    for (const [callId, room] of calls.entries()) {
      if (!room.members.has(friendCode)) continue;
      room.members.delete(friendCode);
      const joinedRemaining = Array.from(room.members.values()).filter((m) => m.joined);
      const endCall = room.members.size <= 1 || joinedRemaining.length === 0;
      for (const m of room.members.values()) {
        const peerSess = sessionsByCode.get(m.friendCode);
        if (peerSess) {
          sendJson(peerSess.ws, {
            type: "call_hangup",
            callId,
            peerCode: friendCode,
            endCall,
          });
        }
      }
      if (endCall) {
        calls.delete(callId);
      } else {
        broadcastCallState(room);
      }
    }
  }

  wss.on("connection", (ws) => {
    const session: ClientSession = {
      ws,
      nonce: crypto.randomBytes(24).toString("hex"),
      authenticated: false,
      friendCode: "",
      ign: "Player",
      publicKey: "",
      serverStatus: "Online",
      watchCodes: new Set(),
      watchIgns: new Set(),
      blockedTokens: new Set(),
    };

    sendJson(ws, { type: "hello_challenge", nonce: session.nonce });

    ws.on("message", (rawData) => {
      let msg: Record<string, any>;
      try {
        msg = JSON.parse(rawData.toString("utf8"));
      } catch {
        return;
      }
      if (!msg || typeof msg.type !== "string") return;

      if (!session.authenticated) {
        if (msg.type !== "auth_response") {
          sendJson(ws, { type: "auth_error", reason: "Expected auth_response" });
          ws.close();
          return;
        }
        const friendCode = String(msg.friendCode ?? "").trim().toUpperCase();
        const ign = String(msg.ign ?? "Player").trim().slice(0, 32) || "Player";
        const publicKeyB64 = String(msg.publicKey ?? "").trim();
        const nonce = String(msg.nonce ?? "");
        const timestamp = Number(msg.timestamp ?? 0);
        const signatureB64 = String(msg.signature ?? "").trim();

        if (!/^[A-Z0-9]{3,6}-[0-9]{4}$/.test(friendCode) || nonce !== session.nonce) {
          sendJson(ws, { type: "auth_error", reason: "Invalid Friend Code or challenge nonce" });
          ws.close();
          return;
        }
        if (Math.abs(Date.now() - timestamp) > 5 * 60 * 1000) {
          sendJson(ws, { type: "auth_error", reason: "Clock skew exceeded 5 minutes" });
          ws.close();
          return;
        }

        const existingReg = registry.get(friendCode);
        if (existingReg && existingReg.publicKey !== publicKeyB64) {
          sendJson(ws, { type: "auth_error", reason: "Friend Code already pinned to another Ed25519 key" });
          ws.close();
          return;
        }

        try {
          const pubKey = crypto.createPublicKey({
            key: Buffer.from(publicKeyB64, "base64"),
            format: "der",
            type: "spki",
          });
          const payload = Buffer.from(
            `${AUTH_DOMAIN}|${nonce}|${friendCode}|${ign}|${timestamp}`,
            "utf8"
          );
          const ok = crypto.verify(null, payload, pubKey, Buffer.from(signatureB64, "base64"));
          if (!ok) {
            sendJson(ws, { type: "auth_error", reason: "Ed25519 signature verification failed" });
            ws.close();
            return;
          }
        } catch {
          sendJson(ws, { type: "auth_error", reason: "Malformed Ed25519 key or signature" });
          ws.close();
          return;
        }

        session.authenticated = true;
        session.friendCode = friendCode;
        session.ign = ign;
        session.publicKey = publicKeyB64;
        session.serverStatus = String(msg.serverStatus ?? "Online").slice(0, 80);

        const prev = sessionsByCode.get(friendCode);
        if (prev && prev.ws !== ws) {
          prev.ws.close();
        }
        sessionsByCode.set(friendCode, session);
        registry.set(friendCode, {
          friendCode,
          publicKey: publicKeyB64,
          ign,
          updatedAt: Date.now(),
        });
        persistRegistry();

        sendJson(ws, { type: "auth_ok", friendCode, ign });

        // Flush any queued offline DMs/group messages
        const queued = offlineInbox.get(friendCode);
        if (queued && queued.length > 0) {
          offlineInbox.delete(friendCode);
          for (const rawPkt of queued) {
            ws.send(rawPkt);
          }
        }
        notifyWatchersOf(friendCode, ign);
        return;
      }

      // Authenticated message handlers
      switch (msg.type) {
        case "presence_update": {
          session.ign = String(msg.ign ?? session.ign).trim().slice(0, 32) || session.ign;
          session.serverStatus = String(msg.serverStatus ?? "Online").slice(0, 80);
          session.watchCodes = new Set(
            Array.isArray(msg.watchCodes) ? msg.watchCodes.map((x: unknown) => String(x).toUpperCase()) : []
          );
          session.watchIgns = new Set(
            Array.isArray(msg.watchIgns) ? msg.watchIgns.map((x: unknown) => String(x).toUpperCase()) : []
          );
          if (Array.isArray(msg.blocked)) {
            session.blockedTokens = new Set(msg.blocked.map((x: unknown) => String(x).toUpperCase()));
          }
          const reg = registry.get(session.friendCode);
          if (reg && reg.ign !== session.ign) {
            reg.ign = session.ign;
            reg.updatedAt = Date.now();
            persistRegistry();
          }
          pushPresenceSnapshot(session);
          notifyWatchersOf(session.friendCode, session.ign);
          break;
        }

        case "block_update": {
          session.blockedTokens = new Set(
            Array.isArray(msg.blocked) ? msg.blocked.map((x: unknown) => String(x).toUpperCase()) : []
          );
          break;
        }

        case "lookup_user": {
          const query = String(msg.query ?? "").trim();
          const resolved = findCodeByCodeOrIgn(query);
          if (!resolved) {
            sendJson(ws, { type: "lookup_result", found: false, query });
            break;
          }
          const live = sessionsByCode.get(resolved);
          const reg = registry.get(resolved);
          sendJson(ws, {
            type: "lookup_result",
            found: true,
            friendCode: resolved,
            ign: live?.ign ?? reg?.ign ?? resolved,
            publicKey: live?.publicKey ?? reg?.publicKey ?? "",
            online: Boolean(live),
            serverStatus: live?.serverStatus ?? "Offline",
          });
          break;
        }

        case "dm_send": {
          const rawTarget = String(msg.targetCode ?? "").trim();
          const targetCode = findCodeByCodeOrIgn(rawTarget) ?? rawTarget.toUpperCase();
          if (!targetCode || isBlockedByRecipient(targetCode, session.friendCode, session.ign)) {
            break;
          }
          enqueueOrSend(targetCode, {
            ...msg,
            type: "dm_receive",
            senderCode: session.friendCode,
            senderIgn: session.ign,
          });
          break;
        }

        case "group_msg": {
          const members: string[] = Array.isArray(msg.members)
            ? msg.members.map((m: unknown) => String(m).toUpperCase())
            : [];
          if (!members.includes(session.friendCode)) {
            members.push(session.friendCode);
          }
          for (const member of members) {
            if (member === session.friendCode) continue;
            const resolved = findCodeByCodeOrIgn(member) ?? member;
            if (isBlockedByRecipient(resolved, session.friendCode, session.ign)) continue;
            enqueueOrSend(resolved, {
              ...msg,
              type: "group_msg",
              senderCode: session.friendCode,
              senderIgn: session.ign,
              members,
            });
          }
          break;
        }

        case "typing": {
          const targets: string[] = Array.isArray(msg.members)
            ? msg.members.map((m: unknown) => String(m).toUpperCase())
            : [String(msg.targetCode ?? "").toUpperCase()];
          for (const t of targets) {
            if (!t || t === session.friendCode) continue;
            const resolved = findCodeByCodeOrIgn(t) ?? t;
            if (isBlockedByRecipient(resolved, session.friendCode, session.ign)) continue;
            const peer = sessionsByCode.get(resolved);
            if (peer) {
              sendJson(peer.ws, {
                type: "typing",
                conversationId: String(msg.conversationId ?? ""),
                senderCode: session.friendCode,
                senderIgn: session.ign,
              });
            }
          }
          break;
        }

        case "call_ring":
        case "call_add_peer": {
          const callId = String(msg.callId ?? "");
          const rawTarget = String(msg.targetCode ?? msg.targetIgn ?? "").trim();
          const targetCode = findCodeByCodeOrIgn(rawTarget);
          if (!callId || !targetCode) {
            sendJson(ws, {
              type: "call_decline",
              callId,
              peerCode: rawTarget.toUpperCase(),
              endCall: msg.type === "call_ring",
              reason: "offline",
            });
            break;
          }
          const targetSess = sessionsByCode.get(targetCode);
          if (!targetSess || isBlockedByRecipient(targetCode, session.friendCode, session.ign)) {
            sendJson(ws, {
              type: "call_decline",
              callId,
              peerCode: targetCode,
              endCall: msg.type === "call_ring",
              reason: "unavailable",
            });
            break;
          }

          let room = calls.get(callId);
          if (!room) {
            room = {
              callId,
              hostCode: session.friendCode,
              members: new Map(),
            };
            room.members.set(session.friendCode, {
              friendCode: session.friendCode,
              ign: session.ign,
              joined: true,
              muted: false,
              deafened: false,
              cameraEnabled: false,
            });
            calls.set(callId, room);
          }
          room.members.set(targetCode, {
            friendCode: targetCode,
            ign: targetSess.ign,
            joined: false,
            muted: false,
            deafened: false,
            cameraEnabled: false,
          });

          sendJson(targetSess.ws, {
            type: "call_ring",
            callId,
            callerCode: session.friendCode,
            callerIgn: session.ign,
            participants: Array.from(room.members.keys()),
          });
          broadcastCallState(room);
          break;
        }

        case "call_answer": {
          const callId = String(msg.callId ?? "");
          const room = calls.get(callId);
          if (!room) break;
          const member = room.members.get(session.friendCode);
          if (member) {
            member.joined = true;
            member.ign = session.ign;
          } else {
            room.members.set(session.friendCode, {
              friendCode: session.friendCode,
              ign: session.ign,
              joined: true,
              muted: false,
              deafened: false,
              cameraEnabled: false,
            });
          }

          for (const m of room.members.values()) {
            if (m.friendCode === session.friendCode) continue;
            const peer = sessionsByCode.get(m.friendCode);
            if (peer) {
              sendJson(peer.ws, {
                type: "call_answer",
                callId,
                peerCode: session.friendCode,
                peerIgn: session.ign,
              });
            }
          }
          broadcastCallState(room);
          if (room.svcSync) {
            sendJson(ws, {
              type: "call_svc_sync",
              callId,
              ...room.svcSync,
            });
          }
          break;
        }

        case "call_decline":
        case "call_hangup": {
          const callId = String(msg.callId ?? "");
          const room = calls.get(callId);
          if (!room) break;
          room.members.delete(session.friendCode);
          const joinedRemaining = Array.from(room.members.values()).filter((m) => m.joined);
          const endCall = room.members.size <= 1 || joinedRemaining.length === 0;
          for (const m of room.members.values()) {
            const peer = sessionsByCode.get(m.friendCode);
            if (peer) {
              sendJson(peer.ws, {
                type: msg.type,
                callId,
                peerCode: session.friendCode,
                endCall,
              });
            }
          }
          if (endCall) {
            calls.delete(callId);
          } else {
            broadcastCallState(room);
          }
          break;
        }

        case "call_media_flags": {
          const callId = String(msg.callId ?? "");
          const room = calls.get(callId);
          const member = room?.members.get(session.friendCode);
          if (room && member) {
            member.muted = Boolean(msg.muted);
            member.deafened = Boolean(msg.deafened);
            member.cameraEnabled = Boolean(msg.cameraEnabled);
            broadcastCallState(room);
          }
          break;
        }

        case "call_svc_sync": {
          const callId = String(msg.callId ?? "");
          const room = calls.get(callId);
          if (!room || !room.members.has(session.friendCode)) break;
          room.svcSync = {
            groupUuid: String(msg.groupUuid ?? ""),
            groupName: String(msg.groupName ?? ""),
            password: String(msg.password ?? ""),
          };
          for (const m of room.members.values()) {
            if (m.friendCode === session.friendCode || !m.joined) continue;
            const peer = sessionsByCode.get(m.friendCode);
            if (peer) {
              sendJson(peer.ws, {
                type: "call_svc_sync",
                callId,
                ...room.svcSync,
              });
            }
          }
          break;
        }

        case "call_audio_opus": {
          const callId = String(msg.callId ?? "");
          const room = calls.get(callId);
          if (!room || !room.members.get(session.friendCode)?.joined) break;
          const opusBase64 = String(msg.opusBase64 ?? "");
          if (!opusBase64 || opusBase64.length > 2048) break;

          for (const m of room.members.values()) {
            if (m.friendCode === session.friendCode || !m.joined || m.deafened) continue;
            const peer = sessionsByCode.get(m.friendCode);
            if (peer) {
              sendJson(peer.ws, {
                type: "call_audio_opus",
                callId,
                senderCode: session.friendCode,
                opusBase64,
              });
            }
          }
          break;
        }

        case "call_video_frame": {
          const callId = String(msg.callId ?? "");
          const room = calls.get(callId);
          if (!room || !room.members.get(session.friendCode)?.joined) break;
          const jpegBase64 = String(msg.jpegBase64 ?? "");
          if (!jpegBase64 || jpegBase64.length > 180_000) break;

          for (const m of room.members.values()) {
            if (m.friendCode === session.friendCode || !m.joined) continue;
            const peer = sessionsByCode.get(m.friendCode);
            if (peer) {
              sendJson(peer.ws, {
                type: "call_video_frame",
                callId,
                senderCode: session.friendCode,
                jpegBase64,
              });
            }
          }
          break;
        }

        default:
          break;
      }
    });

    ws.on("close", () => {
      if (session.authenticated && sessionsByCode.get(session.friendCode) === session) {
        sessionsByCode.delete(session.friendCode);
        handleMemberDisconnectFromCalls(session.friendCode);
        notifyWatchersOf(session.friendCode, session.ign);
      }
    });
  });

  return new Promise((resolve) => {
    httpServer.listen(requestedPort, host, () => {
      const addr = httpServer.address();
      const boundPort = typeof addr === "object" && addr ? addr.port : requestedPort;
      resolve({
        httpServer,
        wss,
        port: boundPort,
        close: () =>
          new Promise<void>((resClose) => {
            for (const client of wss.clients) {
              client.terminate();
            }
            wss.close(() => {
              httpServer.close(() => resClose());
            });
          }),
      });
    });
  });
}

// Run standalone when invoked directly (`npm start` or `npm run dev`)
if (process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href) {
  startRelayServer().then((srv) => {
    console.log(`[ClientPhone Relay] Listening on ws://0.0.0.0:${srv.port}/ws (HTTP health: http://127.0.0.1:${srv.port}/health)`);
  });
}
