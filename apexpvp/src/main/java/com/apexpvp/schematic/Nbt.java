package com.apexpvp.schematic;

import java.io.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Minimal NBT reader (shared with Homebase) (Java edition, big-endian, optionally gzipped). Pure Java, unit tested. */
public final class Nbt {
    private Nbt() {}

    public static Map<String, Object> read(InputStream raw) throws IOException {
        BufferedInputStream in = new BufferedInputStream(raw, 1 << 16);
        in.mark(2);
        int a = in.read(), b = in.read();
        in.reset();
        InputStream src = (a == 0x1f && b == 0x8b) ? new BufferedInputStream(new GZIPInputStream(in, 1 << 16), 1 << 16) : in;
        DataInputStream d = new DataInputStream(src);
        int type = d.readUnsignedByte();
        if (type != 10) throw new IOException("Not an NBT compound (type " + type + ")");
        d.readUTF();
        @SuppressWarnings("unchecked") Map<String, Object> root = (Map<String, Object>) payload(d, 10, 0);
        return root;
    }

    private static Object payload(DataInputStream d, int type, int depth) throws IOException {
        if (depth > 512) throw new IOException("NBT nested too deep");
        switch (type) {
            case 1: return d.readByte();
            case 2: return d.readShort();
            case 3: return d.readInt();
            case 4: return d.readLong();
            case 5: return d.readFloat();
            case 6: return d.readDouble();
            case 7: { int n = len(d); byte[] x = new byte[n]; d.readFully(x); return x; }
            case 8: return d.readUTF();
            case 9: {
                int inner = d.readUnsignedByte(), n = len(d);
                List<Object> l = new ArrayList<>(Math.min(n, 1 << 16));
                for (int i = 0; i < n; i++) l.add(payload(d, inner, depth + 1));
                return l;
            }
            case 10: {
                Map<String, Object> m = new LinkedHashMap<>();
                while (true) {
                    int t = d.readUnsignedByte();
                    if (t == 0) return m;
                    String name = d.readUTF();
                    m.put(name, payload(d, t, depth + 1));
                }
            }
            case 11: { int n = len(d); int[] x = new int[n]; for (int i = 0; i < n; i++) x[i] = d.readInt(); return x; }
            case 12: { int n = len(d); long[] x = new long[n]; for (int i = 0; i < n; i++) x[i] = d.readLong(); return x; }
            default: throw new IOException("Bad NBT tag type " + type);
        }
    }

    private static int len(DataInputStream d) throws IOException {
        int n = d.readInt();
        if (n < 0 || n > 200_000_000) throw new IOException("Bad NBT length " + n);
        return n;
    }
}
