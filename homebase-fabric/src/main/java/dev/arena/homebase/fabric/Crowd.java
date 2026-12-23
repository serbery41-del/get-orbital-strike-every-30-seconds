package dev.arena.homebase.fabric;

import dev.arena.homebase.bots.Names;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/**
 * Ultra-lightweight frozen crowd of up to 10,000 Mannequin bots on Fabric 1.21.11.
 *
 * <p>Uses the same zero-lag strategy as Paper CrowdService:
 * <ul>
 *   <li>Completely separate from {@link Bots} combat AI and tick loop.</li>
 *   <li>No gravity, no physics, invulnerable, silent.</li>
 *   <li>Spatial chunk buckets: only inspects cells near real online players.</li>
 *   <li>Hard 1.5 ms/tick budget + 3-degree angle hysteresis.</li>
 *   <li>4,800-slot timing wheel for staggered 4-minute wanders (~2 bots/tick at 10k).</li>
 *   <li>Cached EquipmentSlot ItemStack templates per archetype/rank.</li>
 * </ul>
 */
final class Crowd {
    static final String TAG = "homebase_crowd";
    static final int MAX_CROWD = 10_000;
    static final int WANDER_INTERVAL = 4_800; // 4 minutes at 20 TPS
    private static final int LOOK_RANGE = 48;
    private static final int LOOK_RANGE_SQ = LOOK_RANGE * LOOK_RANGE;
    private static final int LOOK_CELL_RADIUS = (LOOK_RANGE + 15) >> 4;
    private static final int WANDER_VIEW_SQ = 80 * 80;
    private static final float MIN_ANGLE_DEG = 3.0f;
    private static final long BUDGET_NANOS = 1_500_000L;
    private static final long SPAWN_BUDGET_NANOS = 2_000_000L;
    private static final int SPAWN_BATCH_MAX = 64;
    private static final EquipmentSlot[] EQUIP_SLOTS = {
        EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS,
        EquipmentSlot.FEET, EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND
    };
    private static final String[] RANDOM_POOL = {"STACKED", "ARCHER", "MACE", "SPEAR", "NULL", "CLOWN"};

    private static final class Slot {
        final LivingEntity body;
        final ResourceKey<Level> dim;
        final double homeX, homeY, homeZ;
        final int phase;
        int cx, cz;
        double x, y, z;
        float lastYaw = Float.NaN, lastPitch = Float.NaN;
        boolean walking;
        double toX, toY, toZ;
        int walkTicksLeft;

        Slot(LivingEntity body, ResourceKey<Level> dim, double x, double y, double z, int phase) {
            this.body = body; this.dim = dim;
            this.homeX = x; this.homeY = y; this.homeZ = z;
            this.x = x; this.y = y; this.z = z;
            this.cx = ((int) Math.floor(x)) >> 4;
            this.cz = ((int) Math.floor(z)) >> 4;
            this.phase = phase;
        }
    }

    private static final class ActiveJob {
        final ServerLevel level;
        final double cx, cy, cz, radius;
        final String arch;
        final boolean randomArch;
        final int total;
        int spawned;
        final Map<String, ItemStack[]> kitCache = new HashMap<>();

        ActiveJob(ServerLevel level, double cx, double cy, double cz, double radius, String arch, boolean randomArch, int total) {
            this.level = level; this.cx = cx; this.cy = cy; this.cz = cz;
            this.radius = radius; this.arch = arch; this.randomArch = randomArch; this.total = total;
        }
    }

    private final List<Slot> all = new ArrayList<>();
    private final Set<UUID> uuids = new HashSet<>();
    private final Map<ResourceKey<Level>, Map<Long, List<Slot>>> grid = new HashMap<>();
    @SuppressWarnings("unchecked")
    private final List<Slot>[] wheel = new List[WANDER_INTERVAL];
    private final List<Slot> moving = new ArrayList<>();
    private final Deque<ActiveJob> jobs = new ArrayDeque<>();
    private final List<double[]> playerScratch = new ArrayList<>();
    private final List<Long> activeKeys = new ArrayList<>();
    private final Set<Long> seenKeys = new HashSet<>();

