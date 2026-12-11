package dev.clientphone.voice;

import dev.clientphone.config.PhoneConfigManager;
import dev.clientphone.identity.IdentityManager;
import dev.clientphone.network.RelayClient;
import dev.clientphone.storage.Contact;
import dev.clientphone.storage.ContactManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Coordinates 1-on-1 and merged multi-person phone/FaceTime calls across Mode A (Simple Voice Chat
 * private password-protected groups) and Mode B (pure-Java Concentus Opus relay streaming).
 */
public final class VoiceCallController {
    private static final Logger LOGGER = LoggerFactory.getLogger("ClientPhone/Call");
    private static final SecureRandom RNG = new SecureRandom();

    public enum State {
        IDLE,
        OUTGOING_RINGING,
        INCOMING_RINGING,
        ACTIVE
    }

    public enum BackendMode {
        NONE,
        SVC_GROUP,
        OPUS_RELAY
    }

    public static final class Participant {
        public final String friendCode;
        public volatile String ign;
        public volatile boolean joined;
        public volatile boolean muted;
        public volatile boolean deafened;
        public volatile boolean cameraEnabled;
        public volatile long lastVideoFrameMs;

        public Participant(String friendCode, String ign, boolean joined) {
            this.friendCode = IdentityManager.normalizeFriendCode(friendCode);
            this.ign = ign == null || ign.isBlank() ? this.friendCode : ign;
            this.joined = joined;
        }
    }

    private final PhoneConfigManager configManager;
    private final IdentityManager identityManager;
    private final ContactManager contactManager;
    private final OpusRelayAudioEngine opusEngine;

    private volatile RelayClient relayClient;
    private volatile Runnable onRingStartCallback;
    private volatile Runnable onRingStopCallback;
    private volatile Runnable onCallEndSoundCallback;

    private volatile State state = State.IDLE;
    private volatile BackendMode backendMode = BackendMode.NONE;
    private volatile String activeCallId = "";
    private volatile String hostFriendCode = "";
    private volatile String incomingCallerCode = "";
    private volatile String incomingCallerIgn = "";
    private volatile long callStartedAtMs = 0L;
    private volatile long ringingStartedAtMs = 0L;

    private volatile boolean localMuted = false;
    private volatile boolean localDeafened = false;
    private volatile boolean localCameraEnabled = false;
    private volatile boolean selfieCameraMode = false;

    // Mode A SVC group metadata
    private volatile String expectedSvcGroupName = "";
    private volatile String svcGroupPassword = "";
    private volatile UUID svcGroupUuid = null;

    private final Map<String, Participant> participants = new ConcurrentHashMap<>();

    public VoiceCallController(
            PhoneConfigManager configManager,
            IdentityManager identityManager,
            ContactManager contactManager
    ) {
        this.configManager = configManager;
        this.identityManager = identityManager;
        this.contactManager = contactManager;
        this.opusEngine = new OpusRelayAudioEngine(configManager);

        ClientPhoneVoicechatPlugin.setGroupJoinListener((groupId, groupName) -> {
            if (state == State.ACTIVE && groupName != null && groupName.equals(expectedSvcGroupName)) {
                this.svcGroupUuid = groupId;
                RelayClient rc = this.relayClient;
                if (rc != null && !activeCallId.isEmpty()) {
                    rc.sendCallSvcSync(activeCallId, groupId.toString(), expectedSvcGroupName, svcGroupPassword);
                }
            }
        });
    }

    public void bindRelay(RelayClient relayClient) {
        this.relayClient = relayClient;
    }

    public void setSoundCallbacks(Runnable onRingStart, Runnable onRingStop, Runnable onCallEnd) {
        this.onRingStartCallback = onRingStart;
        this.onRingStopCallback = onRingStop;
        this.onCallEndSoundCallback = onCallEnd;
    }

    public State getState() {
        return state;
    }

    public BackendMode getBackendMode() {
        return backendMode;
    }

    public String getActiveCallId() {
        return activeCallId;
    }

    public String getIncomingCallerCode() {
        return incomingCallerCode;
    }

