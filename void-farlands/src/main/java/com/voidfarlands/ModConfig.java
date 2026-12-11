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
    public boolean hideInvisibleFromTab = true;
    public boolean invisibleVoiceEnabled = true;
    public double invisibleVoicePitch = 0.72;
    public int transitionCooldownTicks = 60;
    public int structureChance = 9;
    public static ModConfig load() {
        Path path = FabricLoader.getInstance().getConfigDir().resolve("voidfarlands.json");
        Gson gson = new GsonBuilder().setPrettyPrinting().create();
        try {
            if (Files.exists(path)) {
                ModConfig c = gson.fromJson(Files.readString(path), ModConfig.class);
                if (c == null) throw new IllegalArgumentException("Empty configuration");
                c.invisibleVoicePitch = Double.isFinite(c.invisibleVoicePitch) ? Math.clamp(c.invisibleVoicePitch, 0.5, 1.0) : 0.72;
                c.structureChance = Math.clamp(c.structureChance, 1, 1000);
                c.transitionCooldownTicks = Math.clamp(c.transitionCooldownTicks, 20, 1200);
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
