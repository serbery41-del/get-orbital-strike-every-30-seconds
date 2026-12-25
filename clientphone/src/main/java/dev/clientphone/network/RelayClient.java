package dev.clientphone.network;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.clientphone.config.PhoneConfigManager;
import dev.clientphone.identity.IdentityManager;
import dev.clientphone.storage.ChatMessage;
import dev.clientphone.storage.ChatStorageManager;
import dev.clientphone.storage.Contact;
import dev.clientphone.storage.ContactManager;
import dev.clientphone.storage.Conversation;
import dev.clientphone.voice.VoiceCallController;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;

/**
 * Asynchronous off-render-thread WebSocket client built on Java 25 {@link java.net.http.WebSocket}.
 * Authenticates via Ed25519 challenge-nonce signatures (never Mojang sessionserver) and handles
 * DMs, group chats, typing indicators, photo attachments, call signaling, Mode B Opus audio, and
 * low-FPS camera video frames.
 */
public final class RelayClient {
    private static final Logger LOGGER = LoggerFactory.getLogger("ClientPhone/Relay");

    public enum ConnectionStatus {
        DISCONNECTED,
        CONNECTING,
        AUTHENTICATING,
        CONNECTED
    }

    public interface UiEventSink {
        void onToastNotification(String title, String subtitle, String conversationId);
        void onPhotoAttachmentBytes(String imageId, byte[] jpegOrPngBytes);
        void onCallVideoFrame(String callId, String senderCode, byte[] jpegBytes);
        String getOpenConversationId();
    }

