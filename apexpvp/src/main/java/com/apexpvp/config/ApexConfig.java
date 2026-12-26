package com.apexpvp.config;

import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;

/** Typed snapshot of config.yml. Re-created on /apexpvp reload. */
public final class ApexConfig {
    public final String storageType, sqliteFile, mysqlHost, mysqlDatabase, mysqlUser, mysqlPassword;
    public final int mysqlPort, poolSize, storageThreads;
    public final boolean mysqlSsl;

    public final String lobbySpawnRaw;
    public final boolean lobbyAdventure, launchPadsEnabled;
    public final Material launchPlate, launchBase;
    public final double launchPower, launchHeight;
    public final int lobbyVoidDepth;

    public final String arenaWorld;
    public final int gridSpacing, fallbackCopies;
    public final boolean autoFallback, pinChunks, bundledArenas;
    public final int resetBlocksPerTick, pasteBlocksPerTick;

    public final int countdownSeconds, roundEndSeconds, maxMatchMinutes, rematchSeconds;
    public final String defaultFormat, rankedFormat;

    public final boolean fastCrystalEnabled, fastCrystalToggleable, instantObsidianPlace, clearPhantomCrystals;
    public final boolean shieldGuaranteedBreak;
    public final int shieldDisableTicks;
    public final int minBreakTicks;

    public final boolean healthIndicatorsEnabled;
    public final String healthFormat;
    public final int scoreboardTicks, tablistTicks, damageNumberTicks, maxDamageNumbers;
    public final String serverName;

    public final PlayerSettings defaults;

    public final int defaultElo, placementMatches, kPlacement, kLow, kHigh, shieldLosses;
    public final boolean decayEnabled;
    public final int decayGraceDays, decayPerDay, decayFloor;

    public final int queueStart, queueStep, queueStepSeconds, queueMax, queueIntervalTicks;
    public final int partyMaxSize, partyInviteSeconds, duelRequestSeconds;

    public final int minQualityScore, maxDownloadBytes, connectTimeout, readTimeout, retries;
    public final List<String> allowedHosts;

    public final int leaderboardSize, leaderboardCacheSeconds;

