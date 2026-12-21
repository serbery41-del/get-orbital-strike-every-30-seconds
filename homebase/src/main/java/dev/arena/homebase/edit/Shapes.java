package dev.arena.homebase.edit;

/** Region shapes as pure predicates over block coordinates (unit tested). */
public final class Shapes {
    private Shapes() {}

    public interface Shape {
        int minX(); int minY(); int minZ(); int maxX(); int maxY(); int maxZ();
        boolean contains(int x, int y, int z);
        default long volumeBox() { return (long) (maxX() - minX() + 1) * (maxY() - minY() + 1) * (maxZ() - minZ() + 1); }
        default long count() {
            long n = 0;
            for (int y = minY(); y <= maxY(); y++) for (int z = minZ(); z <= maxZ(); z++) for (int x = minX(); x <= maxX(); x++) if (contains(x, y, z)) n++;
            return n;
        }
    }

    public record Cuboid(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) implements Shape {
        public static Cuboid of(int x1, int y1, int z1, int x2, int y2, int z2) {
            return new Cuboid(Math.min(x1, x2), Math.min(y1, y2), Math.min(z1, z2), Math.max(x1, x2), Math.max(y1, y2), Math.max(z1, z2));
        }
        public boolean contains(int x, int y, int z) { return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ; }
    }

    public record Sphere(int cx, int cy, int cz, double r, boolean hollow) implements Shape {
        public int minX() { return cx - (int) Math.ceil(r); } public int maxX() { return cx + (int) Math.ceil(r); }
        public int minY() { return cy - (int) Math.ceil(r); } public int maxY() { return cy + (int) Math.ceil(r); }
        public int minZ() { return cz - (int) Math.ceil(r); } public int maxZ() { return cz + (int) Math.ceil(r); }
        public boolean contains(int x, int y, int z) {
            double d = (double) (x - cx) * (x - cx) + (double) (y - cy) * (y - cy) + (double) (z - cz) * (z - cz);
            double outer = (r + 0.5) * (r + 0.5), inner = (r - 0.5) * (r - 0.5);
            return d <= outer && (!hollow || d > inner);
        }
    }

    public record Cylinder(int cx, int y0, int cz, double r, int h, boolean hollow) implements Shape {
        public int minX() { return cx - (int) Math.ceil(r); } public int maxX() { return cx + (int) Math.ceil(r); }
        public int minY() { return y0; } public int maxY() { return y0 + Math.max(1, h) - 1; }
        public int minZ() { return cz - (int) Math.ceil(r); } public int maxZ() { return cz + (int) Math.ceil(r); }
        public boolean contains(int x, int y, int z) {
            if (y < minY() || y > maxY()) return false;
            double d = (double) (x - cx) * (x - cx) + (double) (z - cz) * (z - cz);
            return d <= (r + 0.5) * (r + 0.5) && (!hollow || d > (r - 0.5) * (r - 0.5));
        }
    }

    /** Square pyramid standing on y0 with a base of (2*size-1) blocks. */
    public record Pyramid(int cx, int y0, int cz, int size, boolean hollow) implements Shape {
        public int minX() { return cx - size + 1; } public int maxX() { return cx + size - 1; }
        public int minY() { return y0; } public int maxY() { return y0 + size - 1; }
        public int minZ() { return cz - size + 1; } public int maxZ() { return cz + size - 1; }
        public boolean contains(int x, int y, int z) {
            int k = y - y0;
            if (k < 0 || k >= size) return false;
            int half = size - 1 - k, dx = Math.abs(x - cx), dz = Math.abs(z - cz);
            if (dx > half || dz > half) return false;
            return !hollow || dx == half || dz == half;
        }
    }
}
