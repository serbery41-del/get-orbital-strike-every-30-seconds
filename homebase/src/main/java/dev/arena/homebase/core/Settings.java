package dev.arena.homebase.core;

import dev.arena.homebase.HomebasePlugin;
import java.io.File;
import java.nio.file.*;
import java.text.SimpleDateFormat;
import java.util.*;
import org.bukkit.configuration.file.FileConfiguration;

/** Typed access to config.yml plus config snapshots for rollback. */
public final class Settings {
    private final HomebasePlugin hb;
    public Settings(HomebasePlugin hb) { this.hb = hb; }
    private FileConfiguration c() { return hb.getConfig(); }

    public static String path(Feature f, String key) { return "features." + f.id + "." + key; }

    public void writeDefaults(Collection<Feature> features) {
        FileConfiguration c = c();
        for (Feature f : features) {
            if (f.implemented()) c.addDefault(path(f, "enabled"), f.defaultOn);
            for (Feature.Setting s : f.settings) c.addDefault(path(f, s.key()), s.def());
        }
        c.options().copyDefaults(true);
    }

    public boolean enabled(Feature f) { return f.implemented() && c().getBoolean(path(f, "enabled"), f.defaultOn); }
    public void setEnabled(Feature f, boolean on) { c().set(path(f, "enabled"), on); }

    public int i(Feature f, String key) {
        Feature.Setting s = f.setting(key);
        int def = s != null && s.def() instanceof Integer n ? n : 0;
        int v = c().getInt(path(f, key), def);
        return s != null && s.kind() == Feature.Kind.INT ? Math.max(s.min(), Math.min(s.max(), v)) : v;
    }
    public boolean b(Feature f, String key) {
        Feature.Setting s = f.setting(key);
        return c().getBoolean(path(f, key), s != null && s.def() instanceof Boolean x && x);
    }
    public String s(Feature f, String key) {
        Feature.Setting s = f.setting(key);
        String v = c().getString(path(f, key), s == null ? "" : String.valueOf(s.def()));
        if (s != null && s.kind() == Feature.Kind.CHOICE && !s.options().contains(v)) return String.valueOf(s.def());
        return v;
    }
    public void set(Feature f, String key, Object value) { c().set(path(f, key), value); }

    /** Saves config.yml after keeping a timestamped copy of the previous version (max 20). */
    public void save() {
        try {
            File cfg = new File(hb.getDataFolder(), "config.yml");
            if (cfg.exists()) {
                Path dir = hb.getDataFolder().toPath().resolve("backups/config");
                Files.createDirectories(dir);
                String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss-SSS").format(new Date());
                Files.copy(cfg.toPath(), dir.resolve("config-" + stamp + ".yml"), StandardCopyOption.REPLACE_EXISTING);
                List<Path> all = snapshots();
                for (int n = 20; n < all.size(); n++) Files.deleteIfExists(all.get(n));
            }
        } catch (Exception e) { hb.getLogger().warning("Config snapshot failed: " + e); }
        hb.saveConfig();
    }

    /** Newest first. */
    public List<Path> snapshots() {
        Path dir = hb.getDataFolder().toPath().resolve("backups/config");
        if (!Files.isDirectory(dir)) return List.of();
        try (var s = Files.list(dir)) {
            return s.filter(p -> p.getFileName().toString().endsWith(".yml")).sorted(Comparator.reverseOrder()).toList();
        } catch (Exception e) { return List.of(); }
    }

    public void rollback(int index) throws Exception {
        List<Path> all = snapshots();
        if (index < 1 || index > all.size()) throw new IllegalArgumentException("No snapshot #" + index + " (there are " + all.size() + ")");
        Files.copy(all.get(index - 1), new File(hb.getDataFolder(), "config.yml").toPath(), StandardCopyOption.REPLACE_EXISTING);
    }
}
