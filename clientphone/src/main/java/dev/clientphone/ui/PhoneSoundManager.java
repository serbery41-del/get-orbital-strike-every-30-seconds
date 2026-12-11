package dev.clientphone.ui;

import dev.clientphone.ClientPhoneMod;
import dev.clientphone.config.PhoneConfig;
import dev.clientphone.config.PhoneConfigManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundEvent;

/**
 * Plays custom client-side ringtones, notification pings, shutter clicks, and call hangup tones
 * from {@code assets/clientphone/sounds.json}, respecting Ringtone Volume and Do Not Disturb.
 */
public final class PhoneSoundManager {
    private static final SoundEvent RINGTONE_CLASSIC = SoundEvent.createVariableRangeEvent(ClientPhoneMod.id("ringtone_classic"));
    private static final SoundEvent RINGTONE_SYNTH = SoundEvent.createVariableRangeEvent(ClientPhoneMod.id("ringtone_synth"));
    private static final SoundEvent RINGTONE_MARIMBA = SoundEvent.createVariableRangeEvent(ClientPhoneMod.id("ringtone_marimba"));
    private static final SoundEvent NOTIFICATION_PING = SoundEvent.createVariableRangeEvent(ClientPhoneMod.id("notification_ping"));
    private static final SoundEvent CAMERA_SHUTTER = SoundEvent.createVariableRangeEvent(ClientPhoneMod.id("camera_shutter"));
    private static final SoundEvent CALL_END = SoundEvent.createVariableRangeEvent(ClientPhoneMod.id("call_end"));

    private final PhoneConfigManager configManager;
    private volatile boolean ringing = false;
    private volatile long nextRingPlayAtMs = 0L;
    private volatile SoundInstance activeRingSound = null;

    public PhoneSoundManager(PhoneConfigManager configManager) {
        this.configManager = configManager;
    }

    public void startRinging() {
        this.ringing = true;
        this.nextRingPlayAtMs = 0L;
    }

    public void stopRinging() {
        this.ringing = false;
        SoundInstance inst = this.activeRingSound;
        this.activeRingSound = null;
        if (inst != null) {
            Minecraft mc = Minecraft.getInstance();
            mc.execute(() -> mc.getSoundManager().stop(inst));
        }
    }

    public void tick() {
        if (!ringing) return;
        PhoneConfig cfg = configManager.get();
        if (cfg.doNotDisturb || cfg.ringtoneVolume <= 0.01f) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now >= nextRingPlayAtMs) {
            nextRingPlayAtMs = now + 2_000L;
            playRingtonePreview();
        }
    }

    public void playRingtonePreview() {
        PhoneConfig cfg = configManager.get();
        float vol = Math.clamp(cfg.ringtoneVolume, 0.0f, 1.0f);
        if (vol <= 0.01f) return;
        SoundEvent evt = switch (cfg.ringtonePreset) {
            case "synth" -> RINGTONE_SYNTH;
            case "marimba" -> RINGTONE_MARIMBA;
            default -> RINGTONE_CLASSIC;
        };
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            if (activeRingSound != null) {
                mc.getSoundManager().stop(activeRingSound);
            }
            SimpleSoundInstance instance = SimpleSoundInstance.forUI(evt, 1.0f, vol);
            activeRingSound = instance;
            mc.getSoundManager().play(instance);
        });
    }

    public void playNotificationPing() {
        PhoneConfig cfg = configManager.get();
        if (cfg.doNotDisturb || cfg.notificationVolume <= 0.01f) return;
        playUi(NOTIFICATION_PING, 1.0f, cfg.notificationVolume);
    }

    public void playCameraShutter() {
        playUi(CAMERA_SHUTTER, 1.0f, 0.7f);
    }

    public void playCallEnd() {
        playUi(CALL_END, 1.0f, 0.65f);
    }

    private static void playUi(SoundEvent event, float pitch, float volume) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> mc.getSoundManager().play(SimpleSoundInstance.forUI(event, pitch, Math.clamp(volume, 0.0f, 1.0f))));
    }
}