    private int tick;
    private int cellCursor;
    private boolean wanderEnabled = true;
    private double lastTickMs, totalTickMs;
    private long statTicks;
    private int lastLooked;
    private int spawnSeq;

    Crowd() {}

    private List<Slot> wheelBucket(int phase) {
        List<Slot> b = wheel[phase];
        if (b == null) { b = new ArrayList<>(2); wheel[phase] = b; }
        return b;
    }

    int count() { return all.size(); }
    int pending() {
        int s = 0;
        for (ActiveJob j : jobs) s += Math.max(0, j.total - j.spawned);
        return s;
    }
    int cells() {
        int s = 0;
        for (var m : grid.values()) s += m.size();
        return s;
    }
    boolean isCrowd(Entity e) { return e != null && uuids.contains(e.getUUID()); }
    boolean wanderEnabled() { return wanderEnabled; }
    void setWanderEnabled(boolean on) {
        this.wanderEnabled = on;
        if (!on) {
            for (Slot sl : moving) sl.walking = false;
            moving.clear();
        }
    }
    double lastTickMs() { return lastTickMs; }
    double averageTickMs() { return statTicks == 0 ? 0 : totalTickMs / statTicks; }
    void resetStats() { statTicks = 0; totalTickMs = 0; }

    String statsLine() {
        return String.format(Locale.ROOT,
            "Crowd: %d/%d frozen (+%d queued) · %d chunk cells · %d wandering · gaze avg %.3f ms/tick (last %.3f ms, %d checked) · 4m wander=%s",
            count(), MAX_CROWD, pending(), cells(), moving.size(), averageTickMs(), lastTickMs, lastLooked,
            wanderEnabled ? "on" : "off");
    }

    int clear() {
        jobs.clear();
        int n = all.size();
        for (Slot s : all) {
            if (!s.body.isRemoved()) s.body.discard();
        }
        all.clear();
        uuids.clear();
        grid.clear();
        moving.clear();
        Arrays.fill(wheel, null);
        lastLooked = 0;
        return n;
    }

    int summon(ServerLevel level, double x, double y, double z, int want, String archOrRandom, boolean wander, double radius) {
        int room = MAX_CROWD - count() - pending();
        if (room <= 0 || want <= 0) return 0;
        int n = Math.min(want, room);
        boolean randomArch = archOrRandom == null || archOrRandom.isBlank() || archOrRandom.equalsIgnoreCase("random");
        String arch = randomArch ? "STACKED" : archOrRandom.toUpperCase(Locale.ROOT);
        this.wanderEnabled = wander;
        double r = radius > 0 ? Math.max(2.0, Math.min(256.0, radius)) : Math.max(6.0, Math.sqrt(n) * 1.45);
        jobs.add(new ActiveJob(level, x, y, z, r, arch, randomArch, n));
        return n;
    }

    void tick(MinecraftServer server) {
        long start = System.nanoTime();
        tick++;
        processSpawnQueue(start);
        int looked = 0;

        if (!all.isEmpty()) {
            if (wanderEnabled) {
                List<Slot> due = wheel[tick % WANDER_INTERVAL];
                if (due != null && !due.isEmpty()) {
                    for (int i = due.size() - 1; i >= 0; i--) {
                        Slot sl = due.get(i);
                        if (sl.body.isRemoved()) { removeSlot(sl, due, i); continue; }
                        if (!sl.walking && anyPlayerWithin(server, sl.dim, sl.x, sl.z, WANDER_VIEW_SQ)) {
                            beginWander(server, sl);
                        }
                    }
                }
            }
            if (!moving.isEmpty()) stepWanderers(server);
            looked = updateGaze(server, start);
        }

        lastLooked = looked;
        lastTickMs = (System.nanoTime() - start) / 1e6;
        totalTickMs += lastTickMs;
        statTicks++;
    }

