package dev.clientphone.voice;

import de.maxhenkel.voicechat.VoicechatClient;
import de.maxhenkel.voicechat.api.Group;
import de.maxhenkel.voicechat.api.VoicechatClientApi;
import de.maxhenkel.voicechat.net.ClientServerNetManager;
import de.maxhenkel.voicechat.net.CreateGroupPacket;
import de.maxhenkel.voicechat.net.JoinGroupPacket;
import de.maxhenkel.voicechat.net.LeaveGroupPacket;
import de.maxhenkel.voicechat.voice.client.ClientManager;
import de.maxhenkel.voicechat.voice.client.ClientPlayerStateManager;
import de.maxhenkel.voicechat.voice.client.ClientVoicechat;
import de.maxhenkel.voicechat.voice.common.ClientGroup;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collection;
import java.util.UUID;

/**
 * Mode A native Simple Voice Chat bridge: creates/joins/leaves private password-protected SVC
 * groups on servers that run Simple Voice Chat, and syncs mute, deafen, per-caller volume, and
 * real-time speaking indicators.
 */
public final class SvcBridge {
    private static final Logger LOGGER = LoggerFactory.getLogger("ClientPhone/SvcBridge");

    private SvcBridge() {
    }

    public static boolean isSvcConnected() {
        try {
            if (!ClientPhoneVoicechatPlugin.isServerVoicechatConnected()) {
                return false;
            }
            ClientVoicechat client = ClientManager.getClient();
            return client != null && client.getConnection() != null && client.getConnection().isInitialized();
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean createPrivateCallGroup(String groupName, String password, boolean isolated) {
        try {
            if (!isSvcConnected()) return false;
            String safeName = groupName.length() > 24 ? groupName.substring(0, 24) : groupName;
            Group.Type type = isolated ? Group.Type.ISOLATED : Group.Type.OPEN;
            ClientServerNetManager.sendToServer(new CreateGroupPacket(safeName, password, type));
            LOGGER.info("Requested SVC private call group '{}' (isolated={})", safeName, isolated);
            return true;
        } catch (Throwable t) {
            LOGGER.warn("Failed to create SVC group", t);
            return false;
        }
    }

    public static boolean joinCallGroup(UUID groupUuid, String password) {
        if (groupUuid == null) return false;
        try {
            if (!isSvcConnected()) return false;
            ClientServerNetManager.sendToServer(new JoinGroupPacket(groupUuid, password));
            LOGGER.info("Joined SVC call group {}", groupUuid);
            return true;
        } catch (Throwable t) {
            LOGGER.warn("Failed to join SVC group {}", groupUuid, t);
            return false;
        }
    }

    public static UUID findGroupUuidByName(String groupName) {
        if (groupName == null || groupName.isBlank()) return null;
        try {
            Collection<ClientGroup> groups = ClientManager.getGroupManager().getGroups();
            for (ClientGroup g : groups) {
                if (g != null && groupName.equals(g.getName())) {
                    return g.getId();
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    public static UUID getCurrentGroupId() {
        try {
            VoicechatClientApi api = ClientPhoneVoicechatPlugin.getClientApi();
            if (api != null && api.getGroup() != null) {
                return api.getGroup().getId();
            }
            return ClientManager.getPlayerStateManager().getGroupID();
        } catch (Throwable t) {
            return null;
        }
    }

    public static void leaveCurrentGroup() {
        try {
            if (getCurrentGroupId() != null) {
                ClientServerNetManager.sendToServer(new LeaveGroupPacket());
                LOGGER.info("Left SVC call group");
            }
        } catch (Throwable t) {
            LOGGER.debug("Could not send LeaveGroupPacket", t);
        }
    }

    public static void setMuted(boolean muted) {
        try {
            ClientPlayerStateManager state = ClientManager.getPlayerStateManager();
            if (state.isMuted() != muted) {
                state.setMuted(muted);
            }
        } catch (Throwable ignored) {
        }
    }

    public static boolean isMuted() {
        try {
            return ClientManager.getPlayerStateManager().isMuted();
        } catch (Throwable t) {
            return false;
        }
    }

    public static void setDeafened(boolean deafened) {
        try {
            ClientPlayerStateManager state = ClientManager.getPlayerStateManager();
            if (state.isDisabled() != deafened) {
                state.setDisabled(deafened);
            }
        } catch (Throwable ignored) {
        }
    }

    public static boolean isDeafened() {
        try {
            return ClientManager.getPlayerStateManager().isDisabled();
        } catch (Throwable t) {
            return false;
        }
    }

    public static void setPeerVolume(UUID peerMcUuid, float volumeMultiplier) {
        if (peerMcUuid == null) return;
        try {
            if (VoicechatClient.PLAYER_VOLUME_CONFIG != null) {
                VoicechatClient.PLAYER_VOLUME_CONFIG.setVolume(peerMcUuid, Math.clamp(volumeMultiplier, 0.0f, 2.0f));
                VoicechatClient.PLAYER_VOLUME_CONFIG.save();
            }
        } catch (Throwable t) {
            LOGGER.debug("Failed to sync peer volume to SVC", t);
        }
    }

    public static boolean isLocalTalking() {
        try {
            ClientVoicechat client = ClientManager.getClient();
            return client != null && client.getMicThread() != null && client.getMicThread().isTalking();
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean isPeerTalking(UUID peerMcUuid) {
        if (peerMcUuid == null) return false;
        try {
            ClientVoicechat client = ClientManager.getClient();
            return client != null && client.getTalkCache().isTalking(peerMcUuid);
        } catch (Throwable t) {
            return false;
        }
    }
}