    public String getIncomingCallerIgn() {
        return incomingCallerIgn;
    }

    public long getCallDurationSeconds() {
        if (state != State.ACTIVE || callStartedAtMs <= 0L) return 0L;
        return Math.max(0L, (System.currentTimeMillis() - callStartedAtMs) / 1000L);
    }

    public boolean isLocalMuted() {
        return localMuted;
    }

    public boolean isLocalDeafened() {
        return localDeafened;
    }

    public boolean isLocalCameraEnabled() {
        return localCameraEnabled;
    }

    public boolean isSelfieCameraMode() {
        return selfieCameraMode;
    }

    public List<Participant> listParticipants() {
        return new ArrayList<>(participants.values());
    }

    public synchronized boolean startOutgoingCall(String targetCodeOrIgn) {
        if (state != State.IDLE || relayClient == null) {
            return false;
        }
        Contact c = contactManager.findByCodeOrIgn(targetCodeOrIgn);
        String peerCode = c != null && !c.friendCode.isBlank()
                ? c.friendCode
                : IdentityManager.normalizeFriendCode(targetCodeOrIgn);
        String peerIgn = c != null && !c.ign.isBlank() ? c.ign : targetCodeOrIgn;
        if (peerCode.isBlank()) return false;

        resetCallFields();
        this.activeCallId = "call_" + UUID.randomUUID().toString().substring(0, 8);
        this.hostFriendCode = identityManager.getFriendCode();
        this.state = State.OUTGOING_RINGING;
        this.ringingStartedAtMs = System.currentTimeMillis();
        participants.put(peerCode, new Participant(peerCode, peerIgn, false));

        relayClient.sendCallRing(activeCallId, peerCode, peerIgn);
        return true;
    }

    /**
     * "Add Person" button during an active 1-on-1 or group call: rings an additional contact and
     * merges them into the active call session when they answer.
     */
    public synchronized boolean addPersonToActiveCall(String targetCodeOrIgn) {
        if ((state != State.ACTIVE && state != State.OUTGOING_RINGING) || relayClient == null || activeCallId.isEmpty()) {
            return false;
        }
        Contact c = contactManager.findByCodeOrIgn(targetCodeOrIgn);
        String peerCode = c != null && !c.friendCode.isBlank()
                ? c.friendCode
                : IdentityManager.normalizeFriendCode(targetCodeOrIgn);
        String peerIgn = c != null && !c.ign.isBlank() ? c.ign : targetCodeOrIgn;
        if (peerCode.isBlank() || peerCode.equalsIgnoreCase(identityManager.getFriendCode())) {
            return false;
        }
        participants.computeIfAbsent(peerCode, k -> new Participant(peerCode, peerIgn, false));
        relayClient.sendCallAddPeer(activeCallId, peerCode, peerIgn);
        return true;
    }

    public synchronized void onIncomingRing(String callId, String callerCode, String callerIgn, List<String> existingPeerCodes) {
        if (contactManager.isBlocked(callerCode, callerIgn)) {
            if (relayClient != null) {
                relayClient.sendCallDecline(callId, callerCode, "busy");
            }
            return;
        }
        if (state != State.IDLE) {
            if (relayClient != null) {
                relayClient.sendCallDecline(callId, callerCode, "busy");
            }
            return;
        }
        resetCallFields();
        this.activeCallId = callId;
        this.hostFriendCode = IdentityManager.normalizeFriendCode(callerCode);
        this.incomingCallerCode = this.hostFriendCode;
        this.incomingCallerIgn = (callerIgn == null || callerIgn.isBlank()) ? callerCode : callerIgn;
        this.state = State.INCOMING_RINGING;
        this.ringingStartedAtMs = System.currentTimeMillis();

        participants.put(this.incomingCallerCode, new Participant(this.incomingCallerCode, this.incomingCallerIgn, true));
        if (existingPeerCodes != null) {
            for (String code : existingPeerCodes) {
                String norm = IdentityManager.normalizeFriendCode(code);
                if (!norm.isEmpty() && !norm.equalsIgnoreCase(identityManager.getFriendCode())) {
                    Contact c = contactManager.findByCodeOrIgn(norm);
                    participants.putIfAbsent(norm, new Participant(norm, c != null ? c.bestTitle() : norm, true));
                }
            }
        }
        if (onRingStartCallback != null) {
            onRingStartCallback.run();
        }
    }