    private void processSpawnQueue(long start) {
        if (jobs.isEmpty()) return;
        if (all.size() >= MAX_CROWD) { jobs.clear(); return; }
        long deadline = start + SPAWN_BUDGET_NANOS;
        int spawnedNow = 0;
        while (!jobs.isEmpty() && spawnedNow < SPAWN_BATCH_MAX && all.size() < MAX_CROWD && System.nanoTime() < deadline) {
            ActiveJob job = jobs.peek();
            if (job.spawned >= job.total) { jobs.poll(); continue; }
            int idx = job.spawned++;
            double frac = (idx + 0.5) / Math.max(1, job.total);
            double r = Math.sqrt(frac) * job.radius;
            double ang = idx * 2.399963229728653;
            double tx = job.cx + Math.cos(ang) * r;
            double tz = job.cz + Math.sin(ang) * r;
            int chunkX = ((int) Math.floor(tx)) >> 4;
            int chunkZ = ((int) Math.floor(tz)) >> 4;
            if (!job.level.hasChunk(chunkX, chunkZ)) continue;
            double ty = Bots.standY(job.level, tx, job.cy, tz);
            String arch = job.randomArch ? RANDOM_POOL[ThreadLocalRandom.current().nextInt(RANDOM_POOL.length)] : job.arch;
            spawnFrozen(job.level, tx, ty, tz, arch, job);
            spawnedNow++;
        }
    }

    private void spawnFrozen(ServerLevel level, double x, double y, double z, String arch, ActiveJob job) {
        Entity raw = EntityType.MANNEQUIN.create(level, EntitySpawnReason.COMMAND);
        if (!(raw instanceof LivingEntity body)) return;
        int id = spawnSeq++;
        String name = switch (arch) {
            case "NULL" -> Names.nullName();
            case "CLOWN" -> Names.clownSoldier(id);
            default -> Names.normalName(id);
        };
        Names.NullRank rank = arch.equals("NULL") ? Names.nullRank(name) : Names.NullRank.SOLDIER;
        String cacheKey = arch.equals("NULL") ? "NULL:" + rank.name() : arch;

        body.snapTo(x, y, z, 0, 0);
        body.addTag(TAG);
        body.setNoGravity(true);
        body.setInvulnerable(true);
        body.setSilent(true);
        body.noPhysics = true;
        body.setCustomName(Component.literal(name));
        body.setCustomNameVisible(true);

        ItemStack[] cached = job.kitCache.get(cacheKey);
        if (cached != null) {
            for (int i = 0; i < EQUIP_SLOTS.length; i++) body.setItemSlot(EQUIP_SLOTS[i], cached[i]);
        } else {
            Bots.equip(level, body, arch, false);
            if (arch.equals("NULL")) Bots.nullKit(level, body, rank);
            ItemStack[] snap = new ItemStack[EQUIP_SLOTS.length];
            for (int i = 0; i < EQUIP_SLOTS.length; i++) snap[i] = body.getItemBySlot(EQUIP_SLOTS[i]).copy();
            job.kitCache.put(cacheKey, snap);
        }

        if (!level.addFreshEntity(body)) return;
        int phase = ThreadLocalRandom.current().nextInt(WANDER_INTERVAL);
        Slot sl = new Slot(body, level.dimension(), x, y, z, phase);
        all.add(sl);
        uuids.add(body.getUUID());
        wheelBucket(phase).add(sl);
        addToGrid(sl);
    }

    private void addToGrid(Slot sl) {
        grid.computeIfAbsent(sl.dim, k -> new HashMap<>())
            .computeIfAbsent(chunkKey(sl.cx, sl.cz), k -> new ArrayList<>(4))
            .add(sl);
    }

