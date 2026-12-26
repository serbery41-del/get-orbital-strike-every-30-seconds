package com.apexpvp.arena;

import com.apexpvp.util.Packed;
import com.apexpvp.util.TickJobs;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;

/**
 * Restores a round's snapshot a slice at a time ({@code reset.blocks-per-tick}), without physics, then clears the
 * snapshot and runs the callback. Liquids and fire that spread during the round were snapshotted as their original
 * (usually air) state, so restoring removes them too.
 */
public final class ArenaResetter implements TickJobs.Job {
    private final World world;
    private final Arena arena;
    private final BlockSnapshot snapshot;
    private final int perTick;
    private final Runnable callback;
    private int index;

    public ArenaResetter(World world, Arena arena, BlockSnapshot snapshot, int perTick, Runnable callback) {
        this.world = world;
        this.arena = arena;
        this.snapshot = snapshot;
        this.perTick = perTick;
        this.callback = callback;
    }

    @Override
    public boolean step() {
        int end = Math.min(snapshot.size(), index + perTick);
        for (; index < end; index++) {
            long key = snapshot.key(index);
            BlockData original = snapshot.dataAt(key);
            Block b = world.getBlockAt(Packed.x(key), Packed.y(key), Packed.z(key));
            b.setBlockData(original, false);
            BlockState tile = snapshot.tileAt(key);
            if (tile != null) tile.update(true, false);
        }
        return index >= snapshot.size();
    }

    @Override
    public void done() {
        snapshot.clear();
        callback.run();
    }

    @Override
    public void cancelled() {
        // Finish synchronously on shutdown so no arena is left damaged.
        while (!step()) { /* drain */ }
        snapshot.clear();
    }

    @Override
    public String describe() { return "reset " + arena.name + " " + index + "/" + snapshot.size(); }
}
