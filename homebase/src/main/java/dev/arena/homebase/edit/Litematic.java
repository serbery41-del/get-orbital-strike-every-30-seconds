package dev.arena.homebase.edit;

import java.io.*;
import java.util.*;

/**
 * Reads .litematic files (Litematica format) into a sparse block list: only non-air blocks are kept, so a
 * 348x333x348 build costs ~10 MB instead of ~160 MB. Block entities (sign text, chest contents) are not restored.
 */
public final class Litematic {
    public final String name, author;
    public final int sizeX, sizeY, sizeZ;
    public final List<String> palette;
    /** Packed (y*sizeZ + z)*sizeX + x for each non-air block. */
    public final int[] pos;
    public final int[] pal;
    public final int blockEntities;

    private Litematic(String name, String author, int sx, int sy, int sz, List<String> palette, int[] pos, int[] pal, int be) {
        this.name = name; this.author = author; sizeX = sx; sizeY = sy; sizeZ = sz; this.palette = palette; this.pos = pos; this.pal = pal; blockEntities = be;
    }

    public int blocks() { return pos.length; }

    /** A build made in code or read from another format; same layout as a parsed litematic. */
    public static Litematic of(String name, String author, int sx, int sy, int sz, List<String> palette, int[] pos, int[] pal) {
        return new Litematic(name, author, sx, sy, sz, palette, pos, pal, 0);
    }

    @SuppressWarnings("unchecked")
    public static Litematic read(InputStream in) throws IOException {
        Map<String, Object> root = Nbt.read(in);
        Map<String, Object> meta = (Map<String, Object>) root.getOrDefault("Metadata", Map.of());
        Map<String, Object> regions = (Map<String, Object>) root.get("Regions");
        if (regions == null || regions.isEmpty()) throw new IOException("No regions in litematic");
        // Merge all regions into one bounding box.
        record R(int minX, int minY, int minZ, int sx, int sy, int sz, List<String> palette, long[] states, int be) {}
        List<R> rs = new ArrayList<>();
        int gMinX = Integer.MAX_VALUE, gMinY = Integer.MAX_VALUE, gMinZ = Integer.MAX_VALUE, gMaxX = Integer.MIN_VALUE, gMaxY = Integer.MIN_VALUE, gMaxZ = Integer.MIN_VALUE;
        for (Object o : regions.values()) {
            Map<String, Object> r = (Map<String, Object>) o;
            Map<String, Object> p = (Map<String, Object>) r.get("Position"), s = (Map<String, Object>) r.get("Size");
            int px = num(p, "x"), py = num(p, "y"), pz = num(p, "z"), sx = num(s, "x"), sy = num(s, "y"), sz = num(s, "z");
            int minX = sx < 0 ? px + sx + 1 : px, minY = sy < 0 ? py + sy + 1 : py, minZ = sz < 0 ? pz + sz + 1 : pz;
            sx = Math.abs(sx); sy = Math.abs(sy); sz = Math.abs(sz);
            List<String> palette = new ArrayList<>();
            for (Object e : (List<Object>) r.get("BlockStatePalette")) palette.add(state((Map<String, Object>) e));
            long[] states = (long[]) r.get("BlockStates");
            Object te = r.get("TileEntities");
            rs.add(new R(minX, minY, minZ, sx, sy, sz, palette, states, te instanceof List<?> l ? l.size() : 0));
            gMinX = Math.min(gMinX, minX); gMinY = Math.min(gMinY, minY); gMinZ = Math.min(gMinZ, minZ);
            gMaxX = Math.max(gMaxX, minX + sx); gMaxY = Math.max(gMaxY, minY + sy); gMaxZ = Math.max(gMaxZ, minZ + sz);
        }
        int SX = gMaxX - gMinX, SY = gMaxY - gMinY, SZ = gMaxZ - gMinZ;
        if ((long) SX * SY * SZ > Integer.MAX_VALUE) throw new IOException("Schematic too large");
        Map<String, Integer> global = new LinkedHashMap<>();
        int total = 0;
        for (R r : rs) total += countNonAir(r.palette, r.states, r.sx * r.sy * r.sz);
        int[] pos = new int[total], pal = new int[total];
        int k = 0, be = 0;
        for (R r : rs) {
            be += r.be;
            int[] map = new int[r.palette.size()];
            for (int i = 0; i < map.length; i++) map[i] = air(r.palette.get(i)) ? -1 : global.computeIfAbsent(r.palette.get(i), x -> global.size());
            int bits = Math.max(2, 32 - Integer.numberOfLeadingZeros(Math.max(1, r.palette.size() - 1)));
            long mask = (1L << bits) - 1;
            int volume = r.sx * r.sy * r.sz;
            for (int i = 0; i < volume; i++) {
                int v = get(r.states, i, bits, mask);
                if (v < 0 || v >= map.length || map[v] < 0) continue;
                int x = i % r.sx, z = (i / r.sx) % r.sz, y = i / (r.sx * r.sz);
                int gx = x + r.minX - gMinX, gy = y + r.minY - gMinY, gz = z + r.minZ - gMinZ;
                pos[k] = (gy * SZ + gz) * SX + gx;
                pal[k] = map[v];
                k++;
            }
        }
        return new Litematic(String.valueOf(meta.getOrDefault("Name", "schematic")), String.valueOf(meta.getOrDefault("Author", "?")), SX, SY, SZ,
            List.copyOf(global.keySet()), k == total ? pos : Arrays.copyOf(pos, k), k == total ? pal : Arrays.copyOf(pal, k), be);
    }

    private static int countNonAir(List<String> palette, long[] states, int volume) {
        boolean[] airIdx = new boolean[palette.size()];
        for (int i = 0; i < airIdx.length; i++) airIdx[i] = air(palette.get(i));
        int bits = Math.max(2, 32 - Integer.numberOfLeadingZeros(Math.max(1, palette.size() - 1)));
        long mask = (1L << bits) - 1;
        int n = 0;
        for (int i = 0; i < volume; i++) { int v = get(states, i, bits, mask); if (v >= 0 && v < airIdx.length && !airIdx[v]) n++; }
        return n;
    }

    /** Litematica's packed array: entries may span two longs. */
    static int get(long[] arr, int index, int bits, long mask) {
        long start = (long) index * bits;
        int a = (int) (start >> 6), b = (int) (((long) (index + 1) * bits - 1) >> 6);
        int off = (int) (start & 63);
        if (b >= arr.length) return -1;
        if (a == b) return (int) ((arr[a] >>> off) & mask);
        return (int) (((arr[a] >>> off) | (arr[b] << (64 - off))) & mask);
    }

    static boolean air(String s) { return s.equals("minecraft:air") || s.equals("minecraft:cave_air") || s.equals("minecraft:void_air"); }

    @SuppressWarnings("unchecked")
    static String state(Map<String, Object> e) {
        String name = String.valueOf(e.get("Name"));
        Object props = e.get("Properties");
        if (!(props instanceof Map<?, ?> m) || m.isEmpty()) return name;
        StringJoiner j = new StringJoiner(",", "[", "]");
        for (Map.Entry<String, Object> p : new TreeMap<>((Map<String, Object>) m).entrySet()) j.add(p.getKey() + "=" + p.getValue());
        return name + j;
    }

    private static int num(Map<String, Object> m, String k) { return ((Number) m.get(k)).intValue(); }
}
