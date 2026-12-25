package dev.clientphone.storage;

import java.util.ArrayList;
import java.util.List;

/**
 * Represents either a 1-on-1 DM thread or a multi-member Group Chat persisted in
 * {@code .minecraft/config/clientphone/chats/<conversationId>.json}.
 */
public final class Conversation {
    public String conversationId = "";
    public boolean group = false;
    public String title = "";
    public String peerFriendCode = ""; // For 1-on-1 DMs
    public List<String> memberCodes = new ArrayList<>();
    public List<ChatMessage> messages = new ArrayList<>();
    public int unreadCount = 0;
    public long lastActivityEpochMs = 0L;

    public Conversation() {
    }

    public String previewLine() {
        if (messages == null || messages.isEmpty()) {
            return group ? "Group created" : "No messages yet";
        }
        ChatMessage last = messages.get(messages.size() - 1);
        return last.text == null ? "" : last.text;
    }
}