    public synchronized void answerIncomingCall() {
        if (state != State.INCOMING_RINGING || relayClient == null) {
            return;
        }
        if (onRingStopCallback != null) onRingStopCallback.run();
        this.state = State.ACTIVE;
        this.callStartedAtMs = System.currentTimeMillis();
        relayClient.sendCallAnswer(activeCallId, incomingCallerCode);
        activateAudioBackend(false);
    }

    public synchronized void declineIncomingCall() {
        if (state != State.INCOMING_RINGING) {
            return;
        }
        if (onRingStopCallback != null) onRingStopCallback.run();
        String cid = activeCallId;
        String caller = incomingCallerCode;
        resetCallFields();
        if (relayClient != null && !cid.isEmpty()) {
            relayClient.sendCallDecline(cid, caller, "declined");
        }
    }

    public synchronized void onPeerAnswered(String callId, String peerCode, String peerIgn) {
        if (!callId.equals(activeCallId)) return;
        String norm = IdentityManager.normalizeFriendCode(peerCode);
        Participant p = participants.computeIfAbsent(norm, k -> new Participant(norm, peerIgn, true));
        p.joined = true;
        if (peerIgn != null && !peerIgn.isBlank()) p.ign = peerIgn;

        if (state == State.OUTGOING_RINGING) {
            state = State.ACTIVE;
            callStartedAtMs = System.currentTimeMillis();
            activateAudioBackend(true);
        } else if (state == State.ACTIVE) {
            // Merged a new person into an already-active call!
            recheckHybridBackendForNewPeer(norm);
            if (backendMode == BackendMode.SVC_GROUP && svcGroupUuid != null && relayClient != null) {
                relayClient.sendCallSvcSync(activeCallId, svcGroupUuid.toString(), expectedSvcGroupName, svcGroupPassword);
            }
        }
        applySavedPeerVolume(norm);
    }

    public synchronized void onPeerDeclinedOrLeft(String callId, String peerCode, boolean hangupEntireCall) {
        if (!callId.equals(activeCallId)) return;
        String norm = IdentityManager.normalizeFriendCode(peerCode);
        participants.remove(norm);
        if (hangupEntireCall || participants.isEmpty()) {
            terminateLocalCall(true);
        }
    }

    public synchronized void onCallMembersState(String callId, List<Participant> remoteMembers) {
        if (!callId.equals(activeCallId) || remoteMembers == null) return;
        String selfCode = identityManager.getFriendCode();
        for (Participant rm : remoteMembers) {
            if (rm.friendCode.equalsIgnoreCase(selfCode)) continue;
            Participant local = participants.computeIfAbsent(
                    rm.friendCode,
                    k -> new Participant(rm.friendCode, rm.ign, rm.joined)
            );
            local.ign = rm.ign;
            local.joined = rm.joined;
            local.muted = rm.muted;
            local.deafened = rm.deafened;
            local.cameraEnabled = rm.cameraEnabled;
            applySavedPeerVolume(rm.friendCode);
        }
    }

    public synchronized void onSvcGroupSync(String callId, String groupUuidStr, String groupName, String password) {
        if (!callId.equals(activeCallId) || state != State.ACTIVE) return;
        if (!configManager.get().preferSvcWhenAvailable || !SvcBridge.isSvcConnected()) {
            ensureOpusFallbackRunning();
            return;
        }
        try {
            UUID gid = UUID.fromString(groupUuidStr);
            this.svcGroupUuid = gid;
            this.expectedSvcGroupName = groupName == null ? "" : groupName;
            this.svcGroupPassword = password == null ? "" : password;
            if (SvcBridge.joinCallGroup(gid, this.svcGroupPassword)) {
                this.backendMode = BackendMode.SVC_GROUP;
                opusEngine.stop();
                LOGGER.info("Switched active call {} to Mode A SVC private group {}", callId, gid);
            } else {
                ensureOpusFallbackRunning();
            }
        } catch (IllegalArgumentException e) {
            ensureOpusFallbackRunning();
        }
    }

