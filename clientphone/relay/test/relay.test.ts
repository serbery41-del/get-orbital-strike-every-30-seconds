import test from "node:test";
import assert from "node:assert/strict";
import crypto from "node:crypto";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { WebSocket } from "ws";
import { AUTH_DOMAIN, startRelayServer } from "../src/server.js";

interface TestClient {
  ws: WebSocket;
  friendCode: string;
  ign: string;
  inbox: Record<string, any>[];
  waitForType: (type: string, timeoutMs?: number) => Promise<Record<string, any>>;
  send: (obj: Record<string, any>) => void;
  close: () => void;
}

async function connectAuthenticatedClient(
  port: number,
  friendCode: string,
  ign: string
): Promise<TestClient> {
  const { publicKey, privateKey } = crypto.generateKeyPairSync("ed25519");
  const pubDerB64 = (publicKey.export({ format: "der", type: "spki" }) as Buffer).toString("base64");

  const ws = new WebSocket(`ws://127.0.0.1:${port}/ws`);
  const inbox: Record<string, any>[] = [];
  const waiters: Array<{ type: string; resolve: (msg: Record<string, any>) => void }> = [];

  ws.on("message", (raw) => {
    const parsed = JSON.parse(raw.toString("utf8"));
    const idx = waiters.findIndex((w) => w.type === parsed.type);
    if (idx >= 0) {
      const [w] = waiters.splice(idx, 1);
      w.resolve(parsed);
    } else {
      inbox.push(parsed);
    }
  });

  function waitForType(type: string, timeoutMs = 4000): Promise<Record<string, any>> {
    const existingIdx = inbox.findIndex((m) => m.type === type);
    if (existingIdx >= 0) {
      const [found] = inbox.splice(existingIdx, 1);
      return Promise.resolve(found);
    }
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => reject(new Error(`Timeout waiting for ${type}`)), timeoutMs);
      waiters.push({
        type,
        resolve: (m) => {
          clearTimeout(timer);
          resolve(m);
        },
      });
    });
  }

  const challenge = await waitForType("hello_challenge");
  const ts = Date.now();
  const payload = Buffer.from(
    `${AUTH_DOMAIN}|${challenge.nonce}|${friendCode}|${ign}|${ts}`,
    "utf8"
  );
  const sigB64 = crypto.sign(null, payload, privateKey).toString("base64");

  ws.send(
    JSON.stringify({
      type: "auth_response",
      friendCode,
      ign,
      publicKey: pubDerB64,
      nonce: challenge.nonce,
      timestamp: ts,
      signature: sigB64,
      serverStatus: "In-Game • play.strengthsmp.net",
    })
  );

  const authOk = await waitForType("auth_ok");
  assert.equal(authOk.friendCode, friendCode);

  return {
    ws,
    friendCode,
    ign,
    inbox,
    waitForType,
    send: (obj) => ws.send(JSON.stringify(obj)),
    close: () => ws.close(),
  };
}

test("Ed25519 auth, DMs, block enforcement, 3-way merged call, SVC sync, and Mode B Opus relay", async () => {
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), "clientphone-relay-"));
  const relay = await startRelayServer({ port: 0, host: "127.0.0.1", dataDir: tmpDir });

  try {
    const jude = await connectAuthenticatedClient(relay.port, "JUDE-4829", "JudeLow");
    const alex = await connectAuthenticatedClient(relay.port, "ALEX-1024", "AlexCracked");
    const sam = await connectAuthenticatedClient(relay.port, "SAMM-7777", "SamOffline");

    // 1. Lookup by IGN works without Mojang sessionserver
    jude.send({ type: "lookup_user", query: "alexcracked" });
    const lookup = await jude.waitForType("lookup_result");
    assert.equal(lookup.found, true);
    assert.equal(lookup.friendCode, "ALEX-1024");

    // 2. Direct Message + Coordinates delivery
    jude.send({
      type: "dm_send",
      conversationId: "dm_ALEX-1024_JUDE-4829",
      messageId: "m1",
      targetCode: "ALEX-1024",
      kind: "COORDS",
      text: "📍 120, 64, -300 (Overworld)",
      coordX: 120,
      coordY: 64,
      coordZ: -300,
      dimension: "minecraft:overworld",
      timestamp: Date.now(),
    });
    const dm = await alex.waitForType("dm_receive");
    assert.equal(dm.senderCode, "JUDE-4829");
    assert.equal(dm.coordX, 120);

    // 3. Call Ring -> Answer -> "Add Person" 3-way merge -> SVC sync & Mode B Opus fanout
    jude.send({ type: "call_ring", callId: "call_test1", targetCode: "ALEX-1024" });
    const ringAlex = await alex.waitForType("call_ring");
    assert.equal(ringAlex.callerCode, "JUDE-4829");

    alex.send({ type: "call_answer", callId: "call_test1", callerCode: "JUDE-4829" });
    const ansJude = await jude.waitForType("call_answer");
    assert.equal(ansJude.peerCode, "ALEX-1024");

    // Merge Sam into the active call ("Add Person")
    jude.send({ type: "call_add_peer", callId: "call_test1", targetCode: "SAMM-7777" });
    const ringSam = await sam.waitForType("call_ring");
    assert.equal(ringSam.callId, "call_test1");
    sam.send({ type: "call_answer", callId: "call_test1", callerCode: "JUDE-4829" });
    await jude.waitForType("call_answer");

    // Broadcast Mode A SVC private group credentials
    jude.send({
      type: "call_svc_sync",
      callId: "call_test1",
      groupUuid: "123e4567-e89b-12d3-a456-426614174000",
      groupName: "CP-test1",
      password: "secretPass",
    });
    const svcAlex = await alex.waitForType("call_svc_sync");
    const svcSam = await sam.waitForType("call_svc_sync");
    assert.equal(svcAlex.groupName, "CP-test1");
    assert.equal(svcSam.password, "secretPass");

    // Broadcast Mode B Opus audio packet and verify fanout to both peers
    const fakeOpus = Buffer.from([0x78, 0x01, 0xaa, 0xbb, 0xcc]).toString("base64");
    jude.send({ type: "call_audio_opus", callId: "call_test1", opusBase64: fakeOpus });
    const opusAlex = await alex.waitForType("call_audio_opus");
    const opusSam = await sam.waitForType("call_audio_opus");
    assert.equal(opusAlex.opusBase64, fakeOpus);
    assert.equal(opusSam.senderCode, "JUDE-4829");

    // 4. Block enforcement silences DMs immediately
    alex.send({ type: "block_update", blocked: ["JUDE-4829"] });
    await new Promise((r) => setTimeout(r, 50));
    jude.send({
      type: "dm_send",
      conversationId: "dm_ALEX-1024_JUDE-4829",
      messageId: "m_blocked",
      targetCode: "ALEX-1024",
      kind: "TEXT",
      text: "Should be dropped",
      timestamp: Date.now(),
    });
    await new Promise((r) => setTimeout(r, 80));
    assert.equal(
      alex.inbox.some((m) => m.messageId === "m_blocked"),
      false,
      "Blocked DM must be dropped by relay"
    );

    jude.close();
    alex.close();
    sam.close();
  } finally {
    await relay.close();
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }
});
