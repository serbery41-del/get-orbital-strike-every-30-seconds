package dev.arena.homebase.core;

import dev.arena.homebase.HomebasePlugin;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

/** Local YAML storage (data.yml). Saved asynchronously every 5 minutes and synchronously on shutdown. */
public final class Store {
    private final HomebasePlugin hb;
    private final File file;
    private YamlConfiguration data;
    private volatile boolean dirty;

    public Store(HomebasePlugin hb) {
        this.hb = hb;
        this.file = new File(hb.getDataFolder(), "data.yml");
        this.data = YamlConfiguration.loadConfiguration(file);
        Bukkit.getScheduler().runTaskTimer(hb, this::saveAsync, 6000L, 6000L);
    }

    public YamlConfiguration yaml() { return data; }
    public Object get(String path) { return data.get(path); }
    public void set(String path, Object value) { data.set(path, value); dirty = true; }
    public int getInt(String path, int def) { return data.getInt(path, def); }
    public long getLong(String path, long def) { return data.getLong(path, def); }
    public double getDouble(String path, double def) { return data.getDouble(path, def); }
    public String getString(String path) { return data.getString(path); }
    public List<String> getList(String path) { return new ArrayList<>(data.getStringList(path)); }
    public ConfigurationSection section(String path) { return data.getConfigurationSection(path); }
    public Set<String> keys(String path) { ConfigurationSection s = section(path); return s == null ? Set.of() : s.getKeys(false); }
    public String p(UUID id, String key) { return "players." + id + "." + key; }

    public void saveAsync() {
        if (!dirty) return;
        dirty = false;
        String text = data.saveToString();
        Bukkit.getScheduler().runTaskAsynchronously(hb, () -> write(text));
    }

    public void saveSync() { write(data.saveToString()); dirty = false; }

    private synchronized void write(String text) {
        try {
            Files.createDirectories(file.getParentFile().toPath());
            Path tmp = file.toPath().resolveSibling("data.yml.tmp");
            Files.writeString(tmp, text, StandardCharsets.UTF_8);
            Files.move(tmp, file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception e) { hb.getLogger().warning("Could not save data.yml: " + e); }
    }
}
