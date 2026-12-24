package com.prestige.core;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * Minimal, dependency-free reader for Litematica schematic files (.litematic).
 * Implements just enough of the NBT format (gzip container, big-endian tags)
 * to extract the palette and the bit-packed block-state stream, then unpacks
 * block indices with Litematica's cross-long packing algorithm. Used by the
 * Schematic Viewer module; deliberately has no Minecraft dependencies so it
 * can be unit-tested head-less.
 */
public final class SchematicParser {
	private SchematicParser() {
	}

	public record Schematic(int width, int height, int length, List<String> palette, long[] blockStates, int bits) {
		public int volume() {
			return width * height * length;
		}

		/** Block registry id at (x,y,z), or "" for air/out of bounds. */
		public String blockAt(int x, int y, int z) {
			if (x < 0 || y < 0 || z < 0 || x >= width || y >= height || z >= length) {
				return "";
			}
			if (bits <= 0) {
				return "";
			}
			// Litematica order: x fastest, then z, then y.
			long index = ((long) y * length + z) * width + x;
			long bitOffset = index * bits;
			int longIndex = (int) (bitOffset / 64);
			int bitInLong = (int) (bitOffset % 64);
			if (longIndex >= blockStates.length) {
				return "";
			}
			long value = blockStates[longIndex] >>> bitInLong;
			int remaining = 64 - bitInLong;
			if (remaining < bits && longIndex + 1 < blockStates.length) {
				value |= blockStates[longIndex + 1] << remaining;
			}
			long mask = bits >= 64 ? -1L : (1L << bits) - 1;
			int paletteIndex = (int) (value & mask);
			if (paletteIndex < 0 || paletteIndex >= palette.size()) {
				return "";
			}
			return palette.get(paletteIndex);
		}

		public int nonAirCount() {
			int count = 0;
			for (int y = 0; y < height; y++) {
				for (int z = 0; z < length; z++) {
					for (int x = 0; x < width; x++) {
						String id = blockAt(x, y, z);
						if (!id.isEmpty() && !id.endsWith(":air") && !id.equals("air")) {
							count++;
						}
					}
				}
			}
			return count;
		}
	}

	public static Schematic parse(Path file) throws IOException {
		byte[] raw;
		try (InputStream in = Files.newInputStream(file)) {
			raw = in.readAllBytes();
		}
		InputStream stream = raw.length >= 2 && (raw[0] & 0xFF) == 0x1F && (raw[1] & 0xFF) == 0x8B
				? new GZIPInputStream(new ByteArrayInputStream(raw))
				: new ByteArrayInputStream(raw);
		NbtReader reader = new NbtReader(new DataInputStream(stream));
		Object root = reader.readNamedTag();
		if (!(root instanceof Map<?, ?> rootMap)) {
			throw new IOException("Schematic root is not a compound");
		}
		Object schematicObj = rootMap.get("Schematic");
		Map<?, ?> schematic = schematicObj instanceof Map<?, ?> m ? m : rootMap;

		int width = intValue(schematic, "Width", 0);
		int height = intValue(schematic, "Height", 0);
		int length = intValue(schematic, "Length", 0);

		List<String> palette = new ArrayList<>();
		Object paletteObj = schematic.get("BlockStatePalette");
		if (paletteObj instanceof List<?> list) {
			for (Object entry : list) {
				if (entry instanceof Map<?, ?> entryMap) {
					Object name = entryMap.get("Name");
					palette.add(name == null ? "minecraft:air" : String.valueOf(name));
				} else {
					palette.add("minecraft:air");
				}
			}
		}
		if (palette.isEmpty()) {
			palette.add("minecraft:air");
		}
		long[] blockStates = new long[0];
		Object statesObj = schematic.get("BlockStates");
		if (statesObj instanceof long[] longs) {
			blockStates = longs;
		}
		int bits = Math.max(2, 32 - Integer.numberOfLeadingZeros(Math.max(1, palette.size() - 1)));
		return new Schematic(width, height, length, palette, blockStates, bits);
	}

	private static int intValue(Map<?, ?> map, String key, int fallback) {
		Object v = map.get(key);
		return v instanceof Number n ? n.intValue() : fallback;
	}

	/** Tiny recursive-descent NBT reader (tag types 0..12). */
	static final class NbtReader {
		private final DataInputStream in;

		NbtReader(DataInputStream in) {
			this.in = in;
		}

		Object readNamedTag() throws IOException {
			int type = in.readUnsignedByte();
			readUtf();
			return readPayload(type, 64);
		}

		private String readUtf() throws IOException {
			int len = in.readUnsignedShort();
			byte[] bytes = in.readNBytes(len);
			if (bytes.length < len) {
				throw new EOFException("Truncated NBT string");
			}
			return new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
		}

		private Object readPayload(int type, int depth) throws IOException {
			if (depth <= 0) {
				throw new IOException("NBT too deep");
			}
			return switch (type) {
				case 0 -> null;
				case 1 -> in.readByte();
				case 2 -> in.readShort();
				case 3 -> in.readInt();
				case 4 -> in.readLong();
				case 5 -> in.readFloat();
				case 6 -> in.readDouble();
				case 7 -> {
					int len = in.readInt();
					byte[] bytes = in.readNBytes(Math.max(0, len));
					yield bytes;
				}
				case 8 -> readUtf();
				case 9 -> {
					int elemType = in.readUnsignedByte();
					int len = in.readInt();
					List<Object> list = new ArrayList<>(Math.max(0, Math.min(len, 1_000_000)));
					for (int i = 0; i < len; i++) {
						list.add(readPayload(elemType, depth - 1));
					}
					yield list;
				}
				case 10 -> {
					Map<String, Object> map = new LinkedHashMap<>();
					while (true) {
						int childType = in.readUnsignedByte();
						if (childType == 0) {
							break;
						}
						String name = readUtf();
						map.put(name, readPayload(childType, depth - 1));
					}
					yield map;
				}
				case 11 -> {
					int len = in.readInt();
					int[] values = new int[Math.max(0, len)];
					for (int i = 0; i < len; i++) {
						values[i] = in.readInt();
					}
					yield values;
				}
				case 12 -> {
					int len = in.readInt();
					long[] values = new long[Math.max(0, len)];
					for (int i = 0; i < len; i++) {
						values[i] = in.readLong();
					}
					yield values;
				}
				default -> throw new IOException("Unknown NBT tag type " + type);
			};
		}
	}
}
