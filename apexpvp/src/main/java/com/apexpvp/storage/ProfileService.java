package com.apexpvp.storage;

import com.apexpvp.ApexPlayer;
import com.apexpvp.ApexPvP;
import com.apexpvp.config.PlayerSettings;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;

/**
 * Loads profiles during AsyncPlayerPreLoginEvent (off the main thread), keeps online sessions, and saves them on quit.
 * Profiles of players who disconnect mid-match are retained until the match flushes them.
 */
public final class ProfileService implements Listener {
    private final ApexPvP plugin;
    private final Map<UUID, ProfileData> preloaded = new ConcurrentHashMap<>();
    private final Map<UUID, ProfileData> retained = new ConcurrentHashMap<>();
    private final Map<UUID, ApexPlayer> online = new ConcurrentHashMap<>();

    public ProfileService(ApexPvP plugin) { this.plugin = plugin; }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPreLogin(AsyncPlayerPreLoginEvent e) {
        if (e.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED) return;
        UUID id = e.getUniqueId();
        ProfileData kept = retained.get(id);
        if (kept != null) { preloaded.put(id, kept); return; }
        try {
            preloaded.put(id, plugin.storage().loadProfileBlocking(id, e.getName()));
        } catch (Exception ex) {
            plugin.getLogger().log(Level.SEVERE, "Could not load profile of " + e.getName(), ex);
            e.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, Component.text("ApexPvP could not load your profile. Please try again in a moment."));
        }
    }

    /** Called from PlayerJoinEvent. Never blocks: if no preloaded profile exists a fresh one is used. */
    public ApexPlayer join(Player p) {
        ProfileData data = preloaded.remove(p.getUniqueId());
        if (data == null) {
            data = new ProfileData(p.getUniqueId(), p.getName());
            plugin.getLogger().warning("No preloaded profile for " + p.getName() + "; using a new one (was the plugin reloaded?)");
            ProfileData fresh = data;
            plugin.storage().loadProfile(p.getUniqueId()).thenAccept(loaded -> {
                if (loaded == null) return;
                plugin.getServer().getScheduler().runTask(plugin, () -> merge(fresh, loaded));
            });
        }
        data.name = p.getName();
        data.lastSeen = System.currentTimeMillis();
        PlayerSettings settings = PlayerSettings.parse(data.settingsRaw, plugin.cfg().defaults);
        ApexPlayer ap = new ApexPlayer(p.getUniqueId(), data, settings);
        online.put(p.getUniqueId(), ap);
        plugin.ranks().applyDecay(ap);
        return ap;
    }

    private static void merge(ProfileData into, ProfileData from) {
        into.kills += from.kills; into.deaths += from.deaths; into.wins += from.wins; into.losses += from.losses; into.matches += from.matches;
        into.bestStreak = Math.max(into.bestStreak, from.bestStreak);
        into.firstJoin = Math.min(into.firstJoin, from.firstJoin);
        for (KitRating r : from.ratings.values()) into.ratings.putIfAbsent(r.kitId, r);
    }

    public ApexPlayer get(UUID id) { return online.get(id); }

    public ApexPlayer get(Player p) { return online.get(p.getUniqueId()); }

    public Collection<ApexPlayer> online() { return online.values(); }

    public void retain(ProfileData p) { retained.put(p.uuid, p); }

    public void release(UUID id) { retained.remove(id); }

    public boolean isRetained(UUID id) { return retained.containsKey(id); }

    /** Saves and forgets a session (PlayerQuitEvent). */
    public void quit(ApexPlayer ap, boolean keepForMatch) {
        online.remove(ap.uuid());
        preloaded.remove(ap.uuid());
        ap.profile().settingsRaw = ap.settings().serialize();
        ap.profile().lastSeen = System.currentTimeMillis();
        if (keepForMatch) { retain(ap.profile()); return; }
        plugin.storage().saveProfile(ap.profile().snapshot());
    }

    public void saveSettings(ApexPlayer ap) {
        ap.profile().settingsRaw = ap.settings().serialize();
        ap.settings().clean();
        plugin.storage().saveProfile(ap.profile().snapshot());
    }

    /** Blocking flush used on disable, after the storage executor has stopped accepting new work elsewhere. */
    public void saveAllOnDisable() {
        for (ApexPlayer ap : online.values()) {
            ap.profile().settingsRaw = ap.settings().serialize();
            ap.profile().lastSeen = System.currentTimeMillis();
            plugin.storage().saveProfile(ap.profile().snapshot());
        }
        for (ProfileData p : retained.values()) plugin.storage().saveProfile(p.snapshot());
        retained.clear();
        online.clear();
        preloaded.clear();
    }
}