    private void moveGridCell(Slot sl, int newCx, int newCz) {
        if (sl.cx == newCx && sl.cz == newCz) return;
        var wMap = grid.get(sl.dim);
        if (wMap != null) {
            long ok = chunkKey(sl.cx, sl.cz);
            var list = wMap.get(ok);
            if (list != null) {
                list.remove(sl);
                if (list.isEmpty()) wMap.remove(ok);
            }
        }
        sl.cx = newCx; sl.cz = newCz;
        addToGrid(sl);
    }

    private void removeSlot(Slot sl, List<Slot> wheelBucket, int wheelIndex) {
        wheelBucket.remove(wheelIndex);
        all.remove(sl);
        uuids.remove(sl.body.getUUID());
        moving.remove(sl);
        var wMap = grid.get(sl.dim);
        if (wMap != null) {
            long k = chunkKey(sl.cx, sl.cz);
            var list = wMap.get(k);
            if (list != null) {
                list.remove(sl);
                if (list.isEmpty()) wMap.remove(k);
            }
        }
    }

    private static boolean anyPlayerWithin(MinecraftServer server, ResourceKey<Level> dim, double x, double z, double distSq) {
        ServerLevel level = server.getLevel(dim);
        if (level == null) return false;
        for (ServerPlayer p : level.players()) {
            double dx = p.getX() - x, dz = p.getZ() - z;
            if (dx * dx + dz * dz <= distSq) return true;
        }
        return false;
    }

    private void beginWander(MinecraftServer server, Slot sl) {
        ServerLevel level = server.getLevel(sl.dim);
        if (level == null) return;
        ThreadLocalRandom r = ThreadLocalRandom.current();
        double ang = r.nextDouble() * Math.PI * 2.0;
        double dist = 2.0 + r.nextDouble() * 3.0;
        double tx = sl.homeX + Math.cos(ang) * dist;
        double tz = sl.homeZ + Math.sin(ang) * dist;
        if (!level.hasChunk(((int) Math.floor(tx)) >> 4, ((int) Math.floor(tz)) >> 4)) return;
        double ty = Bots.standY(level, tx, sl.homeY, tz);
        if (Math.abs(ty - sl.homeY) > 3.0) return;
        sl.toX = tx; sl.toY = ty; sl.toZ = tz;
        sl.walkTicksLeft = 24 + r.nextInt(20);
        sl.walking = true;
        moving.add(sl);
    }

    private void stepWanderers(MinecraftServer server) {
        for (int i = moving.size() - 1; i >= 0; i--) {
            Slot sl = moving.get(i);
            if (sl.body.isRemoved()) {
                sl.walking = false;
                moving.remove(i);
                continue;
            }
            double dx = sl.toX - sl.x, dy = sl.toY - sl.y, dz = sl.toZ - sl.z;
            double dSq = dx * dx + dz * dz;
            if (sl.walkTicksLeft <= 0 || dSq < 0.04) {
                sl.walking = false;
                moving.remove(i);
                continue;
            }
            double len = Math.sqrt(dSq);
            double step = Math.min(0.11, len);
            sl.x += dx * (step / len);
            sl.y += dy * Math.min(0.25, 1.0 / Math.max(1, sl.walkTicksLeft));
            sl.z += dz * (step / len);
            sl.walkTicksLeft--;
            float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
            sl.body.snapTo(sl.x, sl.y, sl.z, yaw, 0);
            sl.body.setYHeadRot(yaw);
            sl.body.setYBodyRot(yaw);
            sl.lastYaw = yaw;
            moveGridCell(sl, ((int) Math.floor(sl.x)) >> 4, ((int) Math.floor(sl.z)) >> 4);
        }
    }

