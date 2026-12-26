package com.apexpvp.schematic;

import com.apexpvp.util.TickJobs;
import java.util.function.BiConsumer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;

/**
 * Tick-sliced paste of a {@link BlockGrid}. With {@code clear} the whole volume is rewritten (air included), which
 * is how an arena is re-pasted over an older copy; otherwise only the non-air blocks are placed.
 */
public final class SchematicPaster implements TickJobs.Job {
    /** Soft per-step time cap: a step stops early (and resumes next tick) past this, so mass startup
     *  pastes can't starve logins, matches and other tasks on slow hardware. */
    private static final long STEP_BUDGET_NANOS = 4_000_000L;
    private final World world;
    private final BlockGrid grid;
    private final int ox, oy, oz, perTick;
    private final boolean clear;
    private final BlockData[] palette;
    private final BlockData air = Material.AIR.createBlockData();
    private final BiConsumer<Integer, Integer> callback;
    private final int[] dense;
    private int index, placed, unknown;

    public SchematicPaster(World world, BlockGrid grid, int ox, int oy, int oz, int perTick, boolean clear, BiConsumer<Integer, Integer> callback) {
        this.world = world;
        this.grid = grid;
        this.ox = ox;
        this.oy = oy;
        this.oz = oz;
        this.perTick = perTick;
        this.clear = clear;
        this.callback = callback;
        palette = new BlockData[grid.palette.size()];
        for (int i = 0; i < palette.length; i++) palette[i] = parse(grid.palette.get(i));
        dense = clear ? grid.dense() : null;
    }

    private BlockData parse(String state) {
        try {
            return Bukkit.createBlockData(state);
        } catch (IllegalArgumentException e) {
            int b = state.indexOf('[');
            if (b > 0) {
                try { return Bukkit.createBlockData(state.substring(0, b)); } catch (IllegalArgumentException ignored) { /* unknown block */ }
            }
            unknown++;
            return null;
        }
    }

    public int unknownBlockTypes() { return unknown; }

    @Override
    public boolean step() {
        if (clear) {
            int volume = dense.length, work = 0, n = 0;
            long deadline = System.nanoTime() + STEP_BUDGET_NANOS;
            while (index < volume && work < perTick * 4) {
                int i = index++;
                int x = i % grid.sizeX, z = (i / grid.sizeX) % grid.sizeZ, y = i / (grid.sizeX * grid.sizeZ);
                Block b = world.getBlockAt(ox + x, oy + y, oz + z);
                int p = dense[i];
                BlockData want = p < 0 ? null : palette[p];
                work++;
                if (want == null) {
                    if (!b.getType().isAir()) { b.setBlockData(air, false); work += 3; }
                } else if (b.getType() != want.getMaterial() || !b.getBlockData().equals(want)) {
                    b.setBlockData(want, false);
                    placed++;
                    work += 3;
                }
                if ((++n & 255) == 255 && System.nanoTime() > deadline) break;
            }
            return index >= volume;
        }
        int end = Math.min(grid.pos.length, index + perTick);
        long deadline = System.nanoTime() + STEP_BUDGET_NANOS;
        for (int n = 0; index < end; index++, n++) {
            int p = grid.pos[index];
            BlockData d = palette[grid.pal[index]];
            if (d != null) {
                world.getBlockAt(ox + grid.x(p), oy + grid.y(p), oz + grid.z(p)).setBlockData(d, false);
                placed++;
            }
            if ((n & 255) == 255 && System.nanoTime() > deadline) break;
        }
        return index >= grid.pos.length;
    }

    @Override
    public void done() { callback.accept(placed, unknown); }

    @Override
    public String describe() {
        long total = clear ? dense.length : grid.pos.length;
        return "paste " + grid.name + " " + index + "/" + total;
    }
}
