package com.apexpvp.arena;

import com.apexpvp.util.Packed;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;

/**
 * Original state of every block changed during a round, keyed by packed coordinates. A block is captured only the
 * first time it changes, so the lookup on later changes is a single primitive-key hash probe.
 */
public final class BlockSnapshot {
    private final Long2ObjectOpenHashMap<BlockData> data = new Long2ObjectOpenHashMap<>(512);
    private final Long2ObjectOpenHashMap<BlockState> tiles = new Long2ObjectOpenHashMap<>();
    private final LongArrayList order = new LongArrayList(512);

    public boolean record(Block b) {
        long key = Packed.pack(b.getX(), b.getY(), b.getZ());
        if (data.containsKey(key)) return false;
        data.put(key, b.getBlockData());
        order.add(key);
        if (b.getType().isAir()) return true;
        BlockState st = b.getState(false);
        if (st instanceof TileState) tiles.put(key, b.getState());
        return true;
    }

    /** Record a known previous state (BlockPlaceEvent gives us the replaced state directly). */
    public void record(int x, int y, int z, BlockData previous) {
        long key = Packed.pack(x, y, z);
        if (data.containsKey(key)) return;
        data.put(key, previous);
        order.add(key);
    }

    public boolean contains(int x, int y, int z) { return data.containsKey(Packed.pack(x, y, z)); }

    public int size() { return order.size(); }

    public long key(int index) { return order.getLong(index); }

    public BlockData dataAt(long key) { return data.get(key); }

    public BlockState tileAt(long key) { return tiles.get(key); }

    public void clear() {
        data.clear();
        tiles.clear();
        order.clear();
    }
}
