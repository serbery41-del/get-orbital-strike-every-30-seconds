package dev.arena.homebase.edit;

import dev.arena.homebase.HomebasePlugin;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.command.CommandSender;
import org.bukkit.scheduler.BukkitTask;

/**
 * Time-sliced block editing. Every running edit shares ONE budget per tick (default 30 ms, never more), so even a
 * 3-million-block paste can't freeze the server; it just takes longer.
 */
public final class EditQueue {
    public static final int HARD_CAP_MS = 30;

    /** Undo buffer: positions + previous block data, compact growable arrays. */
    public static final class Undo {
        public final World world;
        int[] xs = new int[1024], ys = new int[1024], zs = new int[1024];
        BlockData[] old = new BlockData[1024];
        public int size;
        public Undo(World w) { world = w; }
        void add(int x, int y, int z, BlockData d) {
            if (size == xs.length) {
                int n = size * 2;
                xs = Arrays.copyOf(xs, n); ys = Arrays.copyOf(ys, n); zs = Arrays.copyOf(zs, n); old = Arrays.copyOf(old, n);
            }
            xs[size] = x; ys[size] = y; zs[size] = z; old[size] = d; size++;
        }
    }

    /** Clipboard: sparse blocks relative to a min corner; offset = where the min corner goes relative to the paster. */
    public static final class Clipboard {
        public final int sx, sy, sz, offX, offY, offZ;
        public final BlockData[] palette;
        public final int[] pos, pal;
        public final String source;
        public Clipboard(int sx, int sy, int sz, int offX, int offY, int offZ, BlockData[] palette, int[] pos, int[] pal, String source) {
            this.sx = sx; this.sy = sy; this.sz = sz; this.offX = offX; this.offY = offY; this.offZ = offZ; this.palette = palette; this.pos = pos; this.pal = pal; this.source = source;
        }
        public int blocks() { return pos.length; }
    }

    public static final class Session {
        public Location pos1, pos2;
        public Clipboard clipboard;
        public final Deque<Undo> history = new ArrayDeque<>();
        public Shapes.Shape selection() {
            if (pos1 == null || pos2 == null) throw new IllegalStateException("Set both positions first (wooden axe or //pos1 //pos2).");
            if (!pos1.getWorld().equals(pos2.getWorld())) throw new IllegalStateException("Both positions must be in the same world.");
            return Shapes.Cuboid.of(pos1.getBlockX(), pos1.getBlockY(), pos1.getBlockZ(), pos2.getBlockX(), pos2.getBlockY(), pos2.getBlockZ());
        }
    }

    public abstract static class Job {
        public final String what;
        final CommandSender owner;
        final long started = System.currentTimeMillis();
        public long changed;
        boolean cancelled;
        Runnable onDone;
        Job(String what, CommandSender owner) { this.what = what; this.owner = owner; }
        /** Do work until the deadline; return true when finished. */
        abstract boolean step(long deadline);
        public double progress() { return 0; }
    }

    private final HomebasePlugin hb;
    private final List<Job> jobs = new ArrayList<>();
    private final Map<UUID, Session> sessions = new HashMap<>();
    private BukkitTask task;
    private int budgetMs = HARD_CAP_MS;
    private double maxTickMs, lastTickMs;
    private long ticks, ticksOverCap;

    public EditQueue(HomebasePlugin hb) { this.hb = hb; }

    public void budget(int ms) { budgetMs = Math.max(1, Math.min(HARD_CAP_MS, ms)); }
    public int budgetMs() { return budgetMs; }
    public int active() { return jobs.size(); }
    public double maxTickMs() { return maxTickMs; }
    public double lastTickMs() { return lastTickMs; }
    public void resetStats() { maxTickMs = 0; ticks = 0; ticksOverCap = 0; }
    public long ticks() { return ticks; }
    /** Ticks where edit work took longer than the cap (only possible through GC pauses or a slow single block). */
    public long ticksOverCap() { return ticksOverCap; }
    public Session session(UUID id) { return sessions.computeIfAbsent(id, k -> new Session()); }

