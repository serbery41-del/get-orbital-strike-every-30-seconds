package dev.clientphone.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Objects;

/**
 * Thread-safe JSON persistence manager for {@link PhoneConfig}.
 */
public final class PhoneConfigManager {
    private static final Logger LOGGER = LoggerFactory.getLogger("ClientPhone/Config");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private final Path configDir;
    private final Path settingsFile;
    private volatile PhoneConfig config = new PhoneConfig();

    public PhoneConfigManager(Path baseConfigDir) {
        this.configDir = Objects.requireNonNull(baseConfigDir, "baseConfigDir");
        this.settingsFile = configDir.resolve("settings.json");
    }

    public Path getConfigDir() {
        return configDir;
    }

    public PhoneConfig get() {
        return config;
    }

    public synchronized PhoneConfig load() {
        try {
            Files.createDirectories(configDir);
            if (Files.isRegularFile(settingsFile)) {
                PhoneConfig loaded = GSON.fromJson(Files.readString(settingsFile, StandardCharsets.UTF_8), PhoneConfig.class);
                if (loaded != null) {
                    sanitize(loaded);
                    this.config = loaded;
                    return loaded;
                }
            }
        } catch (Exception e) {
            LOGGER.warn("Failed to read settings.json, falling back to defaults", e);
        }
        PhoneConfig defaults = new PhoneConfig();
        this.config = defaults;
        save();
        return defaults;
    }

    public synchronized void save() {
        try {
            Files.createDirectories(configDir);
            sanitize(config);
            Path tmp = settingsFile.resolveSibling("settings.json.tmp");
            Files.writeString(tmp, GSON.toJson(config), StandardCharsets.UTF_8);
            try {
                Files.move(tmp, settingsFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                Files.move(tmp, settingsFile, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            LOGGER.error("Failed to save settings.json", e);
        }
    }

    private static void sanitize(PhoneConfig cfg) {
        if (cfg.relayUrl == null || cfg.relayUrl.isBlank()) {
            cfg.relayUrl = "ws://127.0.0.1:8787/ws";
        }
        if (cfg.wallpaperPreset == null || cfg.wallpaperPreset.isBlank()) {
            cfg.wallpaperPreset = "aurora";
        }
        if (cfg.ringtonePreset == null || cfg.ringtonePreset.isBlank()) {
            cfg.ringtonePreset = "classic";
        }
        if (cfg.customWallpaperPath == null) {
            cfg.customWallpaperPath = "";
        }
        if (cfg.perCallerVolumes == null) {
            cfg.perCallerVolumes = new HashMap<>();
        }
        cfg.ringtoneVolume = Math.clamp(cfg.ringtoneVolume, 0.0f, 1.0f);
        cfg.notificationVolume = Math.clamp(cfg.notificationVolume, 0.0f, 1.0f);
        cfg.micGain = Math.clamp(cfg.micGain, 0.0f, 2.0f);
        cfg.speakerVolume = Math.clamp(cfg.speakerVolume, 0.0f, 2.0f);
        cfg.cameraStreamFps = Math.clamp(cfg.cameraStreamFps, 1, 10);
    }
}
