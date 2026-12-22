package dev.arena.homebase.common;

import dev.arena.homebase.edit.Litematic;
import dev.arena.homebase.edit.Nbt;
import java.io.*;
import java.util.*;

/** Reads Sponge .schem files (versions 2 and 3, as saved by WorldEdit) into the same block list litematics use. */
public final class Schem {
    private Schem() {}

    @SuppressWarnings("unchecked")
    public static Litematic read(String name, InputStream in) throws IOException {
        Map<String, Object> root = Nbt.read(in);
        if (root.get("Schematic") instanceof Map<?, ?> inner) root = (Map<String, Object>) inner;
        Map<String, Object> blocks = root.get("Blocks") instanceof Map<?, ?> b ? (Map<String, Object>) b : root;
        Object pal = blocks.get("Palette"), data = blocks.containsKey("Data") ? blocks.get("Data") : blocks.get("BlockData");
        if (!(pal instanceof Map<?, ?>) || !(data instanceof byte[]) || !(root.get("Width") instanceof Number))
            throw new IOException("Not a Sponge .schem file");
        int w = ((Number) root.get("Width")).intValue() & 0xffff, h = ((Number) root.get("Height")).intValue() & 0xffff,
            l = ((Number) root.get("Length")).intValue() & 0xffff;
        long volume = (long) w * h * l;
        if (volume > 64_000_000L) throw new IOException("Schematic too large");
        Map<Integer, String> states = new HashMap<>();
        for (Map.Entry<String, Object> e : ((Map<String, Object>) pal).entrySet()) states.put(((Number) e.getValue()).intValue(), e.getKey());
        List<String> palette = new ArrayList<>();
        Map<Integer, Integer> remap = new HashMap<>();
        for (Map.Entry<Integer, String> e : states.entrySet()) {
            String s = e.getValue();
            if (s.equals("minecraft:air") || s.equals("minecraft:cave_air") || s.equals("minecraft:void_air")) continue;
            remap.put(e.getKey(), palette.size());
            palette.add(s);
        }
        byte[] bytes = (byte[]) data;
        int[] pos = new int[1024], idx = new int[1024];
        int n = 0, at = 0;
        for (int i = 0; i < volume && at < bytes.length; i++) {
            int value = 0, shift = 0, b;
            do {
                if (at >= bytes.length || shift > 28) throw new IOException("Corrupt block data");
                b = bytes[at++];
                value |= (b & 0x7f) << shift;
                shift += 7;
            } while ((b & 0x80) != 0);
            Integer p = remap.get(value);
            if (p == null) continue;
            if (n == pos.length) { pos = Arrays.copyOf(pos, n * 2); idx = Arrays.copyOf(idx, n * 2); }
            pos[n] = i;
            idx[n++] = p;
        }
        return Litematic.of(name, "schem", w, h, l, palette, Arrays.copyOf(pos, n), Arrays.copyOf(idx, n));
    }
}
