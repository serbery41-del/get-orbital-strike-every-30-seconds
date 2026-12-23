package dev.arena.homebase.modules;

import dev.arena.homebase.HomebasePlugin;
import dev.arena.homebase.common.VoicePresets;
import dev.arena.homebase.core.Ui;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffectType;

/**
 * Manages scripted voice presets for invisible players and explicit per-player overrides (visible or invisible).
 *
 * <p>Uses {@link VoicePresets} for all 8 DSP presets ({@code deep}, {@code chip}, {@code titan}, {@code wraith},
 * {@code robot}, {@code radio}, {@code glitch}, {@code echo}) plus {@code off}.
 * Audio frame processing plugs into Simple Voice Chat ({@code voicechat}) when installed.
 */
public final class VoiceService {
    private final HomebasePlugin hb;
    private final Map<UUID, String> overrides = new ConcurrentHashMap<>();
    private final Map<UUID, VoicePresets.State> dspStates = new ConcurrentHashMap<>();
    private volatile String invisPreset = "off";
    private volatile boolean svcPresent;

    public VoiceService(HomebasePlugin hb) {
        this.hb = hb;
        reload();
    }

    public void reload() {
        invisPreset = VoicePresets.get(hb.getConfig().getString("scripted.invis_voice", "off")).id();
        overrides.clear();
        ConfigurationSection sec = hb.getConfig().getConfigurationSection("scripted.player_voices");
        if (sec != null) {
            for (String key : sec.getKeys(false)) {
                try {
                    UUID id = UUID.fromString(key);
                    String val = VoicePresets.get(sec.getString(key, "off")).id();
                    if (!val.equals("off")) overrides.put(id, val);
                } catch (IllegalArgumentException ignored) {}
            }
        }
        svcPresent = Bukkit.getPluginManager().getPlugin("voicechat") != null;
    }

    public boolean svcInstalled() { return svcPresent; }

    public String invisPreset() { return invisPreset; }

    public void setInvisPreset(String presetId) {
        String id = VoicePresets.get(presetId).id();
        invisPreset = id;
        hb.getConfig().set("scripted.invis_voice", id);
        hb.saveConfig();
    }

    public String playerPreset(UUID id) {
        return overrides.getOrDefault(id, "off");
    }

    public void setPlayerPreset(UUID id, String presetId) {
        String norm = VoicePresets.get(presetId).id();
        if (norm.equals("off")) {
            overrides.remove(id);
            hb.getConfig().set("scripted.player_voices." + id, null);
            VoicePresets.State st = dspStates.remove(id);
            if (st != null) st.reset();
        } else {
            overrides.put(id, norm);
            hb.getConfig().set("scripted.player_voices." + id, norm);
        }
        hb.saveConfig();
    }

    public void clearPlayer(UUID id) {
        setPlayerPreset(id, "off");
    }

    public void clearAll() {
        overrides.clear();
        dspStates.clear();
        hb.getConfig().set("scripted.player_voices", null);
        hb.saveConfig();
    }

    public void onQuit(UUID id) {
        dspStates.remove(id);
    }

    public int overrideCount() { return overrides.size(); }

    /** Returns the active DSP preset for a player right now (works for both visible and invisible players). */
    public VoicePresets.Preset activeFor(Player p) {
        if (p == null) return VoicePresets.OFF;
        String ov = overrides.get(p.getUniqueId());
        boolean invis = p.isInvisible() || p.hasPotionEffect(PotionEffectType.INVISIBILITY);
        return VoicePresets.resolve(ov, invis, invisPreset);
    }

    /** Processes one 48 kHz mono 16-bit PCM voice frame for a player in-place. */
    public void processFrame(Player p, short[] pcm) {
        VoicePresets.Preset preset = activeFor(p);
        if (preset == VoicePresets.OFF) return;
        VoicePresets.State state = dspStates.computeIfAbsent(p.getUniqueId(), k -> new VoicePresets.State());
        VoicePresets.processPcm(pcm, preset, state);
    }

    /** Handles /homebase voice ... */
    public void command(CommandSender s, String[] a) {
        String sub = a.length == 0 ? "list" : a[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "invis" -> {
                if (a.length < 2) {
                    Ui.info(s, "Invisible voice preset: " + invisPreset + " · presets: " + VoicePresets.ids());
                    return;
                }
                if (!VoicePresets.valid(a[1])) throw new IllegalArgumentException("Presets: " + VoicePresets.ids());
                setInvisPreset(a[1]);
                Ui.ok(s, "Invisible player voice preset set to " + VoicePresets.get(invisPreset).label()
                    + (svcPresent ? " (Simple Voice Chat detected)." : " (install Simple Voice Chat on server+client for live mic audio)."));
            }
            case "set" -> {
                if (a.length < 3) throw new IllegalArgumentException("/homebase voice set <player> <" + VoicePresets.ids() + ">");
                Player target = Ui.online(a[1]);
                if (!VoicePresets.valid(a[2])) throw new IllegalArgumentException("Presets: " + VoicePresets.ids());
                setPlayerPreset(target.getUniqueId(), a[2]);
                VoicePresets.Preset pr = VoicePresets.get(a[2]);
                Ui.ok(s, "Set voice for " + target.getName() + " to " + pr.label()
                    + (svcPresent ? "." : " (install Simple Voice Chat for live mic audio)."));
            }
            case "clear" -> {
                if (a.length < 2) {
                    clearAll();
                    Ui.ok(s, "Cleared all player voice overrides.");
                } else {
                    Player target = Ui.online(a[1]);
                    clearPlayer(target.getUniqueId());
                    Ui.ok(s, "Cleared voice override for " + target.getName() + ".");
                }
            }
            default -> {
                Ui.info(s, "Voice presets (" + (VoicePresets.ALL.size() - 1) + " FX + off): " + VoicePresets.ids());
                Ui.info(s, "Invisible players: " + invisPreset + " · Overrides: " + overrides.size()
                    + " · Simple Voice Chat: " + (svcPresent ? "installed" : "not installed (presets saved)"));
                Ui.info(s, "/homebase voice invis <preset> · /homebase voice set <player> <preset> · /homebase voice clear [player]");
            }
        }
    }
}
