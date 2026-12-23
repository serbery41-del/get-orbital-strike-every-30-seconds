package dev.sessionmanager.config;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermission;
import java.util.EnumSet;
import java.util.Set;

/** Local plaintext storage; errors are deliberately never logged with token content. */
public final class ConfigManager {
    private static final Gson GSON = new Gson();
    private static final int MAX_BYTES = 100_000;
    private static final Set<PosixFilePermission> PRIVATE = EnumSet.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE);
    private final Path file;
    private final Path export;
    public ConfigManager(Path gameDirectory) {
        Path dir = gameDirectory.resolve("mods-config");
        file = dir.resolve("session_config.json");
        export = dir.resolve("session_export.json");
    }
    public Path file() { return file; }
    public Path exportFile() { return export; }
    public boolean exists() { return Files.isRegularFile(file); }
    public TokenConfig load() throws IOException { return read(file); }
    public TokenConfig importFile() throws IOException { return read(export); }
    public void save(TokenConfig config) throws IOException { write(file, config, true); }
    public void exportFile(TokenConfig config) throws IOException { write(export, config, false); }
    public void clear() throws IOException { Files.deleteIfExists(file); }

    private static TokenConfig read(Path path) throws IOException {
        if (!Files.isRegularFile(path) || Files.size(path) > MAX_BYTES) throw new IOException("File missing or too large");
        try {
            TokenConfig result = GSON.fromJson(Files.readString(path, StandardCharsets.UTF_8), TokenConfig.class);
            if (result == null) throw new IOException("Invalid JSON");
            return result;
        } catch (JsonParseException | IllegalArgumentException e) { throw new IOException("Invalid token JSON"); }
    }
    private static void write(Path path, TokenConfig config, boolean replace) throws IOException {
        if (config.accessToken().isEmpty()) throw new IOException("Access token is empty");
        Files.createDirectories(path.getParent());
        if (!replace && Files.exists(path)) throw new IOException("Export exists; remove or rename it first");
        Path tmp = Files.createTempFile(path.getParent(), ".session-", ".tmp");
        try {
            try { Files.setPosixFilePermissions(tmp, PRIVATE); } catch (UnsupportedOperationException ignored) { }
            Files.writeString(tmp, GSON.toJson(config), StandardCharsets.UTF_8, StandardOpenOption.TRUNCATE_EXISTING);
            if (replace) {
                try { Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
                catch (AtomicMoveNotSupportedException e) { Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING); }
            } else {
                // Never silently overwrite an existing backup.
                Files.move(tmp, path);
            }
        } finally { Files.deleteIfExists(tmp); }
    }
}
