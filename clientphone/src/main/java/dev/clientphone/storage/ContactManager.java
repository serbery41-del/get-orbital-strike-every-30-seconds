package dev.clientphone.storage;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import dev.clientphone.identity.IdentityManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Manages contacts, live presence, server tab-list UUID/IGN matching, and the block list.
 */
public final class ContactManager {
    private static final Logger LOGGER = LoggerFactory.getLogger("ClientPhone/Contacts");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final Type CONTACT_LIST_TYPE = new TypeToken<List<Contact>>() {}.getType();
    private static final Type STRING_SET_TYPE = new TypeToken<List<String>>() {}.getType();

    private final Path contactsFile;
    private final Path blockedFile;
    private final Map<String, Contact> contactsByKey = new ConcurrentHashMap<>();
    private final Set<String> blockedTokens = ConcurrentHashMap.newKeySet();
    private final Map<String, UUID> tabListNameToUuid = new ConcurrentHashMap<>();
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "ClientPhone-ContactsIO");
        t.setDaemon(true);
        return t;
    });

    public ContactManager(Path configDir) {
        this.contactsFile = configDir.resolve("contacts.json");
        this.blockedFile = configDir.resolve("blocked.json");
    }

    public synchronized void load() {
        contactsByKey.clear();
        blockedTokens.clear();
        try {
            Files.createDirectories(contactsFile.getParent());
            if (Files.isRegularFile(contactsFile)) {
                List<Contact> list = GSON.fromJson(Files.readString(contactsFile, StandardCharsets.UTF_8), CONTACT_LIST_TYPE);
                if (list != null) {
                    for (Contact c : list) {
                        if (c != null) {
                            contactsByKey.put(c.keyId(), c);
                        }
                    }
                }
            }
            if (Files.isRegularFile(blockedFile)) {
                List<String> blocked = GSON.fromJson(Files.readString(blockedFile, StandardCharsets.UTF_8), STRING_SET_TYPE);
                if (blocked != null) {
                    for (String b : blocked) {
                        if (b != null && !b.isBlank()) {
                            blockedTokens.add(normalizeBlockToken(b));
                        }
                    }
                }
            }
        } catch (Exception e) {
            LOGGER.warn("Failed to load contacts/blocked files", e);
        }
    }

    public Contact addOrUpdate(String friendCodeOrIgn, String explicitIgn, String displayName) {
        String trimmed = friendCodeOrIgn == null ? "" : friendCodeOrIgn.trim();
        if (trimmed.isEmpty()) return null;

        String friendCode = "";
        String ign = explicitIgn == null ? "" : explicitIgn.trim();

        if (IdentityManager.looksLikeFriendCode(trimmed)) {
            friendCode = IdentityManager.normalizeFriendCode(trimmed);
        } else {
            ign = trimmed;
        }

        // Check if we already know this contact by Friend Code or IGN
        Contact existing = findByCodeOrIgn(friendCode.isEmpty() ? ign : friendCode);
        if (existing != null) {
            if (!friendCode.isEmpty() && !friendCode.equals(existing.friendCode)) {
                contactsByKey.remove(existing.keyId());
                existing.friendCode = friendCode;
            }
            if (!ign.isEmpty()) {
                existing.ign = ign;
            }
            if (displayName != null && !displayName.isBlank()) {
                existing.displayName = displayName.trim();
            }
            syncUuidFromTabList(existing);
            contactsByKey.put(existing.keyId(), existing);
            saveAsync();
            return existing;
        }

        Contact created = new Contact(friendCode, ign, displayName);
        syncUuidFromTabList(created);
        contactsByKey.put(created.keyId(), created);
        saveAsync();
        return created;
    }

    public void remove(String keyOrCodeOrIgn) {
        Contact found = findByCodeOrIgn(keyOrCodeOrIgn);
        if (found != null) {
            contactsByKey.remove(found.keyId());
            saveAsync();
        }
    }

    public Contact findByCodeOrIgn(String query) {
        if (query == null || query.isBlank()) return null;
        String normCode = IdentityManager.normalizeFriendCode(query);
        Contact direct = contactsByKey.get(normCode);
        if (direct != null) return direct;

        String qLower = query.trim().toLowerCase(Locale.ROOT);
        for (Contact c : contactsByKey.values()) {
            if (!c.friendCode.isEmpty() && c.friendCode.equalsIgnoreCase(normCode)) {
                return c;
            }
            if (!c.ign.isEmpty() && c.ign.toLowerCase(Locale.ROOT).equals(qLower)) {
                return c;
            }
            if (c.keyId().equalsIgnoreCase(query.trim())) {
                return c;
            }
        }
        return null;
    }

    public List<Contact> listContacts() {
        List<Contact> list = new ArrayList<>(contactsByKey.values());
        list.sort(Comparator.comparing((Contact c) -> !c.online)
                .thenComparing(c -> c.bestTitle().toLowerCase(Locale.ROOT)));
        return list;
    }

    public void updatePresence(String friendCode, String ign, String publicKeyBase64, boolean online, String serverStatus, String currentServerId) {
        Contact c = findByCodeOrIgn(friendCode != null && !friendCode.isBlank() ? friendCode : ign);
        if (c == null && ign != null && !ign.isBlank()) {
            c = findByCodeOrIgn(ign);
        }
        if (c == null) {
            return;
        }
        boolean changedPersist = false;
        if (friendCode != null && !friendCode.isBlank() && !friendCode.equalsIgnoreCase(c.friendCode)) {
            contactsByKey.remove(c.keyId());
            c.friendCode = IdentityManager.normalizeFriendCode(friendCode);
            contactsByKey.put(c.keyId(), c);
            changedPersist = true;
        }
        if (ign != null && !ign.isBlank() && !ign.equals(c.ign)) {
            if (c.displayName == null || c.displayName.equals(c.ign) || c.displayName.equals(c.friendCode)) {
                c.displayName = ign;
            }
            c.ign = ign;
            changedPersist = true;
        }
        if (publicKeyBase64 != null && !publicKeyBase64.isBlank() && !publicKeyBase64.equals(c.publicKeyBase64)) {
            c.publicKeyBase64 = publicKeyBase64;
            changedPersist = true;
        }
        c.online = online;
        c.serverStatus = online ? (serverStatus == null || serverStatus.isBlank() ? "Online" : serverStatus) : "Offline";
        syncUuidFromTabList(c);
        if (changedPersist) {
            saveAsync();
        }
    }

    public void updateTabListSnapshot(Map<String, UUID> onlinePlayers, String selfIgn) {
        tabListNameToUuid.clear();
        if (onlinePlayers != null) {
            for (Map.Entry<String, UUID> entry : onlinePlayers.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) {
                    tabListNameToUuid.put(entry.getKey(), entry.getValue());
                }
            }
        }
        for (Contact c : contactsByKey.values()) {
            syncUuidFromTabList(c);
        }
    }

    private void syncUuidFromTabList(Contact c) {
        if (c == null || c.ign == null || c.ign.isEmpty()) {
            if (c != null) c.onSameServer = false;
            return;
        }
        for (Map.Entry<String, UUID> entry : tabListNameToUuid.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(c.ign)) {
                c.mcUuid = entry.getValue().toString();
                c.onSameServer = true;
                if (!c.online) {
                    c.online = true;
                    c.serverStatus = "In-Game (Same Server)";
                }
                return;
            }
        }
        c.onSameServer = false;
    }

    public UUID resolveMcUuid(String friendCodeOrIgn) {
        Contact c = findByCodeOrIgn(friendCodeOrIgn);
        if (c != null && c.mcUuid != null && !c.mcUuid.isBlank()) {
            try {
                return UUID.fromString(c.mcUuid);
            } catch (IllegalArgumentException ignored) {
            }
        }
        if (friendCodeOrIgn != null) {
            for (Map.Entry<String, UUID> e : tabListNameToUuid.entrySet()) {
                if (e.getKey().equalsIgnoreCase(friendCodeOrIgn)
                        || (c != null && e.getKey().equalsIgnoreCase(c.ign))) {
                    return e.getValue();
                }
            }
        }
        return null;
    }

    /**
     * Returns tab-list player IGNs matching a partial prefix that are not the local player.
     */
    public List<String> getTabListSuggestions(String prefix, String selfIgn) {
        String p = prefix == null ? "" : prefix.trim().toLowerCase(Locale.ROOT);
        List<String> matches = new ArrayList<>();
        for (String name : tabListNameToUuid.keySet()) {
            if (selfIgn != null && name.equalsIgnoreCase(selfIgn)) continue;
            if (p.isEmpty() || name.toLowerCase(Locale.ROOT).startsWith(p)) {
                matches.add(name);
            }
        }
        matches.sort(String.CASE_INSENSITIVE_ORDER);
        return matches.size() > 8 ? matches.subList(0, 8) : matches;
    }

    public void block(String friendCodeOrIgn) {
        if (friendCodeOrIgn == null || friendCodeOrIgn.isBlank()) return;
        blockedTokens.add(normalizeBlockToken(friendCodeOrIgn));
        Contact c = findByCodeOrIgn(friendCodeOrIgn);
        if (c != null) {
            if (!c.friendCode.isBlank()) blockedTokens.add(normalizeBlockToken(c.friendCode));
            if (!c.ign.isBlank()) blockedTokens.add(normalizeBlockToken(c.ign));
        }
        saveAsync();
    }

    public void unblock(String friendCodeOrIgn) {
        if (friendCodeOrIgn == null || friendCodeOrIgn.isBlank()) return;
        blockedTokens.remove(normalizeBlockToken(friendCodeOrIgn));
        Contact c = findByCodeOrIgn(friendCodeOrIgn);
        if (c != null) {
            if (!c.friendCode.isBlank()) blockedTokens.remove(normalizeBlockToken(c.friendCode));
            if (!c.ign.isBlank()) blockedTokens.remove(normalizeBlockToken(c.ign));
        }
        saveAsync();
    }

    public boolean isBlocked(String friendCode, String ign) {
        if (friendCode != null && !friendCode.isBlank() && blockedTokens.contains(normalizeBlockToken(friendCode))) {
            return true;
        }
        return ign != null && !ign.isBlank() && blockedTokens.contains(normalizeBlockToken(ign));
    }

    public List<String> listBlocked() {
        List<String> out = new ArrayList<>(blockedTokens);
        out.sort(String.CASE_INSENSITIVE_ORDER);
        return out;
    }

    private static String normalizeBlockToken(String raw) {
        return raw.trim().toUpperCase(Locale.ROOT);
    }

    public void saveAsync() {
        List<Contact> snapshotContacts = new ArrayList<>(contactsByKey.values());
        List<String> snapshotBlocked = new ArrayList<>(blockedTokens);
        ioExecutor.execute(() -> writeDisk(snapshotContacts, snapshotBlocked));
    }

    public void saveSyncAndShutdown() {
        List<Contact> snapshotContacts = new ArrayList<>(contactsByKey.values());
        List<String> snapshotBlocked = new ArrayList<>(blockedTokens);
        writeDisk(snapshotContacts, snapshotBlocked);
        ioExecutor.shutdown();
    }

    private synchronized void writeDisk(List<Contact> contacts, List<String> blocked) {
        try {
            Files.createDirectories(contactsFile.getParent());
            writeAtomic(contactsFile, GSON.toJson(contacts));
            writeAtomic(blockedFile, GSON.toJson(blocked));
        } catch (IOException e) {
            LOGGER.error("Failed to persist contacts/blocked list", e);
        }
    }

    private static void writeAtomic(Path target, String json) throws IOException {
        Path tmp = target.resolveSibling(target.getFileName().toString() + ".tmp");
        Files.writeString(tmp, json, StandardCharsets.UTF_8);
        try {
            Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
