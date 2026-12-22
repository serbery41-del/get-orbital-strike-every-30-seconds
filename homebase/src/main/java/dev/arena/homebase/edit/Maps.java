package dev.arena.homebase.edit;

import dev.arena.homebase.HomebasePlugin;
import dev.arena.homebase.common.MapPack;
import dev.arena.homebase.common.Schem;
import dev.arena.homebase.common.Structures;
import dev.arena.homebase.core.Ui;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.entity.Player;

/**
 * Maps from plugins/Homebase/maps (zips such as "all maps in one.zip", or loose .schem/.litematic files).
 * Worlds become their own server world; schematics are pasted where the player stands.
 */
public final class Maps {
    private final HomebasePlugin hb;
    private volatile List<MapPack.Found> found;
    private boolean scanning;
    private final Set<String> loading = new HashSet<>();
    public static final List<String> BUILT_IN = List.of("war_arena", "null_fort", "clown_circus", "null_capital", "blue_null_capital");

    public Maps(HomebasePlugin hb) { this.hb = hb; dir().toFile().mkdirs(); }

    public Path dir() { return hb.getDataFolder().toPath().resolve("maps"); }
    /** Null until the first scan has finished. */
    public List<MapPack.Found> found() { return found; }

    /** Scans in the background: a big pack with nested zips takes a while the first time. */
    public void scan(Consumer<List<MapPack.Found>> done) {
        if (scanning) return;
        scanning = true;
        Bukkit.getScheduler().runTaskAsynchronously(hb, () -> {
            List<MapPack.Found> list;
            try { list = MapPack.scan(dir()); }
            catch (Exception e) { hb.getLogger().warning("Map scan failed: " + e); list = List.of(); }
            List<MapPack.Found> result = list;
            Bukkit.getScheduler().runTask(hb, () -> { scanning = false; found = result; if (done != null) done.accept(result); });
        });
    }

    private MapPack.Found get(String id) {
        if (found != null) for (MapPack.Found f : found) if (f.id().equalsIgnoreCase(id)) return f;
        return null;
    }

    /** Loads a built-in build, a schematic or a world. status receives short progress and error text. */
    public void load(Player p, String id, Consumer<String> status) {
        if (BUILT_IN.contains(id.toLowerCase(Locale.ROOT))) { paste(p, id.toLowerCase(Locale.ROOT), null, status); return; }
        if (found == null) { scan(list -> load(p, id, status)); return; }
        MapPack.Found map = get(id);
        if (map == null) { status.accept("No map called " + id); return; }
        if (map.kind() == MapPack.Kind.SCHEMATIC) paste(p, id, map, status);
        else world(p, map, status);
    }

    private void paste(Player p, String id, MapPack.Found map, Consumer<String> status) {
        status.accept("Reading " + id + "...");
        Bukkit.getScheduler().runTaskAsynchronously(hb, () -> {
            try {
                Litematic l;
                if (map == null) l = Structures.NAMES.contains(id) ? Structures.build(id) : EditMods.load(hb, id);
                else {
                    InputStream in = new ByteArrayInputStream(MapPack.schematicBytes(map));
                    l = MapPack.fileName(map).toLowerCase(Locale.ROOT).endsWith(".schem") ? Schem.read(id, in) : Litematic.read(in);
                }
                Bukkit.getScheduler().runTask(hb, () -> {
                    if (!p.isOnline()) return;
                    try {
                        hb.edits.session(p.getUniqueId()).clipboard = EditMods.clipboard(l, null);
                        EditMods.paste(hb, p, Integer.MAX_VALUE);
                    } catch (RuntimeException e) { status.accept(e.getMessage()); }
                });
            } catch (Exception e) {
                Bukkit.getScheduler().runTask(hb, () -> status.accept("Couldn't load " + id + ": " + e.getMessage()));
            }
        });
    }

    private void world(Player p, MapPack.Found map, Consumer<String> status) {
        String name = "hbmap_" + map.id();
        World loaded = Bukkit.getWorld(name);
        if (loaded != null) { p.teleport(loaded.getSpawnLocation()); return; }
        if (dev.arena.homebase.core.Platform.CARDBOARD) { status.accept("Loading map worlds needs Paper: the Cardboard layer on Fabric can't create worlds."); return; }
        if (!loading.add(name)) { status.accept(map.id() + " is already loading"); return; }
        status.accept("Unpacking " + map.id() + " (first time only)...");
        Bukkit.getScheduler().runTaskAsynchronously(hb, () -> {
            try {
                MapPack.extractWorld(map, Bukkit.getWorldContainer().toPath().resolve(name));
                Bukkit.getScheduler().runTask(hb, () -> {
                    loading.remove(name);
                    World w = new WorldCreator(name).createWorld();
                    if (w == null) { status.accept("Minecraft couldn't load " + map.id() + " (made in a newer version?)"); return; }
                    if (p.isOnline()) p.teleport(w.getSpawnLocation());
                });
            } catch (Exception e) {
                Bukkit.getScheduler().runTask(hb, () -> { loading.remove(name); status.accept("Couldn't unpack " + map.id() + ": " + e.getMessage()); });
            }
        });
    }

    /** /homebase maps [load <name>] */
    public void command(org.bukkit.command.CommandSender s, String[] a) {
        if (a.length >= 2 && a[0].equalsIgnoreCase("load")) {
            Player p = Ui.player(s);
            load(p, a[1], text -> p.sendActionBar(net.kyori.adventure.text.Component.text(text, Ui.WARN)));
            return;
        }
        scan(list -> {
            Ui.info(s, "Built in: " + String.join(", ", BUILT_IN));
            Ui.info(s, list.isEmpty() ? "Put map zips or schematics in plugins/Homebase/maps." : list.size() + " maps: "
                + String.join(", ", list.stream().map(f -> f.id() + (f.kind() == MapPack.Kind.WORLD ? " (world)" : "")).toList()));
        });
    }
}