    public void submit(Job j, Runnable onDone) {
        j.onDone = onDone;
        jobs.add(j);
        if (task == null) task = Bukkit.getScheduler().runTaskTimer(hb, this::tick, 1L, 1L);
    }

    public void cancelAll() { for (Job j : jobs) j.cancelled = true; jobs.clear(); if (task != null) { task.cancel(); task = null; } }

    private void tick() {
        long start = System.nanoTime();
        // Stop handing out work 4 ms early so the last block, bookkeeping, GC jitter and callbacks stay inside the cap.
        long deadline = start + Math.max(500_000L, budgetMs * 1_000_000L - 4_000_000L);
        Iterator<Job> it = jobs.iterator();
        List<Job> finished = new ArrayList<>();
        // Share the budget: each job gets an equal slice, unused time rolls over to the next.
        int left = jobs.size();
        while (it.hasNext()) {
            Job j = it.next();
            long now = System.nanoTime();
            if (now >= deadline) break;
            long slice = now + (deadline - now) / Math.max(1, left--);
            boolean done;
            try { done = j.cancelled || j.step(slice); }
            catch (Exception e) { hb.getLogger().warning("Edit failed: " + e); done = true; }
            if (done) { it.remove(); finished.add(j); }
        }
        lastTickMs = (System.nanoTime() - start) / 1e6;
        maxTickMs = Math.max(maxTickMs, lastTickMs);
        ticks++;
        if (lastTickMs > HARD_CAP_MS) ticksOverCap++;
        for (Job j : finished) {
            if (j.owner != null && !j.cancelled) j.owner.sendMessage(Component.text(String.format(Locale.ROOT, "%s done: %,d blocks in %.1fs.", j.what, j.changed, (System.currentTimeMillis() - j.started) / 1000.0), dev.arena.homebase.core.Ui.ON));
            if (j.onDone != null) j.onDone.run();
        }
        if (jobs.isEmpty() && task != null) { task.cancel(); task = null; }
    }

    // ---------------- block sources ----------------

    public interface Source { BlockData at(int x, int y, int z, Block current); }

    public static Source pattern(String raw) {
        List<PatternSpec.Part> parts = PatternSpec.parse(raw);
        BlockData[] data = new BlockData[parts.size()];
        double[] cum = new double[parts.size()];
        double total = 0;
        for (int i = 0; i < parts.size(); i++) {
            try { data[i] = Bukkit.createBlockData(parts.get(i).block()); }
            catch (IllegalArgumentException e) { throw new IllegalArgumentException("Unknown block: " + parts.get(i).block()); }
            total += parts.get(i).weight();
            cum[i] = total;
        }
        if (data.length == 1) { BlockData only = data[0]; return (x, y, z, c) -> only; }
        double sum = total;
        return (x, y, z, c) -> {
            double r = ThreadLocalRandom.current().nextDouble(sum);
            for (int i = 0; i < cum.length; i++) if (r < cum[i]) return data[i];
            return data[data.length - 1];
        };
    }

    // ---------------- jobs ----------------

    /** Sets every block of a shape from a source (null = leave alone), recording undo. */
    public static final class ShapeJob extends Job {
        private final World w; private final Shapes.Shape s; private final Source src; public final Undo undo;
        private final int dx, dy, dz; private final long total; private long i;
        public ShapeJob(String what, CommandSender owner, World w, Shapes.Shape s, Source src) {
            super(what, owner);
            this.w = w; this.s = s; this.src = src; this.undo = new Undo(w);
            dx = s.maxX() - s.minX() + 1; dy = s.maxY() - s.minY() + 1; dz = s.maxZ() - s.minZ() + 1;
            total = (long) dx * dy * dz;
        }
        @Override public double progress() { return total == 0 ? 1 : (double) i / total; }
        @Override boolean step(long deadline) {
            int minH = w.getMinHeight(), maxH = dev.arena.homebase.core.Platform.maxY(w);
            int n = 0;
            while (i < total) {
                if (System.nanoTime() > deadline) return false;
                long k = i++;
                int x = s.minX() + (int) (k % dx), z = s.minZ() + (int) ((k / dx) % dz), y = s.minY() + (int) (k / ((long) dx * dz));
                if (y < minH || y >= maxH || !s.contains(x, y, z)) continue;
                Block b = w.getBlockAt(x, y, z);
                BlockData d = src.at(x, y, z, b);
                if (d == null) continue;
                BlockData old = b.getBlockData();
                if (old.equals(d)) continue;
                undo.add(x, y, z, old);
                b.setBlockData(d, false);
                changed++;
            }
            return true;
        }
    }