    private final PhoneConfigManager configManager;
    private final IdentityManager identityManager;
    private final ContactManager contactManager;
    private final ChatStorageManager chatStorage;
    private final VoiceCallController callController;
    private volatile UiEventSink uiSink;

    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(2, r -> {
        Thread t = new Thread(r, "ClientPhone-RelayNet");
        t.setDaemon(true);
        return t;
    });
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8))
            .executor(scheduler)
            .build();

    private final AtomicBoolean shuttingDown = new AtomicBoolean(false);
    private final AtomicBoolean reconnectScheduled = new AtomicBoolean(false);
    private volatile WebSocket webSocket;
    private volatile ConnectionStatus status = ConnectionStatus.DISCONNECTED;
    private volatile String statusDetail = "Disconnected";
    private volatile String currentServerLabel = "Main Menu";
    private volatile int reconnectAttempt = 0;
    private volatile BiConsumer<Boolean, String> lookupCallback;

    public RelayClient(
            PhoneConfigManager configManager,
            IdentityManager identityManager,
            ContactManager contactManager,
            ChatStorageManager chatStorage,
            VoiceCallController callController
    ) {
        this.configManager = configManager;
        this.identityManager = identityManager;
        this.contactManager = contactManager;
        this.chatStorage = chatStorage;
        this.callController = callController;
    }

    public void setUiSink(UiEventSink uiSink) {
        this.uiSink = uiSink;
    }

    public ConnectionStatus getStatus() {
        return status;
    }

    public String getStatusDetail() {
        return statusDetail;
    }

    public void start() {
        shuttingDown.set(false);
        if (configManager.get().autoConnectRelay) {
            connectNow();
        }
        scheduler.scheduleAtFixedRate(this::periodicPresenceSync, 15, 20, TimeUnit.SECONDS);
    }

    public void shutdown() {
        shuttingDown.set(true);
        closeCurrentSocket();
        scheduler.shutdownNow();
    }

    public synchronized void connectNow() {
        if (shuttingDown.get()) return;
        closeCurrentSocket();

        String rawUrl = configManager.get().relayUrl.trim();
        URI uri;
        try {
            uri = URI.create(rawUrl);
            String scheme = uri.getScheme();
            if (scheme == null || (!scheme.equalsIgnoreCase("ws") && !scheme.equalsIgnoreCase("wss"))) {
                status = ConnectionStatus.DISCONNECTED;
                statusDetail = "Invalid URL scheme (use ws:// or wss://)";
                return;
            }
        } catch (Exception e) {
            status = ConnectionStatus.DISCONNECTED;
            statusDetail = "Invalid Relay URL";
            return;
        }

        status = ConnectionStatus.CONNECTING;
        statusDetail = "Connecting...";
        httpClient.newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(8))
                .buildAsync(uri, new ListenerImpl())
                .whenComplete((ws, err) -> {
                    if (err != null) {
                        status = ConnectionStatus.DISCONNECTED;
                        statusDetail = "Offline (retrying)";
                        scheduleReconnect();
                    } else {
                        this.webSocket = ws;
                    }
                });
    }

    private void closeCurrentSocket() {
        WebSocket ws = this.webSocket;
        this.webSocket = null;
        if (ws != null) {
            try {
                ws.sendClose(WebSocket.NORMAL_CLOSURE, "bye");
            } catch (Exception ignored) {
            }
        }
    }

    private void scheduleReconnect() {
        if (shuttingDown.get() || !configManager.get().autoConnectRelay) return;
        if (!reconnectScheduled.compareAndSet(false, true)) return;

        int delaySec = Math.min(15, 2 + reconnectAttempt * 2);
        reconnectAttempt = Math.min(reconnectAttempt + 1, 6);
        scheduler.schedule(() -> {
            reconnectScheduled.set(false);
            if (!shuttingDown.get() && status == ConnectionStatus.DISCONNECTED) {
                connectNow();
            }
        }, delaySec, TimeUnit.SECONDS);
    }

    public void updateWorldStatus(String serverLabel) {
        this.currentServerLabel = (serverLabel == null || serverLabel.isBlank()) ? "Main Menu" : serverLabel;
        periodicPresenceSync();
    }

    private void periodicPresenceSync() {
        if (status != ConnectionStatus.CONNECTED) return;
        JsonObject msg = new JsonObject();
        msg.addProperty("type", "presence_update");
        msg.addProperty("ign", identityManager.getCurrentIgn());
        msg.addProperty("serverStatus", currentServerLabel);
        List<String> watchCodes = new ArrayList<>();
        List<String> watchIgns = new ArrayList<>();
        for (Contact c : contactManager.listContacts()) {
            if (!c.friendCode.isBlank()) watchCodes.add(c.friendCode);
            if (!c.ign.isBlank()) watchIgns.add(c.ign);
        }
        msg.add("watchCodes", RelayProtocol.toStringArray(watchCodes));
        msg.add("watchIgns", RelayProtocol.toStringArray(watchIgns));
        msg.add("blocked", RelayProtocol.toStringArray(contactManager.listBlocked()));
        sendJson(msg);
    }

    public void lookupContactOnRelay(String codeOrIgn, BiConsumer<Boolean, String> callback) {
        this.lookupCallback = callback;
        JsonObject msg = new JsonObject();
        msg.addProperty("type", "lookup_user");
        msg.addProperty("query", codeOrIgn == null ? "" : codeOrIgn.trim());
        sendJson(msg);
    }

    public void syncBlockList() {
        if (status != ConnectionStatus.CONNECTED) return;
        JsonObject msg = new JsonObject();
        msg.addProperty("type", "block_update");
        msg.add("blocked", RelayProtocol.toStringArray(contactManager.listBlocked()));
        sendJson(msg);
    }

    public void sendChatMessage(Conversation conv, ChatMessage message, byte[] optionalImageBytes) {
        if (conv == null || message == null) return;
        JsonObject pkt = new JsonObject();
        pkt.addProperty("type", conv.group ? "group_msg" : "dm_send");
        pkt.addProperty("conversationId", conv.conversationId);
        pkt.addProperty("messageId", message.messageId);
        pkt.addProperty("senderCode", identityManager.getFriendCode());
        pkt.addProperty("senderIgn", identityManager.getCurrentIgn());
        pkt.addProperty("kind", message.kind.name());
        pkt.addProperty("text", message.text);
        pkt.addProperty("timestamp", message.timestampEpochMs);

        if (conv.group) {
            pkt.addProperty("groupTitle", conv.title);
            pkt.add("members", RelayProtocol.toStringArray(conv.memberCodes));
        } else {
            pkt.addProperty("targetCode", conv.peerFriendCode);
        }

        if (message.kind == ChatMessage.Kind.COORDS) {
            pkt.addProperty("coordX", message.coordX);
            pkt.addProperty("coordY", message.coordY);
            pkt.addProperty("coordZ", message.coordZ);
            pkt.addProperty("dimension", message.dimension);
        } else if (message.kind == ChatMessage.Kind.IMAGE && optionalImageBytes != null) {
            pkt.addProperty("imageId", message.imageId);
            pkt.addProperty("imageWidth", message.imageWidth);
            pkt.addProperty("imageHeight", message.imageHeight);
            pkt.addProperty("imageBase64", Base64.getEncoder().encodeToString(optionalImageBytes));
        }
        sendJson(pkt);
    }

    public void sendTyping(Conversation conv) {
        if (conv == null || status != ConnectionStatus.CONNECTED) return;
        JsonObject pkt = new JsonObject();
        pkt.addProperty("type", "typing");
        pkt.addProperty("conversationId", conv.conversationId);
        pkt.addProperty("senderCode", identityManager.getFriendCode());
        pkt.addProperty("senderIgn", identityManager.getCurrentIgn());
        if (conv.group) {
            pkt.add("members", RelayProtocol.toStringArray(conv.memberCodes));
        } else {
            pkt.addProperty("targetCode", conv.peerFriendCode);
        }
        sendJson(pkt);
    }

    public void sendCallRing(String callId, String targetCode, String targetIgn) {
        JsonObject pkt = new JsonObject();
        pkt.addProperty("type", "call_ring");
        pkt.addProperty("callId", callId);
        pkt.addProperty("targetCode", targetCode);
        pkt.addProperty("targetIgn", targetIgn == null ? "" : targetIgn);
        sendJson(pkt);
    }

    public void sendCallAddPeer(String callId, String targetCode, String targetIgn) {
        JsonObject pkt = new JsonObject();
        pkt.addProperty("type", "call_add_peer");
        pkt.addProperty("callId", callId);
        pkt.addProperty("targetCode", targetCode);
        pkt.addProperty("targetIgn", targetIgn == null ? "" : targetIgn);
        sendJson(pkt);
    }

    public void sendCallAnswer(String callId, String callerCode) {
        JsonObject pkt = new JsonObject();
        pkt.addProperty("type", "call_answer");
        pkt.addProperty("callId", callId);
        pkt.addProperty("callerCode", callerCode);
        sendJson(pkt);
    }

    public void sendCallDecline(String callId, String callerCode, String reason) {
        JsonObject pkt = new JsonObject();
        pkt.addProperty("type", "call_decline");
        pkt.addProperty("callId", callId);
        pkt.addProperty("callerCode", callerCode);
        pkt.addProperty("reason", reason);
        sendJson(pkt);
    }

    public void sendCallHangup(String callId) {
        JsonObject pkt = new JsonObject();
        pkt.addProperty("type", "call_hangup");
        pkt.addProperty("callId", callId);
        sendJson(pkt);
    }

    public void sendCallSvcSync(String callId, String groupUuid, String groupName, String password) {
        JsonObject pkt = new JsonObject();
        pkt.addProperty("type", "call_svc_sync");
        pkt.addProperty("callId", callId);
        pkt.addProperty("groupUuid", groupUuid);
        pkt.addProperty("groupName", groupName);
        pkt.addProperty("password", password);
        sendJson(pkt);
    }

    public void sendCallMediaFlags(String callId, boolean muted, boolean deafened, boolean cameraEnabled) {
        JsonObject pkt = new JsonObject();
        pkt.addProperty("type", "call_media_flags");
        pkt.addProperty("callId", callId);
        pkt.addProperty("muted", muted);
        pkt.addProperty("deafened", deafened);
        pkt.addProperty("cameraEnabled", cameraEnabled);
        sendJson(pkt);
    }

    public void sendCallOpusAudio(String callId, byte[] opusBytes) {
        if (status != ConnectionStatus.CONNECTED || opusBytes == null || opusBytes.length == 0) return;
        JsonObject pkt = new JsonObject();
        pkt.addProperty("type", "call_audio_opus");
        pkt.addProperty("callId", callId);
        pkt.addProperty("opusBase64", Base64.getEncoder().encodeToString(opusBytes));
        sendJson(pkt);
    }

    public void sendCallVideoFrame(String callId, byte[] jpegBytes) {
        if (status != ConnectionStatus.CONNECTED || jpegBytes == null || jpegBytes.length == 0) return;
        JsonObject pkt = new JsonObject();
        pkt.addProperty("type", "call_video_frame");
        pkt.addProperty("callId", callId);
        pkt.addProperty("jpegBase64", Base64.getEncoder().encodeToString(jpegBytes));
        sendJson(pkt);
    }

    private void sendJson(JsonObject obj) {
        WebSocket ws = this.webSocket;
        if (ws == null) return;
        String payload = RelayProtocol.GSON.toJson(obj);
        synchronized (ws) {
            try {
                ws.sendText(payload, true);
            } catch (Exception e) {
                LOGGER.debug("WebSocket sendText failed: {}", e.getMessage());
            }
        }
    }

    private void handleIncomingJson(String rawText) {
        JsonObject obj;
        try {
            obj = RelayProtocol.parseObject(rawText);
        } catch (Exception e) {
            return;
        }
        if (obj == null) return;
        String type = RelayProtocol.getString(obj, "type", "");

        switch (type) {
            case "hello_challenge" -> {
                status = ConnectionStatus.AUTHENTICATING;
                statusDetail = "Signing Ed25519 challenge...";
                String nonce = RelayProtocol.getString(obj, "nonce", "");
                long ts = System.currentTimeMillis();
                String ign = identityManager.getCurrentIgn();
                String sig = identityManager.signChallenge(nonce, ign, ts);

                JsonObject resp = new JsonObject();
                resp.addProperty("type", "auth_response");
                resp.addProperty("friendCode", identityManager.getFriendCode());
                resp.addProperty("ign", ign);
                resp.addProperty("publicKey", identityManager.getPublicKeyBase64());
                resp.addProperty("nonce", nonce);
                resp.addProperty("timestamp", ts);
                resp.addProperty("signature", sig);
                resp.addProperty("serverStatus", currentServerLabel);
                sendJson(resp);
            }
            case "auth_ok" -> {
                reconnectAttempt = 0;
                status = ConnectionStatus.CONNECTED;
                statusDetail = "Connected (" + identityManager.getFriendCode() + ")";
                periodicPresenceSync();
            }
            case "auth_error" -> {
                status = ConnectionStatus.DISCONNECTED;
                statusDetail = "Auth rejected: " + RelayProtocol.getString(obj, "reason", "invalid signature");
            }
            case "presence_batch" -> {
                if (obj.has("users") && obj.get("users").isJsonArray()) {
                    for (JsonElement el : obj.getAsJsonArray("users")) {
                        if (!el.isJsonObject()) continue;
                        JsonObject u = el.getAsJsonObject();
                        contactManager.updatePresence(
                                RelayProtocol.getString(u, "friendCode", ""),
                                RelayProtocol.getString(u, "ign", ""),
                                RelayProtocol.getString(u, "publicKey", ""),
                                RelayProtocol.getBool(u, "online", false),
                                RelayProtocol.getString(u, "serverStatus", "Online"),
                                ""
                        );
                    }
                }
            }
            case "lookup_result" -> {
                boolean found = RelayProtocol.getBool(obj, "found", false);
                String fc = RelayProtocol.getString(obj, "friendCode", "");
                String ign = RelayProtocol.getString(obj, "ign", "");
                String pub = RelayProtocol.getString(obj, "publicKey", "");
                boolean online = RelayProtocol.getBool(obj, "online", false);
                String srv = RelayProtocol.getString(obj, "serverStatus", "Offline");
                if (found && !fc.isBlank()) {
                    Contact c = contactManager.addOrUpdate(fc, ign, ign);
                    if (c != null) {
                        contactManager.updatePresence(fc, ign, pub, online, srv, "");
                    }
                }
                BiConsumer<Boolean, String> cb = this.lookupCallback;
                if (cb != null) {
                    cb.accept(found, found ? ("Added " + ign + " (" + fc + ")") : "User not currently registered on relay; saved locally");
                }
            }
            case "dm_receive", "group_msg" -> handleInboundChat(obj, "group_msg".equals(type));
            case "typing" -> {
                String senderCode = RelayProtocol.getString(obj, "senderCode", "");
                String senderIgn = RelayProtocol.getString(obj, "senderIgn", senderCode);
                if (!contactManager.isBlocked(senderCode, senderIgn)) {
                    String convId = RelayProtocol.getString(obj, "conversationId", "");
                    chatStorage.markTyping(convId, senderIgn);
                }
            }
            case "call_ring" -> {
                String callId = RelayProtocol.getString(obj, "callId", "");
                String callerCode = RelayProtocol.getString(obj, "callerCode", "");
                String callerIgn = RelayProtocol.getString(obj, "callerIgn", callerCode);
                List<String> peers = RelayProtocol.getStringList(obj, "participants");
                callController.onIncomingRing(callId, callerCode, callerIgn, peers);
            }
            case "call_answer" -> {
                callController.onPeerAnswered(
                        RelayProtocol.getString(obj, "callId", ""),
                        RelayProtocol.getString(obj, "peerCode", ""),
                        RelayProtocol.getString(obj, "peerIgn", "")
                );
            }
            case "call_decline" -> {
                callController.onPeerDeclinedOrLeft(
                        RelayProtocol.getString(obj, "callId", ""),
                        RelayProtocol.getString(obj, "peerCode", ""),
                        RelayProtocol.getBool(obj, "endCall", false)
                );
            }
            case "call_hangup" -> {
                callController.onPeerDeclinedOrLeft(
                        RelayProtocol.getString(obj, "callId", ""),
                        RelayProtocol.getString(obj, "peerCode", ""),
                        RelayProtocol.getBool(obj, "endCall", true)
                );
            }
            case "call_state" -> {
                String callId = RelayProtocol.getString(obj, "callId", "");
                List<VoiceCallController.Participant> list = new ArrayList<>();
                if (obj.has("members") && obj.get("members").isJsonArray()) {
                    JsonArray arr = obj.getAsJsonArray("members");
                    for (JsonElement el : arr) {
                        if (!el.isJsonObject()) continue;
                        JsonObject m = el.getAsJsonObject();
                        VoiceCallController.Participant p = new VoiceCallController.Participant(
                                RelayProtocol.getString(m, "friendCode", ""),
                                RelayProtocol.getString(m, "ign", ""),
                                RelayProtocol.getBool(m, "joined", true)
                        );
                        p.muted = RelayProtocol.getBool(m, "muted", false);
                        p.deafened = RelayProtocol.getBool(m, "deafened", false);
                        p.cameraEnabled = RelayProtocol.getBool(m, "cameraEnabled", false);
                        list.add(p);
                    }
                }
                callController.onCallMembersState(callId, list);
            }
            case "call_svc_sync" -> {
                callController.onSvcGroupSync(
                        RelayProtocol.getString(obj, "callId", ""),
                        RelayProtocol.getString(obj, "groupUuid", ""),
                        RelayProtocol.getString(obj, "groupName", ""),
                        RelayProtocol.getString(obj, "password", "")
                );
            }
            case "call_audio_opus" -> {
                String b64 = RelayProtocol.getString(obj, "opusBase64", "");
                if (!b64.isEmpty()) {
                    try {
                        byte[] opus = Base64.getDecoder().decode(b64);
                        callController.onInboundOpusAudio(
                                RelayProtocol.getString(obj, "callId", ""),
                                RelayProtocol.getString(obj, "senderCode", ""),
                                opus
                        );
                    } catch (IllegalArgumentException ignored) {
                    }
                }
            }
            case "call_video_frame" -> {
                String senderCode = RelayProtocol.getString(obj, "senderCode", "");
                if (contactManager.isBlocked(senderCode, null)) return;
                String b64 = RelayProtocol.getString(obj, "jpegBase64", "");
                UiEventSink sink = this.uiSink;
                if (!b64.isEmpty() && sink != null) {
                    try {
                        byte[] jpeg = Base64.getDecoder().decode(b64);
                        sink.onCallVideoFrame(RelayProtocol.getString(obj, "callId", ""), senderCode, jpeg);
                    } catch (IllegalArgumentException ignored) {
                    }
                }
            }
            default -> {
            }
        }
    }

    private void handleInboundChat(JsonObject obj, boolean isGroup) {
        String senderCode = RelayProtocol.getString(obj, "senderCode", "");
        String senderIgn = RelayProtocol.getString(obj, "senderIgn", senderCode);
        if (contactManager.isBlocked(senderCode, senderIgn)) {
            return;
        }
        if (senderCode.equalsIgnoreCase(identityManager.getFriendCode())) {
            return;
        }

        contactManager.addOrUpdate(senderCode, senderIgn, senderIgn);

        Conversation conv;
        if (isGroup) {
            String convId = RelayProtocol.getString(obj, "conversationId", "grp_" + UUID.randomUUID());
            String title = RelayProtocol.getString(obj, "groupTitle", "Group Chat");
            List<String> members = RelayProtocol.getStringList(obj, "members");
            conv = chatStorage.getOrCreateGroup(convId, title, members);
        } else {
            conv = chatStorage.getOrCreateDm(identityManager.getFriendCode(), senderCode, senderIgn);
        }

        chatStorage.clearTyping(conv.conversationId, senderIgn);

        String msgId = RelayProtocol.getString(obj, "messageId", UUID.randomUUID().toString());
        String kindStr = RelayProtocol.getString(obj, "kind", "TEXT");
        String text = RelayProtocol.getString(obj, "text", "");
        long ts = RelayProtocol.getLong(obj, "timestamp", System.currentTimeMillis());

        ChatMessage msg;
        if ("COORDS".equalsIgnoreCase(kindStr)) {
            msg = ChatMessage.coords(
                    msgId,
                    senderCode,
                    senderIgn,
                    RelayProtocol.getInt(obj, "coordX", 0),
                    RelayProtocol.getInt(obj, "coordY", 64),
                    RelayProtocol.getInt(obj, "coordZ", 0),
                    RelayProtocol.getString(obj, "dimension", "minecraft:overworld"),
                    ts
            );
        } else if ("IMAGE".equalsIgnoreCase(kindStr)) {
            String imageId = RelayProtocol.getString(obj, "imageId", "img_" + UUID.randomUUID());
            int w = RelayProtocol.getInt(obj, "imageWidth", 256);
            int h = RelayProtocol.getInt(obj, "imageHeight", 144);
            String b64 = RelayProtocol.getString(obj, "imageBase64", "");
            if (!b64.isEmpty()) {
                try {
                    byte[] imgBytes = Base64.getDecoder().decode(b64);
                    chatStorage.saveMediaBytesAsync(imageId, imgBytes);
                    UiEventSink sink = this.uiSink;
                    if (sink != null) {
                        sink.onPhotoAttachmentBytes(imageId, imgBytes);
                    }
                } catch (IllegalArgumentException ignored) {
                }
            }
            msg = ChatMessage.image(msgId, senderCode, senderIgn, imageId, w, h, text, ts);
        } else {
            msg = ChatMessage.text(msgId, senderCode, senderIgn, text, ts);
        }

        UiEventSink sink = this.uiSink;
        boolean currentlyViewing = sink != null && conv.conversationId.equals(sink.getOpenConversationId());
        if (chatStorage.appendMessage(conv.conversationId, msg, !currentlyViewing) && sink != null && !currentlyViewing) {
            String toastTitle = isGroup ? (conv.title + " • " + senderIgn) : senderIgn;
            sink.onToastNotification(toastTitle, msg.text, conv.conversationId);
        }
    }

    private final class ListenerImpl implements WebSocket.Listener {
        private final StringBuilder buffer = new StringBuilder();

        @Override
        public void onOpen(WebSocket webSocket) {
            webSocket.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            buffer.append(data);
            if (last) {
                String full = buffer.toString();
                buffer.setLength(0);
                try {
                    handleIncomingJson(full);
                } catch (Exception e) {
                    LOGGER.warn("Error handling relay packet", e);
                }
            }
            webSocket.request(1);
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            status = ConnectionStatus.DISCONNECTED;
            statusDetail = "Disconnected";
            scheduleReconnect();
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            status = ConnectionStatus.DISCONNECTED;
            statusDetail = "Connection lost";
            scheduleReconnect();
        }
    }
}
