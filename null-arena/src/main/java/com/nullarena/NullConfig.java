package com.nullarena;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import net.fabricmc.loader.api.FabricLoader;

/** Global settings. All methods are called from the server thread. */
final class NullConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final int MAX_INPUT_LENGTH = 256;
    private static final int SCHEMA_VERSION = 1;
    private int count = 20;
    private boolean enabled = true;
    private final Path path = FabricLoader.getInstance().getConfigDir().resolve("null_arena.json");

    int count() { return count; }
    boolean enabled() { return enabled; }

    static int clampCount(String raw) {
        if (raw == null || raw.length() > MAX_INPUT_LENGTH || !raw.matches("[+-]?[0-9]+")) {
            throw new IllegalArgumentException("Count must be a whole number of at most 256 characters.");
        }
        BigInteger value = new BigInteger(raw);
        if (value.compareTo(BigInteger.ONE) < 0) return 1;
        if (value.compareTo(BigInteger.valueOf(150)) > 0) return 150;
        return value.intValueExact();
    }

    void update(int newCount, boolean newEnabled) throws IOException {
        int validated = clampCount(Integer.toString(newCount));
        write(validated, newEnabled);
        count = validated;
        enabled = newEnabled;
    }

    void loadOrCreate() throws IOException {
        if (!Files.exists(path)) write(count, enabled);
        else reload();
    }

    /** Malformed input never replaces live state. */
    void reload() throws IOException {
        if (!Files.exists(path)) throw new IOException("Configuration file is missing.");
        final int nextCount;
        final boolean nextEnabled;
        try {
            var tree = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8));
            if (!tree.isJsonObject()) throw new IllegalArgumentException("Root must be a JSON object.");
            JsonObject root = tree.getAsJsonObject();
            if (!root.has("schemaVersion") || !root.get("schemaVersion").isJsonPrimitive()
                || !root.getAsJsonPrimitive("schemaVersion").isNumber()
                || !root.get("schemaVersion").getAsString().equals(Integer.toString(SCHEMA_VERSION))) {
                throw new IllegalArgumentException("Expected schemaVersion 1.");
            }
            if (!root.has("guardCount") || !root.get("guardCount").isJsonPrimitive())
                throw new IllegalArgumentException("guardCount must be an integer.");
            JsonPrimitive number = root.getAsJsonPrimitive("guardCount");
            if (!number.isNumber()) throw new IllegalArgumentException("guardCount must be an integer.");
            nextCount = clampCount(number.getAsString());
            if (!root.has("guardsEnabled") || !root.get("guardsEnabled").isJsonPrimitive()
                || !root.getAsJsonPrimitive("guardsEnabled").isBoolean())
                throw new IllegalArgumentException("guardsEnabled must be true or false.");
            nextEnabled = root.get("guardsEnabled").getAsBoolean();
        } catch (RuntimeException exception) {
            throw new IOException("Invalid Null Arena configuration: " + exception.getMessage(), exception);
        }
        count = nextCount;
        enabled = nextEnabled;
    }

    private void write(int newCount, boolean newEnabled) throws IOException {
        JsonObject root = new JsonObject();
        root.addProperty("schemaVersion", SCHEMA_VERSION);
        root.addProperty("guardCount", newCount);
        root.addProperty("guardsEnabled", newEnabled);
        Files.createDirectories(path.getParent());
        Path temp = Files.createTempFile(path.getParent(), "null_arena-", ".tmp");
        try {
            Files.writeString(temp, GSON.toJson(root) + "\n", StandardCharsets.UTF_8);
            try {
                Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException exception) {
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
