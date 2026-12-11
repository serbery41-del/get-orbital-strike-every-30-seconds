package dev.clientphone.config;

import java.util.HashMap;
import java.util.Map;

/**
 * Persistent ClientPhone settings saved in {@code .minecraft/config/clientphone/settings.json}.
 */
public final class PhoneConfig {
    public String relayUrl = "ws://127.0.0.1:8787/ws";
    public boolean autoConnectRelay = true;

    public String wallpaperPreset = "aurora"; // aurora, midnight, sunset, emerald, cyber, custom
    public String customWallpaperPath = "";

    public String ringtonePreset = "classic"; // classic, synth, marimba
    public float ringtoneVolume = 0.80f;
    public float notificationVolume = 0.75f;

    public float micGain = 1.0f;
    public float speakerVolume = 1.0f;
    public boolean doNotDisturb = false;

    public boolean preferSvcWhenAvailable = true;
    public boolean svcIsolatedGroup = true;
    public int cameraStreamFps = 4;

    public int phonePanelX = -1;
    public int phonePanelY = -1;

    public Map<String, Float> perCallerVolumes = new HashMap<>();

    public float getCallerVolume(String friendCode) {
        if (friendCode == null) return 1.0f;
        return Math.clamp(perCallerVolumes.getOrDefault(friendCode.toUpperCase(), 1.0f), 0.0f, 2.0f);
    }

    public void setCallerVolume(String friendCode, float volume) {
        if (friendCode == null || friendCode.isBlank()) return;
        perCallerVolumes.put(friendCode.toUpperCase(), Math.clamp(volume, 0.0f, 2.0f));
    }
}
