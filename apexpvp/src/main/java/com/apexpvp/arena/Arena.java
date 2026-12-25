package com.apexpvp.arena;

import com.apexpvp.match.Match;
import java.util.EnumSet;
import java.util.Set;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.util.BoundingBox;

/** A pasted arena on the grid. One match at a time; blocks are restored after every round. */
public final class Arena {
    /** Horizontal margin around the footprint that still belongs to the arena (builds, explosions). */
    public static final int MARGIN = 12;

    public final String name;
    public final EnumSet<ArenaTag> tags;
    public final String worldName;
    public final int gridX, gridZ;
    public final int originX, originY, originZ, sizeX, sizeY, sizeZ;
    public final String source;
    public final int quality;
    private final double[] spawn1, spawn2;

    private transient Match match;
    private transient boolean busy;

    public Arena(String name, Set<ArenaTag> tags, String worldName, int gridX, int gridZ, int originX, int originY, int originZ,
                 int sizeX, int sizeY, int sizeZ, double[] spawn1, double[] spawn2, String source, int quality) {
        this.name = name;
        this.tags = tags.isEmpty() ? EnumSet.of(ArenaTag.FLAT) : EnumSet.copyOf(tags);
        this.worldName = worldName;
        this.gridX = gridX;
        this.gridZ = gridZ;
        this.originX = originX;
        this.originY = originY;
        this.originZ = originZ;
        this.sizeX = sizeX;
        this.sizeY = sizeY;
        this.sizeZ = sizeZ;
        this.spawn1 = spawn1;
        this.spawn2 = spawn2;
        this.source = source;
        this.quality = quality;
    }

    public double[] spawn1Raw() { return spawn1.clone(); }
    public double[] spawn2Raw() { return spawn2.clone(); }

    public void setSpawn(int which, Location l) {
        double[] t = which == 1 ? spawn1 : spawn2;
        t[0] = l.getX(); t[1] = l.getY(); t[2] = l.getZ(); t[3] = l.getYaw();
    }

    public Location spawn(World w, int which) {
        double[] s = which == 1 ? spawn1 : spawn2;
        return new Location(w, s[0], s[1], s[2], (float) s[3], 0f);
    }

    /** Spawn for team {@code index}; teams beyond two are spread around the arena centre. */
    public Location spawnFor(World w, int index, int teams) {
        if (teams <= 2) return spawn(w, index == 0 ? 1 : 2);
        Location a = spawn(w, 1), b = spawn(w, 2);
        double cx = (a.getX() + b.getX()) / 2, cz = (a.getZ() + b.getZ()) / 2;
        double r = Math.hypot(a.getX() - cx, a.getZ() - cz);
        double angle = Math.PI * 2 * index / teams;
        double x = cx + Math.cos(angle) * r, z = cz + Math.sin(angle) * r;
        Location l = new Location(w, x, Math.max(a.getY(), b.getY()), z);
        l.setDirection(new org.bukkit.util.Vector(cx - x, 0, cz - z));
        int top = w.getHighestBlockYAt(l.getBlockX(), l.getBlockZ());
        if (top > originY - 2 && top < originY + sizeY + 2) l.setY(top + 1);
        return l;
    }

    public Location center(World w) {
        return new Location(w, originX + sizeX / 2.0, originY + sizeY + 2, originZ + sizeZ / 2.0);
    }

    public int minX() { return originX - MARGIN; }
    public int maxX() { return originX + sizeX - 1 + MARGIN; }
    public int minZ() { return originZ - MARGIN; }
    public int maxZ() { return originZ + sizeZ - 1 + MARGIN; }
    public int minY() { return originY - 8; }
    public int maxY(int buildHeight) { return originY + sizeY + Math.max(4, buildHeight); }

    public boolean contains(int x, int y, int z) {
        return x >= minX() && x <= maxX() && z >= minZ() && z <= maxZ() && y >= minY() && y <= originY + sizeY + 64;
    }

    public BoundingBox box() {
        return new BoundingBox(minX(), minY(), minZ(), maxX() + 1, originY + sizeY + 64, maxZ() + 1);
    }

    /** Y below which a fighter is out: 2.5 under the spawns for sumo, otherwise under the arena. */
    public double deathY(boolean sumo) {
        if (sumo || tags.contains(ArenaTag.SUMO)) return Math.min(spawn1[1], spawn2[1]) - 2.5;
        return originY - 4;
    }

    public Match match() { return match; }
    public void match(Match m) { match = m; }
    public boolean busy() { return busy || match != null; }
    public void busy(boolean b) { busy = b; }
    public boolean available() { return !busy && match == null; }
}
