package com.apexpvp.schematic;

import java.util.*;

/**
 * Format-neutral sparse block volume: every parser (Sponge v2/v3, legacy .schematic, .litematic) and the fallback
 * generator produce one of these, so scoring and pasting have a single code path. Only non-air blocks are stored.
 * Positions are packed as {@code (y * sizeZ + z) * sizeX + x}, the same order Sponge uses.
 */
public final class BlockGrid {
    public final String name, author, format;
    public final int sizeX, sizeY, sizeZ;
    public final List<String> palette;
    public final int[] pos, pal;
    public final int tileEntities, entities;
    /** Optional spawn hints in grid coordinates ({x,y,z} feet positions), or null to auto-detect. */
    public final int[][] spawns;

    public BlockGrid(String name, String author, String format, int sizeX, int sizeY, int sizeZ, List<String> palette, int[] pos, int[] pal,
                     int tileEntities, int entities, int[][] spawns) {
        if (pos.length != pal.length) throw new IllegalArgumentException("pos/pal length mismatch");
        this.name = name;
        this.author = author;
        this.format = format;
        this.sizeX = sizeX;
        this.sizeY = sizeY;
        this.sizeZ = sizeZ;
        this.palette = List.copyOf(palette);
        this.pos = pos;
        this.pal = pal;
        this.tileEntities = tileEntities;
        this.entities = entities;
        this.spawns = spawns;
    }

    public int blocks() { return pos.length; }
    public long volume() { return (long) sizeX * sizeY * sizeZ; }
    public int x(int packed) { return packed % sizeX; }
    public int z(int packed) { return (packed / sizeX) % sizeZ; }
    public int y(int packed) { return packed / (sizeX * sizeZ); }
    public int pack(int x, int y, int z) { return (y * sizeZ + z) * sizeX + x; }

    public String blockName(int paletteIndex) {
        String s = palette.get(paletteIndex);
        int b = s.indexOf('[');
        return b < 0 ? s : s.substring(0, b);
    }

    /** Dense palette-index array (-1 = air). Only call for volumes that fit comfortably in memory. */
    public int[] dense() {
        long v = volume();
        if (v > 32_000_000L) throw new IllegalStateException("Volume too large for dense view: " + v);
        int[] d = new int[(int) v];
        Arrays.fill(d, -1);
        for (int i = 0; i < pos.length; i++) d[pos[i]] = pal[i];
        return d;
    }

    public BlockGrid withSpawns(int[][] s) {
        return new BlockGrid(name, author, format, sizeX, sizeY, sizeZ, palette, pos, pal, tileEntities, entities, s);
    }

    /** Incremental builder used by parsers and the generator. Setting a block twice keeps the last value. */
    public static final class Builder {
        private final int sx, sy, sz;
        private final int[] cells;
        private final Map<String, Integer> paletteIndex = new LinkedHashMap<>();
        private int tileEntities, entities;
        private int[][] spawns;

        public Builder(int sx, int sy, int sz) {
            if (sx <= 0 || sy <= 0 || sz <= 0) throw new IllegalArgumentException("Bad size " + sx + "x" + sy + "x" + sz);
            if ((long) sx * sy * sz > 32_000_000L) throw new IllegalArgumentException("Too large");
            this.sx = sx; this.sy = sy; this.sz = sz;
            cells = new int[sx * sy * sz];
            Arrays.fill(cells, -1);
        }

        public int sizeX() { return sx; }
        public int sizeY() { return sy; }
        public int sizeZ() { return sz; }

        public Builder set(int x, int y, int z, String state) {
            if (x < 0 || y < 0 || z < 0 || x >= sx || y >= sy || z >= sz) return this;
            int i = (y * sz + z) * sx + x;
            if (state == null || BlockCategory.isAir(state)) { cells[i] = -1; return this; }
            String full = state.indexOf(':') < 0 ? "minecraft:" + state : state;
            cells[i] = paletteIndex.computeIfAbsent(full, k -> paletteIndex.size());
            return this;
        }

        public boolean isSet(int x, int y, int z) {
            if (x < 0 || y < 0 || z < 0 || x >= sx || y >= sy || z >= sz) return false;
            return cells[(y * sz + z) * sx + x] >= 0;
        }

        public Builder fill(int x1, int y1, int z1, int x2, int y2, int z2, String state) {
            for (int y = Math.min(y1, y2); y <= Math.max(y1, y2); y++)
                for (int z = Math.min(z1, z2); z <= Math.max(z1, z2); z++)
                    for (int x = Math.min(x1, x2); x <= Math.max(x1, x2); x++) set(x, y, z, state);
            return this;
        }

        public Builder tileEntities(int n) { tileEntities = n; return this; }
        public Builder entities(int n) { entities = n; return this; }
        public Builder spawns(int[][] s) { spawns = s; return this; }

        public BlockGrid build(String name, String author, String format) {
            int n = 0;
            for (int c : cells) if (c >= 0) n++;
            int[] pos = new int[n], pal = new int[n];
            int k = 0;
            for (int i = 0; i < cells.length; i++) if (cells[i] >= 0) { pos[k] = i; pal[k] = cells[i]; k++; }
            return new BlockGrid(name, author, format, sx, sy, sz, new ArrayList<>(paletteIndex.keySet()), pos, pal, tileEntities, entities, spawns);
        }
    }
}
