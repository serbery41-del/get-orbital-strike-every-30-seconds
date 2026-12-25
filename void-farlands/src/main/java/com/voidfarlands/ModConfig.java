package com.voidfarlands;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import java.nio.file.*;
import java.io.IOException;

public final class ModConfig {
    public boolean requireUnstableGeneration = true;
    public boolean unstableGenerationEnabled = true;
    public boolean anomaliesEnabled = true;
    public boolean underEndEnabled = true;
    public boolean capitalEnabled = true;
    public boolean pearlReturnEnabled = true;
    public boolean defendersEnabled = true;
    public boolean ruinCompassEnabled = true;
    public boolean realitySurgesEnabled = true;
    public int defendersPerStructure = 2;
    public int maxLoadedDefenders = 32;
    public int realitySurgeChance = 4;
    public boolean hideInvisibleFromTab = true;
    public boolean invisibleVoiceEnabled = true;
    public double invisibleVoicePitch = 0.72;
    public int transitionCooldownTicks = 60;
    public int voidDamageIntervalTicks = 20;
    public int structureChance = 9;
    public int roofLayersPerTick = 2;
    public double roofBudgetMillis = 2.0;
    public int maxPendingRoofStructures = 256;
    public static ModConfig load() {
        Path path = FabricLoader.getInstance().getConfigDir().resolve("voidfarlands.json");
        Gson gson = new GsonBuilder().setPrettyPrinting().create();
        try {
            if (Files.exists(path)) {
                ModConfig c = gson.fromJson(Files.readString(path), ModConfig.class);
                if (c == null) throw new IllegalArgumentException("Empty configuration");
                c.invisibleVoicePitch = Double.isFinite(c.invisibleVoicePitch) ? Math.clamp(c.invisibleVoicePitch, 0.5, 1.0) : 0.72;
                c.voidDamageIntervalTicks = Math.clamp(c.voidDamageIntervalTicks,2,200);
                c.defendersPerStructure = Math.clamp(c.defendersPerStructure,1,3);
                c.maxLoadedDefenders = Math.clamp(c.maxLoadedDefenders,4,64);
                c.realitySurgeChance = Math.clamp(c.realitySurgeChance,1,100);
                c.structureChance = Math.clamp(c.structureChance, 1, 1000);
                c.transitionCooldownTicks = Math.clamp(c.transitionCooldownTicks, 20, 1200);
                c.roofLayersPerTick = Math.clamp(c.roofLayersPerTick,1,8);
                c.roofBudgetMillis = Double.isFinite(c.roofBudgetMillis) ? Math.clamp(c.roofBudgetMillis,0.1,5.0) : 2.0;
                c.maxPendingRoofStructures = Math.clamp(c.maxPendingRoofStructures,8,1024);
                return c;
            }
            ModConfig c = new ModConfig();
            Files.createDirectories(path.getParent());
            Files.writeString(path, gson.toJson(c)+"\n");
            return c;
        } catch (IOException | RuntimeException e) {
            // Fail closed instead of silently enabling world edits after a config typo.
            throw new IllegalStateException("Invalid config/voidfarlands.json; refusing to start", e);
        }
    }
}
