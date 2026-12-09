package com.nullarena;

import com.nullarena.integration.VexBotAdapter;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.WorldSavePath;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Write-ahead roster. An uncertain identity is never deleted on recovery. */
final class GuardJournal {
    private static final Logger LOG = LoggerFactory.getLogger("null_arena_guards");
    private final Path path;
    private final Map<String, UUID> roster = new LinkedHashMap<>();
    private boolean healthy = true;
    GuardJournal(MinecraftServer server) throws IOException {
        path = server.getSavePath(WorldSavePath.ROOT).resolve("null_arena_guard_roster.properties");
        if (!Files.exists(path)) { save(); return; }
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) { properties.load(reader); }
        try {
            for (String name : properties.stringPropertyNames()) {
                if (!name.matches("(?:NG[0-9a-f]{12}|NULL_[CGS]_[0-9a-f]{8})")) throw new IllegalArgumentException("Invalid guard name");
                String uuid = properties.getProperty(name);
                roster.put(name, uuid.equals("pending") ? null : UUID.fromString(uuid));
            }
        } catch (RuntimeException error) { throw new IOException("Invalid guard roster; refusing to spawn", error); }
    }
    boolean healthy() { return healthy; }
    boolean reserved(String name) { return roster.containsKey(name); }
    static String tag(String name) { return "nullarena_guard_" + name; }
    boolean reserve(String name) { roster.put(name, null); return persist(); }
    boolean confirm(String name, UUID uuid) { roster.put(name, uuid); return persist(); }
    void forget(String name) { if (roster.containsKey(name)) { roster.remove(name); persist(); } }
    void recover(MinecraftServer server, Set<String> activeNames) {
        for (String name : new ArrayList<>(roster.keySet())) {
            if (activeNames.contains(name)) continue;
            UUID uuid = roster.get(name);
            if (uuid == null) continue; // A crash during asynchronous spawn: no proof, so never kill by name.
            ServerPlayerEntity bot = VexBotAdapter.resolveBot(server, name);
            if (bot == null || !uuid.equals(bot.getUuid()) || !VexBotAdapter.isBot(server, name)) continue;
            if (!bot.getCommandTags().contains(tag(name))) {
                LOG.warn("Cannot safely recover guard {}: its ownership tag is absent; leave it untouched", name);
                continue;
            }
            if (VexBotAdapter.despawnBot(server, name)) {
                LOG.info("Removed recovered guard {}", name);
                GuardManager.removeFromTeam(server, name, uuid);
                forget(name);
            }
        }
    }
    private boolean persist() {
        try { save(); return true; }
        catch (IOException error) {
            healthy = false;
            LOG.error("Cannot save guard roster; refusing further spawns", error);
            return false;
        }
    }
    private void save() throws IOException {
        Properties properties = new Properties();
        for (var entry : roster.entrySet()) properties.setProperty(entry.getKey(), entry.getValue() == null ? "pending" : entry.getValue().toString());
        Files.createDirectories(path.getParent());
        Path temp = Files.createTempFile(path.getParent(), "null-arena-guards-", ".tmp");
        try {
            try (Writer writer = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) { properties.store(writer, "Null Arena guard identities"); }
            try { Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
            catch (AtomicMoveNotSupportedException error) { Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING); }
        } finally { Files.deleteIfExists(temp); }
    }
}
