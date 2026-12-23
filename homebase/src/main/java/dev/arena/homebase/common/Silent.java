package dev.arena.homebase.common;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/** The maths of the two silent cannons (anvil and sulfur cube), shared by both editions. */
public final class Silent {
    private Silent() {}
    public static final int ANVIL_HEIGHT = 30, ANVIL_MAX_DAMAGE = 400;
    public static final float ANVIL_DAMAGE_PER_BLOCK = 20f;
    public static final int CUBES = 9, FUSE = 120, LIFE = FUSE + 2;
    public static final double BLAST_RADIUS = 7;
    public static final float BLAST_DAMAGE = 240;

    /** 49 anvils over a 7x7 square, the centre first. {dx, extra height, dz} */
    public static List<double[]> anvils() {
        List<double[]> out = new ArrayList<>();
        for (int ring = 0; ring <= 3; ring++)
            for (int x = -ring; x <= ring; x++)
                for (int z = -ring; z <= ring; z++)
                    if (Math.max(Math.abs(x), Math.abs(z)) == ring) out.add(new double[]{x, ring * 1.5, z});
        return out;
    }

    /** Block offsets inside the blast ball. */
    public static List<int[]> ball() {
        List<int[]> out = new ArrayList<>();
        int r = (int) BLAST_RADIUS;
        for (int x = -r; x <= r; x++) for (int y = -r; y <= r; y++) for (int z = -r; z <= r; z++)
            if (x * x + y * y + z * z <= BLAST_RADIUS * BLAST_RADIUS) out.add(new int[]{x, y, z});
        return out;
    }

    public static float damage(double distance) {
        return distance > BLAST_RADIUS + 1 ? 0 : (float) (BLAST_DAMAGE * (1 - distance / (BLAST_RADIUS + 2)));
    }

    /** A solid-block test at a point. */
    public interface Solid { boolean at(double x, double y, double z); }

    /** A bouncing cube: gravity, drag and bounces off floors and walls. x/y/z is the middle of its base. */
    public static final class Cube {
        public double x, y, z, vx, vy, vz;
        public int age;
        public Cube(double x, double y, double z, double vx, double vy, double vz) {
            this.x = x; this.y = y; this.z = z; this.vx = vx; this.vy = vy; this.vz = vz;
        }
        /** Cube i of the volley, thrown outwards from a point above the target. */
        public static Cube of(int i, double x, double y, double z) {
            double a = i * Math.PI / 4, speed = i == 0 ? 0 : 0.12;
            return new Cube(x, y, z, Math.cos(a) * speed, 0.1, Math.sin(a) * speed);
        }
        public void step(Solid solid) {
            age++;
            vy = Math.max(-1.5, vy - 0.05);
            if (solid.at(x + vx + Math.copySign(0.5, vx), y + 0.3, z)) vx = -vx * 0.7;
            if (solid.at(x, y + 0.3, z + vz + Math.copySign(0.5, vz))) vz = -vz * 0.7;
            x += vx;
            z += vz;
            if (vy < 0 && solid.at(x, y + vy, z)) {
                y = Math.floor(y + vy) + 1;
                vy = vy < -0.25 ? -vy * 0.65 : 0;
                vx *= 0.85;
                vz *= 0.85;
            } else y += vy;
        }
    }
}
