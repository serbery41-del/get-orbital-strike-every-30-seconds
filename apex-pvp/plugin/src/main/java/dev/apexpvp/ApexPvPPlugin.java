package dev.apexpvp;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Enumeration;
import java.util.HashMap;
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

    // Per-map spawn alternation so the 1st player lands on spawn A, the 2nd on spawn B, ...
    private final Map<String, Integer> spawnToggle = new HashMap<>();

    // Lobby/arena marker (dataFolder/lobby-location.txt):
    //   lobby=<world>;<x>;<y>;<z>   arena=<world>;<x>;<y>;<z>   (origin-corner feet positions)
    private String lobbyWorld;
    private int lobbyX, lobbyY, lobbyZ;
    private String arenaWorld;
    private int arenaX, arenaY, arenaZ;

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
        loadLobbyMarker();
        getServer().getPluginManager().registerEvents(new LobbyMenuListener(this), this);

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

    // ------------------------------------------------------------ lobby/arena

    /** Origin-corner feet location of the built lobby pavilion, or null if none built yet. */
    public Location lobbyOrigin() {
        World w = lobbyWorld == null ? null : Bukkit.getWorld(lobbyWorld);
        return w == null ? null : new Location(w, lobbyX, lobbyY, lobbyZ);
    }

    /** Origin-corner feet location where menu-picked arenas are built (lobby + 120z). */
    public Location arenaOrigin() {
        World w = arenaWorld == null ? null : Bukkit.getWorld(arenaWorld);
        return w == null ? null : new Location(w, arenaX, arenaY, arenaZ);
    }

    /** Remember a freshly built lobby (and derive the arena origin 120 blocks south). */
    public void rememberLobby(Location originFeet) {
        lobbyWorld = originFeet.getWorld().getName();
        lobbyX = originFeet.getBlockX();
        lobbyY = originFeet.getBlockY();
        lobbyZ = originFeet.getBlockZ();
        arenaWorld = lobbyWorld;
        arenaX = lobbyX;
        arenaY = lobbyY;
        arenaZ = lobbyZ + 120;
        try {
            Files.writeString(markerFile().toPath(),
                    "lobby=" + lobbyWorld + ";" + lobbyX + ";" + lobbyY + ";" + lobbyZ + "\n"
                            + "arena=" + arenaWorld + ";" + arenaX + ";" + arenaY + ";" + arenaZ + "\n");
        } catch (IOException ex) {
            getLogger().warning("Could not save lobby-location.txt: " + ex.getMessage());
        }
    }

    private File markerFile() {
        return new File(getDataFolder(), "lobby-location.txt");
    }

    private void loadLobbyMarker() {
        File f = markerFile();
        if (!f.exists()) {
            return;
        }
        try {
            for (String line : Files.readAllLines(f.toPath())) {
                line = line.trim();
                if (line.startsWith("lobby=") || line.startsWith("arena=")) {
                    String[] parts = line.substring(6).split(";");
                    if (parts.length == 4) {
                        int x = Integer.parseInt(parts[1]);
                        int y = Integer.parseInt(parts[2]);
                        int z = Integer.parseInt(parts[3]);
                        if (line.startsWith("lobby=")) {
                            lobbyWorld = parts[0]; lobbyX = x; lobbyY = y; lobbyZ = z;
                        } else {
                            arenaWorld = parts[0]; arenaX = x; arenaY = y; arenaZ = z;
                        }
                    }
                }
            }
        } catch (Exception ex) {
            getLogger().warning("Could not read lobby-location.txt: " + ex.getMessage());
        }
    }

    /**
     * Lobby-menu play flow: load the gamemode kit, then (when a lobby arena
     * origin is known) build that arena there and teleport to its spawn.
     */
    public void playGamemode(Player player, String modeId) {
        if (!player.hasPermission("apexpvp.kit")) {
            player.sendMessage("§cYou don't have permission to take kits (apexpvp.kit).");
            return;
        }
        Map<Integer, ItemStack> kit = loadGamemodeKit(modeId);
        if (kit.isEmpty()) {
            player.sendMessage("§cUnknown or empty gamemode '" + modeId + "'.");
            return;
        }
        KitLoader.apply(player, kit);
        String display = gameModes.mode(modeId) != null ? gameModes.mode(modeId).display() : modeId;
        String mapId = gameModes.resolveMapId(modeId);
        Location arena = arenaOrigin();
        if (arena == null || mapId == null) {
            player.sendMessage("§aLoaded kit: §f" + display + "§a. §7No lobby arena yet - "
                    + "run §f/apexpvp lobby §7first, or §f/apexpvp map <gamemode>§7.");
            return;
        }
        player.teleport(arena.clone().add(0.5, 0, 0.5));
        boolean ok = player.performCommand("function apex:build_" + mapId);
        if (!ok) {
            player.sendMessage("§eKit loaded, but the maps datapack isn't loaded yet - "
                    + "restart the server once after first install, then pick again.");
            return;
        }
        int[] spawn = gameModes.spawnA(mapId);
        int[] spawnB = gameModes.spawnB(mapId);
        if (spawnB != null) {
            int pick = spawnToggle.merge(mapId, 1, Integer::sum);
            if (pick % 2 == 0) {
                spawn = spawnB;
            }
        }
        if (spawn != null) {
            player.teleport(new Location(arena.getWorld(),
                    arena.getBlockX() + spawn[0] + 0.5,
                    arena.getBlockY() + spawn[1],
                    arena.getBlockZ() + spawn[2] + 0.5));
        }
        player.sendMessage("§a" + display + " §7- kit loaded, arena built. Good luck!");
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