    private int updateGaze(MinecraftServer server, long start) {
        long deadline = start + BUDGET_NANOS;
        int checked = 0;

        for (var entry : grid.entrySet()) {
            ServerLevel level = server.getLevel(entry.getKey());
            if (level == null) continue;
            List<ServerPlayer> players = level.players();
            if (players.isEmpty()) continue;

            playerScratch.clear();
            activeKeys.clear();
            seenKeys.clear();
            for (ServerPlayer p : players) {
                if (p.isSpectator()) continue;
                double ex = p.getX(), ey = p.getEyeY(), ez = p.getZ();
                playerScratch.add(new double[]{ex, ey, ez});
                int pcx = ((int) Math.floor(ex)) >> 4;
                int pcz = ((int) Math.floor(ez)) >> 4;
                for (int dx = -LOOK_CELL_RADIUS; dx <= LOOK_CELL_RADIUS; dx++) {
                    for (int dz = -LOOK_CELL_RADIUS; dz <= LOOK_CELL_RADIUS; dz++) {
                        long k = chunkKey(pcx + dx, pcz + dz);
                        if (entry.getValue().containsKey(k) && seenKeys.add(k)) activeKeys.add(k);
                    }
                }
            }
            if (playerScratch.isEmpty() || activeKeys.isEmpty()) continue;

            int numCells = activeKeys.size();
            Map<Long, List<Slot>> wMap = entry.getValue();
            for (int done = 0; done < numCells; done++) {
                if (System.nanoTime() >= deadline) return checked;
                if (cellCursor >= numCells) cellCursor = 0;
                long k = activeKeys.get(cellCursor++);
                List<Slot> cell = wMap.get(k);
                if (cell == null || cell.isEmpty()) continue;
                for (int i = cell.size() - 1; i >= 0; i--) {
                    Slot sl = cell.get(i);
                    if (sl.body.isRemoved()) {
                        cell.remove(i);
                        all.remove(sl);
                        uuids.remove(sl.body.getUUID());
                        List<Slot> wb = wheel[sl.phase];
                        if (wb != null) wb.remove(sl);
                        moving.remove(sl);
                        continue;
                    }
                    if (sl.walking) continue;
                    double bestD = LOOK_RANGE_SQ;
                    double tx = 0, ty = 0, tz = 0;
                    boolean found = false;
                    double by = sl.y + 1.62;
                    for (int pi = 0, pn = playerScratch.size(); pi < pn; pi++) {
                        double[] pe = playerScratch.get(pi);
                        double dx = pe[0] - sl.x, dy = pe[1] - by, dz = pe[2] - sl.z;
                        double d = dx * dx + dy * dy + dz * dz;
                        if (d < bestD) { bestD = d; tx = pe[0]; ty = pe[1]; tz = pe[2]; found = true; }
                    }
                    if (!found) continue;
                    checked++;
                    double dx = tx - sl.x, dy = ty - by, dz = tz - sl.z;
                    double horiz = Math.sqrt(dx * dx + dz * dz);
                    float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
                    float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.max(0.01, horiz)));
                    if (!Float.isNaN(sl.lastYaw)
                        && Math.abs(wrapDeg(yaw - sl.lastYaw)) < MIN_ANGLE_DEG
                        && Math.abs(pitch - sl.lastPitch) < MIN_ANGLE_DEG) {
                        continue;
                    }
                    sl.body.setYRot(yaw);
                    sl.body.setXRot(pitch);
                    sl.body.setYHeadRot(yaw);
                    sl.body.setYBodyRot(yaw);
                    sl.lastYaw = yaw;
                    sl.lastPitch = pitch;
                    if ((checked & 31) == 0 && System.nanoTime() >= deadline) return checked;
                }
                if (cell.isEmpty()) wMap.remove(k);
            }
        }
        return checked;
    }

    private static float wrapDeg(float d) {
        d %= 360f;
        if (d > 180f) d -= 360f;
        if (d < -180f) d += 360f;
        return d;
    }

    private static long chunkKey(int cx, int cz) {
        return ((long) cx << 32) ^ (cz & 0xffffffffL);
    }
}