    /** Pastes a clipboard at an origin (min corner), recording undo. */
    public static final class PasteJob extends Job {
        private final World w; private final Clipboard c; private final int ox, oy, oz; public final Undo undo; private int i;
        public PasteJob(String what, CommandSender owner, World w, Clipboard c, int ox, int oy, int oz) {
            super(what, owner); this.w = w; this.c = c; this.ox = ox; this.oy = oy; this.oz = oz; this.undo = new Undo(w);
        }
        @Override public double progress() { return c.pos.length == 0 ? 1 : (double) i / c.pos.length; }
        @Override boolean step(long deadline) {
            int minH = w.getMinHeight(), maxH = dev.arena.homebase.core.Platform.maxY(w);
            int n = 0;
            while (i < c.pos.length) {
                if (System.nanoTime() > deadline) return false;
                int k = i++;
                BlockData d = c.palette[c.pal[k]];
                if (d == null) continue;
                int p = c.pos[k];
                int x = ox + p % c.sx, z = oz + (p / c.sx) % c.sz, y = oy + p / (c.sx * c.sz);
                if (y < minH || y >= maxH) continue;
                Block b = w.getBlockAt(x, y, z);
                BlockData old = b.getBlockData();
                if (old.equals(d)) continue;
                undo.add(x, y, z, old);
                b.setBlockData(d, false);
                changed++;
            }
            return true;
        }
    }

    /** Restores an undo buffer (newest change first). */
    public static final class UndoJob extends Job {
        private final Undo u; private int i;
        public UndoJob(CommandSender owner, Undo u) { super("Undo", owner); this.u = u; i = u.size - 1; }
        @Override boolean step(long deadline) {
            int n = 0;
            while (i >= 0) {
                if (System.nanoTime() > deadline) return false;
                u.world.getBlockAt(u.xs[i], u.ys[i], u.zs[i]).setBlockData(u.old[i], false);
                i--; changed++;
            }
            return true;
        }
    }

    /** Copies a region (including air) into a clipboard, time-sliced. */
    public static final class CopyJob extends Job {
        private final World w; private final Shapes.Cuboid r; private final int offX, offY, offZ;
        private final Map<BlockData, Integer> index = new HashMap<>();
        private final int[] pos, pal; private int i; public Clipboard result;
        private final int sx, sy, sz;
        public CopyJob(CommandSender owner, World w, Shapes.Cuboid r, Location origin) {
            super("Copy", owner);
            this.w = w; this.r = r;
            sx = r.maxX() - r.minX() + 1; sy = r.maxY() - r.minY() + 1; sz = r.maxZ() - r.minZ() + 1;
            offX = r.minX() - origin.getBlockX(); offY = r.minY() - origin.getBlockY(); offZ = r.minZ() - origin.getBlockZ();
            pos = new int[sx * sy * sz]; pal = new int[pos.length];
        }
        @Override boolean step(long deadline) {
            int n = 0;
            while (i < pos.length) {
                if (System.nanoTime() > deadline) return false;
                int k = i++;
                int x = r.minX() + k % sx, z = r.minZ() + (k / sx) % sz, y = r.minY() + k / (sx * sz);
                BlockData d = w.getBlockAt(x, y, z).getBlockData();
                pos[k] = k;
                pal[k] = index.computeIfAbsent(d, key -> index.size());
            }
            BlockData[] palette = new BlockData[index.size()];
            index.forEach((d, idx) -> palette[idx] = d);
            result = new Clipboard(sx, sy, sz, offX, offY, offZ, palette, pos, pal, "copy");
            changed = pos.length;
            return true;
        }
    }
}
