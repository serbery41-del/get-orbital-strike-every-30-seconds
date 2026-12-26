package com.apexpvp.command;

import com.apexpvp.ApexPvP;
import com.apexpvp.schematic.BlockGrid;
import com.apexpvp.schematic.SchematicPaster;
import java.util.*;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;

/**
 * Built-in mini WorldEdit for building arenas without an external plugin: two-point selections,
 * set / replace / copy / cut / paste. Copy captures a {@link BlockGrid} and paste goes through the
 * same ticked {@link SchematicPaster} as arena pastes, so big pastes never stall the main thread.
 * Set/replace/cut are synchronous and capped (see {@link #MAX_VOLUME}).
 */
public final class WorldEditService {
    private static final long MAX_VOLUME = 150_000L;
    private static final BlockData AIR = Bukkit.createBlockData(Material.AIR);

    private record Sel(Location a, Location b) {}

    private final ApexPvP plugin;
    private final Map<UUID, Sel> selections = new HashMap<>();
    private final Map<UUID, BlockGrid> clipboards = new HashMap<>();

    public WorldEditService(ApexPvP plugin) { this.plugin = plugin; }

    // ------------------------------------------------------------------ positions

    public String pos(Player p, boolean first, Location loc) {
        Sel old = selections.get(p.getUniqueId());
        Location a = first ? loc : old == null ? null : old.a();
        Location b = first ? old == null ? null : old.b() : loc;
        selections.put(p.getUniqueId(), new Sel(a, b));
        return "Position " + (first ? 1 : 2) + " set to (" + loc.getBlockX() + ", " + loc.getBlockY() + ", " + loc.getBlockZ()
            + ") in " + loc.getWorld().getName() + ".";
    }

    public String info(Player p) {
        UUID id = p.getUniqueId();
        Sel s = selections.get(id);
        StringBuilder sb = new StringBuilder();
        if (s == null || s.a() == null || s.b() == null) {
            sb.append("No complete selection. Use <white>/apexpvp we pos1</white> and <white>/apexpvp we pos2</white>.");
        } else {
            sb.append("Selection ").append(sizeX(s)).append("×").append(sizeY(s)).append("×").append(sizeZ(s))
                .append(" = ").append(volume(s)).append(" blocks in ").append(s.a().getWorld().getName()).append(".");
        }
        BlockGrid clip = clipboards.get(id);
        sb.append(" Clipboard: ").append(clip == null ? "empty" : clip.blocks() + " blocks (" + clip.sizeX + "×" + clip.sizeY + "×" + clip.sizeZ + ").");
        return sb.toString();
    }

    public String clear(Player p) {
        selections.remove(p.getUniqueId());
        clipboards.remove(p.getUniqueId());
        return "Selection and clipboard cleared.";
    }

    // ------------------------------------------------------------------ operations

    public String set(Player p, BlockData data) {
        Sel s = require(p);
        long vol = volume(s);
        int changed = 0;
        for (int x = minX(s); x <= maxX(s); x++)
            for (int y = minY(s); y <= maxY(s); y++)
                for (int z = minZ(s); z <= maxZ(s); z++) {
                    Block b = block(s, x, y, z);
                    if (!b.getBlockData().equals(data)) { b.setBlockData(data, false); changed++; }
                }
        return "Set " + changed + "/" + vol + " blocks to " + data.getMaterial().getKey().getKey() + ".";
    }

    public String replace(Player p, BlockData from, BlockData to) {
        Sel s = require(p);
        long vol = volume(s);
        int changed = 0;
        for (int x = minX(s); x <= maxX(s); x++)
            for (int y = minY(s); y <= maxY(s); y++)
                for (int z = minZ(s); z <= maxZ(s); z++) {
                    Block b = block(s, x, y, z);
                    if (b.getBlockData().equals(from)) { b.setBlockData(to, false); changed++; }
                }
        return "Replaced " + changed + "/" + vol + " blocks.";
    }