    public void onInboundOpusAudio(String callId, String senderCode, byte[] opusBytes) {
        if (!callId.equals(activeCallId) || state != State.ACTIVE) return;
        if (contactManager.isBlocked(senderCode, null)) return;
        if (!opusEngine.isRunning()) {
            // Peer is sending Mode B Opus packets (e.g. non-SVC server or cross-server bridge)
            ensureOpusFallbackRunning();
        }
        opusEngine.pushInboundOpusFrame(senderCode, opusBytes);
    }

    public synchronized void hangUp() {
        if (state == State.IDLE) return;
        if (state == State.INCOMING_RINGING) {
            declineIncomingCall();
            return;
        }
        String cid = activeCallId;
        terminateLocalCall(true);
        if (relayClient != null && !cid.isEmpty()) {
            relayClient.sendCallHangup(cid);
        }
    }

    public synchronized void toggleMute() {
        localMuted = !localMuted;
        opusEngine.setMuted(localMuted);
        if (backendMode == BackendMode.SVC_GROUP) {
            SvcBridge.setMuted(localMuted);
        }
        broadcastLocalMediaFlags();
    }

    public synchronized void toggleDeafen() {
        localDeafened = !localDeafened;
        if (localDeafened) {
            localMuted = true;
        }
        opusEngine.setMuted(localMuted);
        opusEngine.setDeafened(localDeafened);
        if (backendMode == BackendMode.SVC_GROUP) {
            SvcBridge.setMuted(localMuted);
            SvcBridge.setDeafened(localDeafened);
        }
        broadcastLocalMediaFlags();
    }

    public synchronized void toggleCamera() {
        localCameraEnabled = !localCameraEnabled;
        broadcastLocalMediaFlags();
    }

    public synchronized void flipCameraSelfie() {
        selfieCameraMode = !selfieCameraMode;
    }

    public void setPeerVolume(String friendCode, float volume) {
        configManager.get().setCallerVolume(friendCode, volume);
        configManager.save();
        applySavedPeerVolume(friendCode);
    }

    public boolean isLocalTalking() {
        if (state != State.ACTIVE || localMuted) return false;
        if (backendMode == BackendMode.SVC_GROUP && SvcBridge.isLocalTalking()) {
            return true;
        }
        return opusEngine.isLocalTalking();
    }

    public boolean isPeerTalking(String friendCode) {
        if (state != State.ACTIVE || friendCode == null) return false;
        if (opusEngine.isPeerTalking(friendCode)) {
            return true;
        }
        if (backendMode == BackendMode.SVC_GROUP) {
            UUID uuid = contactManager.resolveMcUuid(friendCode);
            return uuid != null && SvcBridge.isPeerTalking(uuid);
        }
        return false;
    }

    public void tick() {
        // Timeout unanswered outgoing/incoming ring after 45 seconds
        if ((state == State.OUTGOING_RINGING || state == State.INCOMING_RINGING)
                && ringingStartedAtMs > 0L
                && System.currentTimeMillis() - ringingStartedAtMs > 45_000L) {
            hangUp();
        }
        // If we created an SVC group and groupUuid wasn't populated by event yet, check GroupManager
        if (state == State.ACTIVE && backendMode == BackendMode.SVC_GROUP
                && svcGroupUuid == null && !expectedSvcGroupName.isEmpty()) {
            UUID found = SvcBridge.findGroupUuidByName(expectedSvcGroupName);
            if (found != null) {
                svcGroupUuid = found;
                if (relayClient != null) {
                    relayClient.sendCallSvcSync(activeCallId, found.toString(), expectedSvcGroupName, svcGroupPassword);
                }
            }
        }
    }

