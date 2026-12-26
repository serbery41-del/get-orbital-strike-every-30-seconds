package com.apexpvp.schematic;

import java.io.*;
import java.util.*;

/**
 * Reads Sponge v2 and v3 ({@code .schem}), legacy MCEdit/WorldEdit ({@code .schematic}) and Litematica
 * ({@code .litematic}) files into a {@link BlockGrid}. Pure Java, no server needed. Sizes are capped so a hostile file
 * cannot exhaust memory.
 */
public final class SchematicParser {
    public static final long MAX_VOLUME = 16_000_000L;

    private SchematicParser() {}

    public static BlockGrid read(String fileName, byte[] data) throws IOException {
        Map<String, Object> root = Nbt.read(new ByteArrayInputStream(data));
        String name = fileName.replaceAll("\\.(schem|schematic|litematic)$", "");
        String lower = fileName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".litematic") || root.containsKey("Regions")) return litematic(name, data);
        if (root.get("Schematic") instanceof Map<?, ?> inner) return sponge(name, cast(inner));
        if (root.containsKey("Blocks") && root.get("Blocks") instanceof byte[]) return legacy(name, root);
        if (root.containsKey("Palette") || root.containsKey("Blocks") || root.containsKey("BlockData")) return sponge(name, root);
        throw new IOException("Unrecognised schematic format");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cast(Map<?, ?> m) { return (Map<String, Object>) m; }

    private static int num(Map<String, Object> m, String k) {
        Object o = m.get(k);
        if (!(o instanceof Number n)) throw new IllegalArgumentException("Missing " + k);
        return n.intValue() & (o instanceof Short ? 0xFFFF : 0xFFFFFFFF);
    }

    private static void checkSize(int w, int h, int l) throws IOException {
        if (w <= 0 || h <= 0 || l <= 0) throw new IOException("Empty schematic");
        if ((long) w * h * l > MAX_VOLUME) throw new IOException("Schematic too large (" + w + "x" + h + "x" + l + ")");
    }

    private static int listSize(Object o) { return o instanceof List<?> l ? l.size() : 0; }

    static BlockGrid sponge(String name, Map<String, Object> s) throws IOException {
        int version = s.get("Version") instanceof Number n ? n.intValue() : 2;
        int w = num(s, "Width"), h = num(s, "Height"), l = num(s, "Length");
        checkSize(w, h, l);
        Map<String, Object> paletteTag;
        byte[] data;
        int tiles, entities = listSize(s.get("Entities"));
        if (version >= 3) {
            Map<String, Object> blocks = s.get("Blocks") instanceof Map<?, ?> b ? cast(b) : null;
            if (blocks == null) throw new IOException("Sponge v3 schematic has no Blocks container");
            paletteTag = cast((Map<?, ?>) blocks.get("Palette"));
            data = (byte[]) blocks.get("Data");
            tiles = listSize(blocks.get("BlockEntities"));
        } else {
            paletteTag = cast((Map<?, ?>) s.get("Palette"));
            data = (byte[]) s.get("BlockData");
            tiles = listSize(s.get("BlockEntities")) + listSize(s.get("TileEntities"));
        }
        if (paletteTag == null || data == null) throw new IOException("Schematic is missing its palette or block data");
        String[] byId = new String[paletteTag.size()];
        for (Map.Entry<String, Object> e : paletteTag.entrySet()) {
            int id = ((Number) e.getValue()).intValue();
            if (id < 0 || id >= byId.length) throw new IOException("Palette id out of range");
            byId[id] = e.getKey();
        }
        String meta = "?";
        if (s.get("Metadata") instanceof Map<?, ?> m && m.get("Author") != null) meta = String.valueOf(m.get("Author"));
        BlockGrid.Builder b = new BlockGrid.Builder(w, h, l);
        int index = 0, i = 0, volume = w * h * l;
        while (i < data.length && index < volume) {
            int value = 0, shift = 0, cur;
            do {
                if (i >= data.length) throw new IOException("Truncated varint");
                cur = data[i++];
                value |= (cur & 0x7F) << shift;
                shift += 7;
                if (shift > 35) throw new IOException("Varint too long");
            } while ((cur & 0x80) != 0);
            if (value < 0 || value >= byId.length || byId[value] == null) throw new IOException("Unknown palette id " + value);
            int x = index % w, z = (index / w) % l, y = index / (w * l);
            if (!BlockCategory.isAir(byId[value])) b.set(x, y, z, byId[value]);
            index++;
        }
        return b.tileEntities(tiles).entities(entities).build(name, meta, "sponge-v" + version);
    }

    static BlockGrid legacy(String name, Map<String, Object> s) throws IOException {
        int w = num(s, "Width"), h = num(s, "Height"), l = num(s, "Length");
        checkSize(w, h, l);
        byte[] ids = (byte[]) s.get("Blocks");
        byte[] meta = s.get("Data") instanceof byte[] d ? d : new byte[ids.length];
        byte[] add = s.get("AddBlocks") instanceof byte[] a ? a : null;
        int volume = w * h * l;
        if (ids.length < volume) throw new IOException("Legacy schematic block array too short");
        BlockGrid.Builder b = new BlockGrid.Builder(w, h, l);
        for (int i = 0; i < volume; i++) {
            int id = ids[i] & 0xFF;
            if (add != null && (i >> 1) < add.length) id |= ((i & 1) == 0 ? (add[i >> 1] & 0x0F) : ((add[i >> 1] >> 4) & 0x0F)) << 8;
            if (id == 0) continue;
            int x = i % w, z = (i / w) % l, y = i / (w * l);
            b.set(x, y, z, "minecraft:" + LegacyBlocks.name(id, i < meta.length ? meta[i] : 0));
        }
        return b.tileEntities(listSize(s.get("TileEntities"))).entities(listSize(s.get("Entities"))).build(name, "?", "mcedit-legacy");
    }

    static BlockGrid litematic(String name, byte[] data) throws IOException {
        Litematic lm = Litematic.read(new ByteArrayInputStream(data));
        if ((long) lm.sizeX * lm.sizeY * lm.sizeZ > MAX_VOLUME) throw new IOException("Schematic too large");
        return new BlockGrid(lm.name.isBlank() ? name : lm.name, lm.author, "litematic", lm.sizeX, lm.sizeY, lm.sizeZ, lm.palette, lm.pos, lm.pal,
            lm.blockEntities, 0, null);
    }
}
