package dev.clientphone.storage;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.clientphone.identity.IdentityManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Asynchronous local persistence for DMs, group chats, and received/sent compressed photo files
 * inside {@code .minecraft/config/clientphone/chats/} and {@code media/}.
 */
public final class ChatStorageManager {
    private static final Logger LOGGER = LoggerFactory.getLogger("ClientPhone/Chats");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final int MAX_MESSAGES_PER_CONVERSATION = 500;

    private final Path chatsDir;
    private final Path mediaDir;
    private final Map<String, Conversation> conversations = new ConcurrentHashMap<>();
    private final Map<String, Long> typingUntilByConvAndSender = new ConcurrentHashMap<>();
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "ClientPhone-ChatIO");
        t.setDaemon(true);
        return t;
    });

    public ChatStorageManager(Path configDir) {
        this.chatsDir = configDir.resolve("chats");
        this.mediaDir = configDir.resolve("media");
    }

    public Path getChatsDir() {
        return chatsDir;
    }

    public Path getMediaDir() {
        return mediaDir;
    }

    public synchronized void loadAll() {
        conversations.clear();
        try {
            Files.createDirectories(chatsDir);
            Files.createDirectories(mediaDir);
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(chatsDir, "*.json")) {
                for (Path file : stream) {
                    try {
                        Conversation conv = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), Conversation.class);
                        if (conv != null && conv.conversationId != null && !conv.conversationId.isBlank()) {
                            if (conv.messages == null) conv.messages = new ArrayList<>();
                            if (conv.memberCodes == null) conv.memberCodes = new ArrayList<>();
                            conversations.put(conv.conversationId, conv);
                        }
                    } catch (Exception e) {
                        LOGGER.warn("Skipping corrupt chat file {}", file.getFileName(), e);
                    }
                }
            }
        } catch (IOException e) {
            LOGGER.error("Failed to initialize chat storage directories", e);
        }
    }

    public static String dmConversationId(String codeA, String codeB) {
        String a = IdentityManager.normalizeFriendCode(codeA);
        String b = IdentityManager.normalizeFriendCode(codeB);
        return a.compareTo(b) <= 0 ? "dm_" + a + "_" + b : "dm_" + b + "_" + a;
    }

    public Conversation getOrCreateDm(String selfCode, String peerCode, String peerTitle) {
        String normPeer = IdentityManager.normalizeFriendCode(peerCode);
        String convId = dmConversationId(selfCode, normPeer);
        return conversations.computeIfAbsent(convId, id -> {
            Conversation c = new Conversation();
            c.conversationId = id;
            c.group = false;
            c.peerFriendCode = normPeer;
            c.title = (peerTitle == null || peerTitle.isBlank()) ? normPeer : peerTitle;
            c.memberCodes.add(IdentityManager.normalizeFriendCode(selfCode));
            c.memberCodes.add(normPeer);
            c.lastActivityEpochMs = System.currentTimeMillis();
            saveConversationAsync(c);
            return c;
        });
    }

    public Conversation getOrCreateGroup(String groupId, String title, List<String> members) {
        String safeId = groupId.startsWith("grp_") ? groupId : "grp_" + groupId;
        return conversations.compute(safeId, (id, existing) -> {
            Conversation c = existing != null ? existing : new Conversation();
            c.conversationId = id;
            c.group = true;
            if (title != null && !title.isBlank()) {
                c.title = title.trim();
            } else if (c.title == null || c.title.isBlank()) {
                c.title = "Group Chat";
            }
            if (members != null) {
                for (String m : members) {
                    String nm = IdentityManager.normalizeFriendCode(m);
                    if (!nm.isEmpty() && !c.memberCodes.contains(nm)) {
                        c.memberCodes.add(nm);
                    }
                }
            }
            if (c.lastActivityEpochMs == 0L) {
                c.lastActivityEpochMs = System.currentTimeMillis();
            }
            saveConversationAsync(c);
            return c;
        });
    }

    public Conversation getConversation(String conversationId) {
        if (conversationId == null) return null;
        return conversations.get(conversationId);
    }

    public List<Conversation> listConversations() {
        List<Conversation> out = new ArrayList<>(conversations.values());
        out.sort(Comparator.comparingLong((Conversation c) -> c.lastActivityEpochMs).reversed());
        return out;
    }

    public synchronized boolean appendMessage(String conversationId, ChatMessage message, boolean incrementUnread) {
        Conversation conv = conversations.get(conversationId);
        if (conv == null || message == null) return false;
        if (message.messageId == null || message.messageId.isBlank()) {
            message.messageId = UUID.randomUUID().toString();
        }
        // Deduplicate by messageId
        for (ChatMessage existing : conv.messages) {
            if (message.messageId.equals(existing.messageId)) {
                return false;
            }
        }
        conv.messages.add(message);
        while (conv.messages.size() > MAX_MESSAGES_PER_CONVERSATION) {
            conv.messages.remove(0);
        }
        conv.lastActivityEpochMs = Math.max(conv.lastActivityEpochMs, message.timestampEpochMs);
        if (incrementUnread) {
            conv.unreadCount++;
        }
        saveConversationAsync(conv);
        return true;
    }

    public synchronized void markRead(String conversationId) {
        Conversation conv = conversations.get(conversationId);
        if (conv != null && conv.unreadCount > 0) {
            conv.unreadCount = 0;
            saveConversationAsync(conv);
        }
    }

    public int getTotalUnreadCount() {
        int sum = 0;
        for (Conversation c : conversations.values()) {
            sum += Math.max(0, c.unreadCount);
        }
        return sum;
    }

    public void markTyping(String conversationId, String senderIgnOrCode) {
        if (conversationId == null || senderIgnOrCode == null) return;
        typingUntilByConvAndSender.put(conversationId + "|" + senderIgnOrCode, System.currentTimeMillis() + 4_000L);
    }

    public void clearTyping(String conversationId, String senderIgnOrCode) {
        if (conversationId == null || senderIgnOrCode == null) return;
        typingUntilByConvAndSender.remove(conversationId + "|" + senderIgnOrCode);
    }

    public String getTypingIndicator(String conversationId) {
        if (conversationId == null) return "";
        long now = System.currentTimeMillis();
        List<String> active = new ArrayList<>();
        typingUntilByConvAndSender.entrySet().removeIf(e -> e.getValue() < now);
        String prefix = conversationId + "|";
        for (Map.Entry<String, Long> e : typingUntilByConvAndSender.entrySet()) {
            if (e.getKey().startsWith(prefix) && e.getValue() >= now) {
                active.add(e.getKey().substring(prefix.length()));
            }
        }
        if (active.isEmpty()) return "";
        if (active.size() == 1) return active.get(0) + " is typing...";
        return active.size() + " people typing...";
    }

    public Path resolveMediaFile(String imageId) {
        String safe = sanitizeFileId(imageId);
        return mediaDir.resolve(safe + ".jpg");
    }

    public void saveMediaBytesAsync(String imageId, byte[] bytes) {
        if (imageId == null || bytes == null || bytes.length == 0) return;
        Path path = resolveMediaFile(imageId);
        ioExecutor.execute(() -> {
            try {
                Files.createDirectories(mediaDir);
                Files.write(path, bytes);
            } catch (IOException e) {
                LOGGER.warn("Failed to write media attachment {}", imageId, e);
            }
        });
    }

    public void saveConversationAsync(Conversation conv) {
        if (conv == null || conv.conversationId == null) return;
        String json;
        synchronized (this) {
            json = GSON.toJson(conv);
        }
        String fileStem = sanitizeFileId(conv.conversationId);
        ioExecutor.execute(() -> writeConversationJson(fileStem, json));
    }

    public void shutdown() {
        for (Conversation c : conversations.values()) {
            String json;
            synchronized (this) {
                json = GSON.toJson(c);
            }
            writeConversationJson(sanitizeFileId(c.conversationId), json);
        }
        ioExecutor.shutdown();
    }

    private void writeConversationJson(String fileStem, String json) {
        try {
            Files.createDirectories(chatsDir);
            Path target = chatsDir.resolve(fileStem + ".json");
            Path tmp = chatsDir.resolve(fileStem + ".json.tmp");
            Files.writeString(tmp, json, StandardCharsets.UTF_8);
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            LOGGER.error("Failed to write conversation {}", fileStem, e);
        }
    }

    public static String sanitizeFileId(String id) {
        if (id == null || id.isBlank()) return "unknown";
        return id.replaceAll("[^A-Za-z0-9._-]", "_").toLowerCase(Locale.ROOT);
    }
}
