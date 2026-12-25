package dev.apexpvp;

import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Enumeration;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * ApexPvP v2 plugin (Paper 1.21.11).
 *
 * Bundles the 32 gamemode kits, the bordered-map structures and the maps
 * datapack. On first enable it extracts editable copies of the kits to
 * plugins/ApexPvP/kits/ and the datapack to the primary world's
 * datapacks/ApexPvP folder (restart once so the datapack loads).
 *
 * Commands: /apexpvp kit|map|list|reload and /apexkit (player custom kits).
 */
public final class ApexPvPPlugin extends JavaPlugin {

    private GameModes gameModes = GameModes.load(null, null);

    @Override
    public void onEnable() {
        saveDefaultConfig();
        KitLoader.init(getLogger());
        getDataFolder().mkdirs();
        extractBundledKits();
        if (getConfig().getBoolean("extract-datapack", true)) {
            extractDatapack();
        }
        reloadGameModes();

        PluginCommand apex = getCommand("apexpvp");
        if (apex != null) {
            ApexCommand handler = new ApexCommand(this);
            apex.setExecutor(handler);
            apex.setTabCompleter(handler);
        }
        PluginCommand apexkit = getCommand("apexkit");
        if (apexkit != null) {
            ApexKitCommand handler = new ApexKitCommand(this);
            apexkit.setExecutor(handler);
            apexkit.setTabCompleter(handler);
        }
        getLogger().info("ApexPvP v2 enabled: " + gameModes.modeIds().size()
                + " gamemodes. Kits in plugins/ApexPvP/kits/, custom kits in plugins/ApexPvP/custom-kits/.");
    }

    public GameModes gameModes() {
        return gameModes;
    }

    public void reloadGameModes() {
        try (InputStream gm = getResource("gamemodes.yml");
             InputStream mp = getResource("maps.yml")) {
            GameModes parsed = GameModes.load(gm, mp);
            if (!parsed.modeIds().isEmpty()) {
                gameModes = parsed;
            }
        } catch (IOException ex) {
            getLogger().warning("Could not re-read bundled gamemodes.yml/maps.yml: " + ex.getMessage());
        }
    }

    public File kitsDir() {
        return new File(getDataFolder(), "kits");
    }

    /** Load a gamemode kit from the (editable) data-folder copy, falling back to the jar. */
    public Map<Integer, ItemStack> loadGamemodeKit(String modeId) {
        File file = new File(kitsDir(), modeId + ".json");
        try {
            if (file.exists()) {
                return KitLoader.readKit(file);
            }
            try (InputStream in = getResource("kits/" + modeId + ".json")) {
                if (in != null) {
                    return KitLoader.parseKit(in);
                }
            }
        } catch (Exception ex) {
            getLogger().warning("Failed to load kit '" + modeId + "': " + ex.getMessage());
        }
        return Map.of();
    }

    private void extractBundledKits() {
        File dir = kitsDir();
        try {
            Files.createDirectories(dir.toPath());
            forEachJarEntry("kits/", (name, in) -> {
                if (!name.endsWith(".json")) {
                    return;
                }
                File out = new File(dir, name.substring("kits/".length()));
                if (!out.exists()) {
                    Files.copy(in, out.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
            });
        } catch (IOException ex) {
            getLogger().warning("Kit extraction failed: " + ex.getMessage());
        }
    }

    private void extractDatapack() {
        if (Bukkit.getWorlds().isEmpty()) {
            return;
        }
        File worldFolder = Bukkit.getWorlds().get(0).getWorldFolder();
        File dest = new File(worldFolder, "datapacks/ApexPvP");
        if (new File(dest, "pack.mcmeta").exists()) {
            return;
        }
        try {
            forEachJarEntry("datapack/", (name, in) -> {
                Path out = dest.toPath().resolve(name.substring("datapack/".length()));
                if (out.getParent() != null) {
                    Files.createDirectories(out.getParent());
                }
                Files.copy(in, out, StandardCopyOption.REPLACE_EXISTING);
            });
            getLogger().info("Extracted maps datapack to " + dest
                    + " - restart the server (or run /reload) so it loads, then use /apexpvp map.");
        } catch (IOException ex) {
            getLogger().warning("Datapack extraction failed: " + ex.getMessage());
        }
    }

    private interface EntryConsumer {
        void accept(String name, InputStream in) throws IOException;
    }

    private void forEachJarEntry(String prefix, EntryConsumer consumer) throws IOException {
        try (JarFile jar = new JarFile(getFile())) {
            Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                if (entry.isDirectory() || !entry.getName().startsWith(prefix)) {
                    continue;
                }
                try (InputStream in = jar.getInputStream(entry)) {
                    consumer.accept(entry.getName(), in);
                }
            }
        }
    }
}