    public String copy(Player p, boolean cut) {
        Sel s = require(p);
        volume(s); // enforces the cap
        int sx = sizeX(s), sy = sizeY(s), sz = sizeZ(s);
        Map<String, Integer> paletteIndex = new LinkedHashMap<>();
        List<String> palette = new ArrayList<>();
        List<Integer> pos = new ArrayList<>(), pal = new ArrayList<>();
        for (int x = minX(s); x <= maxX(s); x++)
            for (int y = minY(s); y <= maxY(s); y++)
                for (int z = minZ(s); z <= maxZ(s); z++) {
                    Block b = block(s, x, y, z);
                    if (b.getType().isAir()) continue;
                    String ds = b.getBlockData().getAsString();
                    Integer idx = paletteIndex.get(ds);
                    if (idx == null) { idx = palette.size(); paletteIndex.put(ds, idx); palette.add(ds); }
                    int rx = x - minX(s), ry = y - minY(s), rz = z - minZ(s);
                    pos.add((ry * sz + rz) * sx + rx);
                    pal.add(idx);
                    if (cut) b.setBlockData(AIR, false);
                }
        int[] posArr = pos.stream().mapToInt(Integer::intValue).toArray();
        int[] palArr = pal.stream().mapToInt(Integer::intValue).toArray();
        clipboards.put(p.getUniqueId(), new BlockGrid("clipboard", p.getName(), "apexpvp-we", sx, sy, sz, palette, posArr, palArr, 0, 0, null));
        return (cut ? "Cut " : "Copied ") + posArr.length + " blocks (" + sx + "×" + sy + "×" + sz + ") to the clipboard.";
    }

    /** Pastes the clipboard at position 1 in the background; returns the immediate acknowledgement. */
    public String paste(Player p, Consumer<String> feedback) {
        BlockGrid grid = clipboards.get(p.getUniqueId());
        if (grid == null) throw new IllegalArgumentException("Clipboard is empty — copy something first (/apexpvp we copy).");
        Sel s = selections.get(p.getUniqueId());
        if (s == null || s.a() == null) throw new IllegalArgumentException("Set position 1 first (/apexpvp we pos1) — that is where the clipboard pastes.");
        World world = s.a().getWorld();
        int ox = s.a().getBlockX(), oy = s.a().getBlockY(), oz = s.a().getBlockZ();
        for (int cx = ox >> 4; cx <= (ox + grid.sizeX - 1) >> 4; cx++)
            for (int cz = oz >> 4; cz <= (oz + grid.sizeZ - 1) >> 4; cz++) world.getChunkAt(cx, cz);
        plugin.jobs().add(new SchematicPaster(world, grid, ox, oy, oz, plugin.cfg().pasteBlocksPerTick, false,
            (placed, unknown) -> feedback.accept("Pasted " + placed + " blocks at (" + ox + ", " + oy + ", " + oz + ")"
                + (unknown > 0 ? " (" + unknown + " unknown skipped)" : "") + ".")));
        return "Pasting " + grid.blocks() + " blocks at (" + ox + ", " + oy + ", " + oz + ")…";
    }

    // ------------------------------------------------------------------ helpers

    private Sel require(Player p) {
        Sel s = selections.get(p.getUniqueId());
        if (s == null || s.a() == null || s.b() == null)
            throw new IllegalArgumentException("Set both positions first (/apexpvp we pos1, /apexpvp we pos2).");
        if (s.a().getWorld() != s.b().getWorld()) throw new IllegalArgumentException("Positions are in different worlds.");
        return s;
    }

    private long volume(Sel s) {
        long v = (long) sizeX(s) * sizeY(s) * sizeZ(s);
        if (v > MAX_VOLUME) throw new IllegalArgumentException("Selection too large: " + v + " blocks (max " + MAX_VOLUME + "). Shrink it or split the job.");
        return v;
    }

    private static Block block(Sel s, int x, int y, int z) { return s.a().getWorld().getBlockAt(x, y, z); }

    private static int minX(Sel s) { return Math.min(s.a().getBlockX(), s.b().getBlockX()); }
    private static int maxX(Sel s) { return Math.max(s.a().getBlockX(), s.b().getBlockX()); }
    private static int minY(Sel s) { return Math.min(s.a().getBlockY(), s.b().getBlockY()); }
    private static int maxY(Sel s) { return Math.max(s.a().getBlockY(), s.b().getBlockY()); }
    private static int minZ(Sel s) { return Math.min(s.a().getBlockZ(), s.b().getBlockZ()); }
    private static int maxZ(Sel s) { return Math.max(s.a().getBlockZ(), s.b().getBlockZ()); }
    private static int sizeX(Sel s) { return maxX(s) - minX(s) + 1; }
    private static int sizeY(Sel s) { return maxY(s) - minY(s) + 1; }
    private static int sizeZ(Sel s) { return maxZ(s) - minZ(s) + 1; }
}