    public ApexConfig(FileConfiguration c) {
        storageType = c.getString("storage.type", "SQLITE").toUpperCase(Locale.ROOT);
        sqliteFile = c.getString("storage.sqlite-file", "data.db");
        mysqlHost = c.getString("storage.mysql.host", "localhost");
        mysqlPort = c.getInt("storage.mysql.port", 3306);
        mysqlDatabase = c.getString("storage.mysql.database", "apexpvp");
        mysqlUser = c.getString("storage.mysql.username", "root");
        mysqlPassword = c.getString("storage.mysql.password", "");
        mysqlSsl = c.getBoolean("storage.mysql.use-ssl", false);
        poolSize = Math.max(2, c.getInt("storage.mysql.pool-size", 6));
        storageThreads = Math.max(1, c.getInt("storage.threads", 2));

        lobbySpawnRaw = c.getString("lobby.spawn", "");
        lobbyAdventure = c.getBoolean("lobby.adventure-mode", true);
        lobbyVoidDepth = c.getInt("lobby.void-depth", 40);
        launchPadsEnabled = c.getBoolean("lobby.launch-pads.enabled", true);
        launchPlate = material(c.getString("lobby.launch-pads.plate"), Material.LIGHT_WEIGHTED_PRESSURE_PLATE);
        launchBase = material(c.getString("lobby.launch-pads.base-block"), Material.SLIME_BLOCK);
        launchPower = c.getDouble("lobby.launch-pads.power", 2.2);
        launchHeight = c.getDouble("lobby.launch-pads.height", 0.9);

        arenaWorld = c.getString("arenas.world", "apexpvp_arenas");
        gridSpacing = Math.max(128, c.getInt("arenas.grid-spacing", 256));
        autoFallback = c.getBoolean("arenas.auto-generate-fallback", true);
        bundledArenas = c.getBoolean("arenas.bundled", true);
        fallbackCopies = Math.max(1, Math.min(8, c.getInt("arenas.fallback-copies", 2)));
        pinChunks = c.getBoolean("arenas.pin-chunks", true);
        resetBlocksPerTick = Math.max(50, c.getInt("reset.blocks-per-tick", 500));
        pasteBlocksPerTick = Math.max(100, c.getInt("paste.blocks-per-tick", 20000));

        countdownSeconds = Math.max(1, c.getInt("match.countdown-seconds", 3));
        roundEndSeconds = Math.max(1, c.getInt("match.round-end-seconds", 3));
        maxMatchMinutes = Math.max(2, c.getInt("match.max-duration-minutes", 15));
        rematchSeconds = Math.max(5, c.getInt("match.rematch-seconds", 30));
        defaultFormat = c.getString("match.default-format", "BO1");
        rankedFormat = c.getString("match.ranked-format", "BO1");

        fastCrystalEnabled = c.getBoolean("fast-crystal.enabled", true);
        fastCrystalToggleable = c.getBoolean("fast-crystal.player-toggleable", true);
        minBreakTicks = Math.max(0, c.getInt("fast-crystal.min-break-ticks", 0));
        instantObsidianPlace = c.getBoolean("fast-crystal.instant-obsidian-place", true);
        clearPhantomCrystals = c.getBoolean("fast-crystal.clear-phantom-crystals", true);

        shieldGuaranteedBreak = c.getBoolean("combat.shield-guaranteed-break", true);
        shieldDisableTicks = Math.max(20, Math.min(200, c.getInt("combat.shield-disable-ticks", 100)));

        healthIndicatorsEnabled = c.getBoolean("health-indicators.enabled", true);
        healthFormat = c.getString("health-indicators.format", "<red>❤ <white><hp>");
        scoreboardTicks = Math.max(1, c.getInt("display.scoreboard-interval-ticks", 4));
        tablistTicks = Math.max(1, c.getInt("display.tablist-interval-ticks", 40));
        damageNumberTicks = Math.max(5, c.getInt("display.damage-number-ticks", 20));
        maxDamageNumbers = Math.max(0, c.getInt("display.max-damage-numbers", 64));
        serverName = c.getString("display.server-name", "<gradient:#ff4d4d:#ffb347><bold>ApexPvP</bold></gradient>");

        PlayerSettings d = new PlayerSettings();
        ConfigurationSection s = c.getConfigurationSection("defaults");
        if (s != null) {
            d.healthIndicators = s.getBoolean("health-indicators", true);
            d.actionBar = s.getBoolean("action-bar", true);
            d.damageNumbers = s.getBoolean("damage-numbers", true);
            d.tablistHp = s.getBoolean("tablist-hp", true);
            d.fastCrystal = s.getBoolean("fast-crystal", true);
            d.lobbyVisibility = Visibility.parse(s.getString("lobby-visibility"), Visibility.ALL);
            d.sidebar = s.getBoolean("sidebar", true);
            d.duelRequests = s.getBoolean("duel-requests", true);
            d.partyInvites = s.getBoolean("party-invites", true);
            d.privateMessages = s.getBoolean("private-messages", true);
            d.sounds = s.getBoolean("sounds", true);
            d.killEffects = s.getBoolean("kill-effects", true);
            d.autoRematchPrompt = s.getBoolean("auto-rematch-prompt", true);
            d.maxPing = PlayerSettings.clampPing(s.getInt("max-ping", 0));
        }
        defaults = d;

        defaultElo = c.getInt("rank.default-elo", 1000);
        placementMatches = Math.max(0, c.getInt("rank.placement-matches", 5));
        kPlacement = c.getInt("rank.k-placement", 64);
        kLow = c.getInt("rank.k-tier-3-5", 32);
        kHigh = c.getInt("rank.k-tier-1-2", 24);
        shieldLosses = Math.max(0, c.getInt("rank.promotion-shield-losses", 3));
        decayEnabled = c.getBoolean("rank.decay.enabled", true);
        decayGraceDays = Math.max(1, c.getInt("rank.decay.idle-days", 14));
        decayPerDay = Math.max(0, c.getInt("rank.decay.per-day", 15));
        decayFloor = c.getInt("rank.decay.floor", 1400);

        queueStart = c.getInt("queue.start-range", 100);
        queueStep = c.getInt("queue.widen-by", 50);
        queueStepSeconds = Math.max(1, c.getInt("queue.widen-every-seconds", 5));
        queueMax = c.getInt("queue.max-range", 600);
        queueIntervalTicks = Math.max(5, c.getInt("queue.interval-ticks", 20));
        partyMaxSize = Math.max(2, c.getInt("party.max-size", 8));
        partyInviteSeconds = Math.max(10, c.getInt("party.invite-seconds", 60));
        duelRequestSeconds = Math.max(10, c.getInt("duel.request-seconds", 60));

        minQualityScore = c.getInt("schematics.min-quality-score", 70);
        maxDownloadBytes = Math.max(65536, c.getInt("schematics.max-download-bytes", 8 * 1024 * 1024));
        connectTimeout = Math.max(2, c.getInt("schematics.connect-timeout-seconds", 8));
        readTimeout = Math.max(2, c.getInt("schematics.read-timeout-seconds", 20));
        retries = Math.max(1, Math.min(6, c.getInt("schematics.retries", 3)));
        allowedHosts = List.copyOf(c.getStringList("schematics.allowed-hosts"));

        leaderboardSize = Math.max(3, Math.min(25, c.getInt("leaderboard.size", 10)));
        leaderboardCacheSeconds = Math.max(5, c.getInt("leaderboard.cache-seconds", 60));
    }

    private static Material material(String name, Material def) {
        if (name == null) return def;
        Material m = Material.matchMaterial(name);
        return m == null ? def : m;
    }

    public static String serialize(Location l) {
        return l.getWorld().getName() + "," + round(l.getX()) + "," + round(l.getY()) + "," + round(l.getZ()) + "," + round(l.getYaw()) + "," + round(l.getPitch());
    }

    private static String round(double d) { return String.format(Locale.ROOT, "%.2f", d); }

    public static Location parseLocation(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String[] p = raw.split(",");
        if (p.length < 4) return null;
        World w = Bukkit.getWorld(p[0]);
        if (w == null) return null;
        try {
            return new Location(w, Double.parseDouble(p[1]), Double.parseDouble(p[2]), Double.parseDouble(p[3]),
                p.length > 4 ? Float.parseFloat(p[4]) : 0f, p.length > 5 ? Float.parseFloat(p[5]) : 0f);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