    private void activateAudioBackend(boolean isHost) {
        boolean canUseSvc = configManager.get().preferSvcWhenAvailable
                && SvcBridge.isSvcConnected()
                && allJoinedPeersOnSameServer();

        if (canUseSvc && isHost) {
            this.expectedSvcGroupName = "CP-" + activeCallId.substring(Math.max(0, activeCallId.length() - 6));
            this.svcGroupPassword = randomPassword(10);
            if (SvcBridge.createPrivateCallGroup(
                    expectedSvcGroupName,
                    svcGroupPassword,
                    configManager.get().svcIsolatedGroup
            )) {
                this.backendMode = BackendMode.SVC_GROUP;
                SvcBridge.setMuted(localMuted);
                SvcBridge.setDeafened(localDeafened);
                return;
            }
        } else if (canUseSvc) {
            // Non-host starts Opus briefly until host's call_svc_sync packet arrives (usually <100 ms)
            ensureOpusFallbackRunning();
            return;
        }

        ensureOpusFallbackRunning();
    }

    private void recheckHybridBackendForNewPeer(String newPeerCode) {
        if (backendMode == BackendMode.SVC_GROUP) {
            Contact c = contactManager.findByCodeOrIgn(newPeerCode);
            if (c == null || !c.onSameServer) {
                // Merged peer is not on the same SVC server -> bridge seamlessly via Mode B Opus!
                ensureOpusFallbackRunning();
            }
        }
    }

    private boolean allJoinedPeersOnSameServer() {
        for (Participant p : participants.values()) {
            Contact c = contactManager.findByCodeOrIgn(p.friendCode);
            if (c == null || !c.onSameServer) {
                return false;
            }
        }
        return !participants.isEmpty();
    }

    private void ensureOpusFallbackRunning() {
        this.backendMode = BackendMode.OPUS_RELAY;
        opusEngine.setMuted(localMuted);
        opusEngine.setDeafened(localDeafened);
        opusEngine.start(opusPacket -> {
            RelayClient rc = this.relayClient;
            String cid = this.activeCallId;
            if (rc != null && state == State.ACTIVE && !cid.isEmpty()) {
                rc.sendCallOpusAudio(cid, opusPacket);
            }
        });
    }

    private void applySavedPeerVolume(String friendCode) {
        float vol = configManager.get().getCallerVolume(friendCode);
        UUID mcUuid = contactManager.resolveMcUuid(friendCode);
        if (mcUuid != null) {
            SvcBridge.setPeerVolume(mcUuid, vol);
        }
    }

    private void broadcastLocalMediaFlags() {
        RelayClient rc = this.relayClient;
        if (rc != null && !activeCallId.isEmpty() && state == State.ACTIVE) {
            rc.sendCallMediaFlags(activeCallId, localMuted, localDeafened, localCameraEnabled);
        }
    }

    public synchronized void terminateLocalCall(boolean playEndTone) {
        if (onRingStopCallback != null) onRingStopCallback.run();
        if (playEndTone && state == State.ACTIVE && onCallEndSoundCallback != null) {
            onCallEndSoundCallback.run();
        }
        opusEngine.stop();
        if (backendMode == BackendMode.SVC_GROUP) {
            SvcBridge.leaveCurrentGroup();
        }
        resetCallFields();
    }

    private void resetCallFields() {
        this.state = State.IDLE;
        this.backendMode = BackendMode.NONE;
        this.activeCallId = "";
        this.hostFriendCode = "";
        this.incomingCallerCode = "";
        this.incomingCallerIgn = "";
        this.callStartedAtMs = 0L;
        this.ringingStartedAtMs = 0L;
        this.localMuted = false;
        this.localDeafened = false;
        this.localCameraEnabled = false;
        this.expectedSvcGroupName = "";
        this.svcGroupPassword = "";
        this.svcGroupUuid = null;
        this.participants.clear();
    }

    private static String randomPassword(int len) {
        final String chars = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";
        StringBuilder sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) {
            sb.append(chars.charAt(RNG.nextInt(chars.length())));
        }
        return sb.toString();
    }
}
