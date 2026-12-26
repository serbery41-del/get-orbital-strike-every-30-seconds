package dev.silenttweaks;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;

/**
 * SilentTweaks configuration (config/silenttweaks.json). Everything is tunable from the file;
 * the mod has no commands and never sends chat — changes apply on server restart.
 */
public final class Config {
    // 1) Scheduled item clearing (fallback/complement to the despawn mixin)
    public boolean itemSweeper = true;
    public int itemMaxAgeSeconds = 120;
    public int itemSweepIntervalSeconds = 60;

    // 2) XP orb clearing
    public boolean xpSweeper = true;
    public int xpMaxAgeSeconds = 120;
    public int xpSweepIntervalSeconds = 120;

    // 3) Stuck projectile clearing (arrows/tridents stuck in the ground)
    public boolean projectileSweeper = true;
    public int projectileSweepIntervalSeconds = 120;
    public int projectileMaxAgeSeconds = 60;

    // 4) Falling-block entity cap per chunk (sand/gravel/TNT spam)
    public boolean fallingBlockCap = true;
    public int fallingBlockCapPerChunk = 32;
    public int fallingBlockSweepIntervalSeconds = 30;

    // 5) Per-chunk soft entity cap (items + projectiles + falling blocks combined)
    public boolean chunkEntityCap = true;
    public int chunkEntitySoftCap = 60;

    // 6) Shortened vanilla item despawn lifetime (mixin); vanilla is 6000 ticks (300 s)
    public boolean itemDespawnEnabled = true;
    public int itemDespawnTicks = 2400; // 120 s

    // 7) Entity activation ranges: far-away mobs tick only every Nth tick
    public boolean entityActivation = true;
    public double activationRangeBlocks = 48.0;
    public int activationInterval = 4;

    // 8) Hostile mob soft cap per chunk (only culls monsters far from players)
    public boolean monsterCap = true;
    public int monsterCapPerChunk = 24;
    public double monsterCapMinDistanceBlocks = 40.0;
    public int monsterCapSweepIntervalSeconds = 30;

    // 9) MSPT governor: under load, activation thins out and clearing gets more aggressive
    public boolean governor = true;
    public double governorMsptThreshold = 35.0;
    public int governorActivationIntervalBoost = 8;
    public double governorClearAgeFactor = 0.5;

    /** Console logging of sweep results. Chat stays silent regardless. */
    public boolean logSweeps = false;

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public static Config load() {
        Path path = FabricLoader.getInstance().getConfigDir().resolve("silenttweaks.json");
        Config cfg = new Config();
        try {
            if (Files.exists(path)) {
                try (Reader reader = Files.newBufferedReader(path)) {
                    Config parsed = GSON.fromJson(reader, Config.class);
                    if (parsed != null) cfg = parsed;
                }
            }
            try (Writer writer = Files.newBufferedWriter(path)) {
                GSON.toJson(cfg, writer);
            }
        } catch (IOException e) {
            SilentTweaks.LOGGER.warn("Could not read/write silenttweaks.json, using defaults: {}", e.getMessage());
        }
        return cfg;
    }
}
