package dev.arena.homebase.fabric;

import dev.arena.homebase.bots.Names;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * Ultra-lightweight frozen crowd of up to 10,000 Mannequin bots on Fabric 1.21.11.
 *
 * <p>Uses O(1) swap-and-pop removal across all indices, zero-allocation gaze scratch arrays,
 * adaptive 2-tick gaze cadence above 2,000 bots, 4,800-slot wander wheel, O(affected cells)
 * {@link #blast} kills, and rate-limited death messages (first 5 + summary on mass blasts).
 */
final class Crowd {
    static final String TAG = "homebase_crowd";
    static final int MAX_CROWD = 10_000;
    static final int WANDER_INTERVAL = 4_800; // 4 minutes at 20 TPS
    private static final int DEATH_MSG_INDIVIDUAL_CAP = 5;
    private static final int DEATH_MSG_BATCH_THRESHOLD = 8;
    private static final int LOOK_RANGE = 48;
    private static final int LOOK_RANGE_SQ = LOOK_RANGE * LOOK_RANGE;
    private static final int LOOK_CELL_RADIUS = (LOOK_RANGE + 15) >> 4;
    private static final int WANDER_VIEW_SQ = 80 * 80;
    private static final float MIN_ANGLE_DEG = 3.0f;
    private static final float MIN_ANGLE_LARGE_DEG = 4.5f;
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
        final UUID id;
        final String name;
        final ResourceKey<Level> dim;
        final double homeX, homeY, homeZ;
        final int phase;
        int cx, cz;
        int allIdx = -1, cellIdx = -1, wheelIdx = -1, moveIdx = -1;
        double x, y, z;
        float lastYaw = Float.NaN, lastPitch = Float.NaN;
        boolean dead;
        double toX, toY, toZ;
        int walkTicksLeft;

        Slot(LivingEntity body, String name, ResourceKey<Level> dim, double x, double y, double z, int phase) {
            this.body = body;
            this.id = body.getUUID();
            this.name = name;
            this.dim = dim;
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
    private final Map<UUID, Slot> byId = new HashMap<>();
    private final Map<ResourceKey<Level>, Map<Long, List<Slot>>> grid = new HashMap<>();
    @SuppressWarnings("unchecked")
    private final List<Slot>[] wheel = new List[WANDER_INTERVAL];
    private final List<Slot> moving = new ArrayList<>();
    private final Deque<ActiveJob> jobs = new ArrayDeque<>();
    private final List<Long> activeKeys = new ArrayList<>();
    private final Set<Long> seenKeys = new HashSet<>();
    private double[] px = new double[16], py = new double[16], pz = new double[16];
    private int playerCount;

    private final List<String> pendingDeaths = new ArrayList<>();
    private int totalDeathsThisTick;
    private int totalKilled;
    private int emittedDeathLines;

    private int tick;
    private int cellCursor;
    private boolean wanderEnabled = true;
    private boolean blastsKill = true;
    private boolean deathMessages = true;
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
    int totalKilled() { return totalKilled; }
    int emittedDeathLines() { return emittedDeathLines; }
    boolean isCrowd(Entity e) { return e != null && byId.containsKey(e.getUUID()); }
    boolean wanderEnabled() { return wanderEnabled; }
    void setWanderEnabled(boolean on) {
        this.wanderEnabled = on;
        if (!on) {
            for (int i = moving.size() - 1; i >= 0; i--) moving.get(i).moveIdx = -1;
            moving.clear();
        }
    }
    boolean blastsKill() { return blastsKill; }
    void setBlastsKill(boolean on) {
        this.blastsKill = on;
        for (int i = 0, n = all.size(); i < n; i++) {
            Slot sl = all.get(i);
            if (!sl.dead && !sl.body.isRemoved()) sl.body.setInvulnerable(!on);
        }
    }
    boolean deathMessages() { return deathMessages; }
    void setDeathMessages(boolean on) { this.deathMessages = on; }
    double lastTickMs() { return lastTickMs; }
    double averageTickMs() { return statTicks == 0 ? 0 : totalTickMs / statTicks; }
    void resetStats() { statTicks = 0; totalTickMs = 0; totalKilled = 0; emittedDeathLines = 0; }

    String statsLine() {
        return String.format(Locale.ROOT,
            "Crowd: %d/%d frozen (+%d queued) · %d cells · %d wandering · gaze avg %.3f ms/tick (last %.3f ms, %d checked) · wander=%s · blasts=%s · deaths=%s",
            count(), MAX_CROWD, pending(), cells(), moving.size(), averageTickMs(), lastTickMs, lastLooked,
            wanderEnabled ? "on" : "off", blastsKill ? "on" : "off", deathMessages ? "on" : "off");
    }

    int clear() {
        jobs.clear();
        pendingDeaths.clear();
        totalDeathsThisTick = 0;
        int n = all.size();
        for (int i = 0; i < n; i++) {
            Slot s = all.get(i);
            s.dead = true;
            if (!s.body.isRemoved()) s.body.discard();
        }
        all.clear();
        byId.clear();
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
        setWanderEnabled(wander);
        double r = radius > 0 ? Math.max(2.0, Math.min(256.0, radius)) : Math.max(6.0, Math.sqrt(n) * 1.45);
        jobs.add(new ActiveJob(level, x, y, z, r, arch, randomArch, n));
        return n;
    }

    // ---------------- Blast & Damage handling ----------------

    /** Intercepts damage to crowd bots so explosions/lethal hits remove them in O(1) without loot/sound lag. */
    boolean handleDamage(LivingEntity victim, DamageSource source, float amount) {
        Slot sl = byId.get(victim.getUUID());
        if (sl == null) return true; // not a crowd bot
        if (!blastsKill || sl.dead) return false;
        boolean explosion = source.is(DamageTypeTags.IS_EXPLOSION);
        if (explosion || amount >= victim.getHealth()) {
            Entity attacker = source.getEntity();
            String who = attacker != null ? attacker.getName().getString() : null;
            String msg = explosion
                ? (who != null ? sl.name + " was blown up by " + who : sl.name + " was blown up")
                : (who != null ? sl.name + " was slain by " + who : sl.name + " died");
            killSlot(sl, msg);
            return false;
        }
        return true;
    }

    /** Kills crowd bots inside a spherical blast radius in O(affected chunk cells). */
    int blast(ServerLevel level, Vec3 centre, double radius, String attacker) {
        if (!blastsKill || level == null || all.isEmpty() || radius <= 0) return 0;
        var wMap = grid.get(level.dimension());
        if (wMap == null || wMap.isEmpty()) return 0;
        double rSq = radius * radius;
        int cellR = (((int) Math.ceil(radius)) + 15) >> 4;
        int bcx = ((int) Math.floor(centre.x)) >> 4;
        int bcz = ((int) Math.floor(centre.z)) >> 4;
        int killed = 0;

        for (int dx = -cellR; dx <= cellR; dx++) {
            for (int dz = -cellR; dz <= cellR; dz++) {
                long k = chunkKey(bcx + dx, bcz + dz);
                List<Slot> cell = wMap.get(k);
                if (cell == null || cell.isEmpty()) continue;
                for (int i = cell.size() - 1; i >= 0; i--) {
                    Slot sl = cell.get(i);
                    double ox = sl.x - centre.x, oy = (sl.y + 0.9) - centre.y, oz = sl.z - centre.z;
                    if (ox * ox + oy * oy + oz * oz <= rSq) {
                        killSlot(sl, attacker == null || attacker.isBlank()
                            ? sl.name + " was blown up"
                            : sl.name + " was blown up by " + attacker);
                        killed++;
                    }
                }
            }
        }
        // Deaths are flushed once per tick in tick() so a 300-TNT nuke emits at most one crisp batch!
        return killed;
    }

    private void killSlot(Slot sl, String message) {
        if (sl.dead) return;
        sl.dead = true;
        removeSlot(sl);
        if (!sl.body.isRemoved()) sl.body.discard();
        totalKilled++;
        if (deathMessages && message != null) {
            totalDeathsThisTick++;
            if (pendingDeaths.size() < DEATH_MSG_BATCH_THRESHOLD) pendingDeaths.add(message);
        }
    }

    void flushDeaths(MinecraftServer server) {
        if (totalDeathsThisTick <= 0) return;
        int count = totalDeathsThisTick;
        List<String> lines;
        if (count <= DEATH_MSG_BATCH_THRESHOLD) {
            lines = new ArrayList<>(pendingDeaths);
        } else {
            int shown = Math.min(DEATH_MSG_INDIVIDUAL_CAP, pendingDeaths.size());
            lines = new ArrayList<>(shown + 1);
            for (int i = 0; i < shown; i++) lines.add(pendingDeaths.get(i));
            int rest = count - shown;
            if (rest > 0) lines.add("...and " + rest + " more were obliterated!");
        }
        pendingDeaths.clear();
        totalDeathsThisTick = 0;
        for (String line : lines) {
            Component msg = Component.literal(line);
            for (ServerPlayer p : server.getPlayerList().getPlayers()) p.sendSystemMessage(msg);
            emittedDeathLines++;
        }
    }

    // ---------------- Tick loop ----------------

    void tick(MinecraftServer server) {
        long start = System.nanoTime();
        tick++;
        flushDeaths(server);
        processSpawnQueue(start);
        long steadyStart = System.nanoTime();
        int looked = 0;

        if (!all.isEmpty()) {
            if (wanderEnabled) {
                List<Slot> due = wheel[tick % WANDER_INTERVAL];
                if (due != null && !due.isEmpty()) {
                    for (int i = due.size() - 1; i >= 0; i--) {
                        Slot sl = due.get(i);
                        if (sl.dead || sl.body.isRemoved()) { sl.dead = true; removeSlot(sl); continue; }
                        if (sl.moveIdx < 0 && anyPlayerWithin(server, sl.dim, sl.x, sl.z, WANDER_VIEW_SQ)) {
                            beginWander(server, sl);
                        }
                    }
                }
            }
            if (!moving.isEmpty()) stepWanderers();
            int n = all.size();
            boolean halfRate = n > 2_000;
            if (!halfRate || (tick & 1) == 0) {
                looked = updateGaze(server, steadyStart, n > 1_000 ? MIN_ANGLE_LARGE_DEG : MIN_ANGLE_DEG);
            }
        }

        lastLooked = looked;
        lastTickMs = (System.nanoTime() - steadyStart) / 1e6;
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
            if (!job.level.hasChunk(((int) Math.floor(tx)) >> 4, ((int) Math.floor(tz)) >> 4)) continue;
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
        body.setInvulnerable(!blastsKill);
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
        Slot sl = new Slot(body, name, level.dimension(), x, y, z, phase);
        sl.allIdx = all.size();
        all.add(sl);
        byId.put(sl.id, sl);
        List<Slot> wb = wheelBucket(phase);
        sl.wheelIdx = wb.size();
        wb.add(sl);
        addToGrid(sl);
    }

    // ---------------- O(1) swap-and-pop collections ----------------

    private void addToGrid(Slot sl) {
        List<Slot> cell = grid.computeIfAbsent(sl.dim, k -> new HashMap<>())
            .computeIfAbsent(chunkKey(sl.cx, sl.cz), k -> new ArrayList<>(4));
        sl.cellIdx = cell.size();
        cell.add(sl);
    }

    private void removeFromGrid(Slot sl) {
        if (sl.cellIdx < 0) return;
        var wMap = grid.get(sl.dim);
        if (wMap != null) {
            long k = chunkKey(sl.cx, sl.cz);
            var cell = wMap.get(k);
            if (cell != null) {
                int last = cell.size() - 1;
                if (sl.cellIdx <= last) {
                    Slot tail = cell.remove(last);
                    if (sl.cellIdx < last) {
                        cell.set(sl.cellIdx, tail);
                        tail.cellIdx = sl.cellIdx;
                    }
                }
                if (cell.isEmpty()) wMap.remove(k);
            }
        }
        sl.cellIdx = -1;
    }

    private void moveGridCell(Slot sl, int newCx, int newCz) {
        if (sl.cx == newCx && sl.cz == newCz) return;
        removeFromGrid(sl);
        sl.cx = newCx; sl.cz = newCz;
        addToGrid(sl);
    }

    private void removeFromMoving(Slot sl) {
        int idx = sl.moveIdx;
        if (idx < 0) return;
        int last = moving.size() - 1;
        Slot tail = moving.remove(last);
        if (idx < last) {
            moving.set(idx, tail);
            tail.moveIdx = idx;
        }
        sl.moveIdx = -1;
    }

    private void removeSlot(Slot sl) {
        byId.remove(sl.id);
        removeFromGrid(sl);
        removeFromMoving(sl);
        if (sl.wheelIdx >= 0) {
            List<Slot> wb = wheel[sl.phase];
            if (wb != null) {
                int last = wb.size() - 1;
                if (sl.wheelIdx <= last) {
                    Slot tail = wb.remove(last);
                    if (sl.wheelIdx < last) {
                        wb.set(sl.wheelIdx, tail);
                        tail.wheelIdx = sl.wheelIdx;
                    }
                }
            }
            sl.wheelIdx = -1;
        }
        if (sl.allIdx >= 0) {
            int last = all.size() - 1;
            if (sl.allIdx <= last) {
                Slot tail = all.remove(last);
                if (sl.allIdx < last) {
                    all.set(sl.allIdx, tail);
                    tail.allIdx = sl.allIdx;
                }
            }
            sl.allIdx = -1;
        }
    }

    // ---------------- Wander & Zero-alloc Gaze ----------------

    private static boolean anyPlayerWithin(MinecraftServer server, ResourceKey<Level> dim, double x, double z, double distSq) {
        ServerLevel level = server.getLevel(dim);
        if (level == null) return false;
        List<ServerPlayer> players = level.players();
        for (int i = 0, n = players.size(); i < n; i++) {
            ServerPlayer p = players.get(i);
            if (!p.isAlive()) continue;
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
        sl.moveIdx = moving.size();
        moving.add(sl);
    }

    private void stepWanderers() {
        for (int i = moving.size() - 1; i >= 0; i--) {
            Slot sl = moving.get(i);
            if (sl.dead || sl.body.isRemoved()) { sl.dead = true; removeSlot(sl); continue; }
            double dx = sl.toX - sl.x, dy = sl.toY - sl.y, dz = sl.toZ - sl.z;
            double dSq = dx * dx + dz * dz;
            if (sl.walkTicksLeft <= 0 || dSq < 0.04) {
                removeFromMoving(sl);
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

    private void ensurePlayerScratch(int need) {
        if (px.length >= need) return;
        int cap = Math.max(need, px.length << 1);
        px = Arrays.copyOf(px, cap);
        py = Arrays.copyOf(py, cap);
        pz = Arrays.copyOf(pz, cap);
    }

    private int updateGaze(MinecraftServer server, long start, float minAngle) {
        long deadline = start + BUDGET_NANOS;
        int checked = 0;

        for (var entry : grid.entrySet()) {
            ServerLevel level = server.getLevel(entry.getKey());
            if (level == null) continue;
            List<ServerPlayer> players = level.players();
            if (players.isEmpty()) continue;

            ensurePlayerScratch(players.size());
            playerCount = 0;
            activeKeys.clear();
            seenKeys.clear();
            Map<Long, List<Slot>> wMap = entry.getValue();
            for (int pi = 0, pn = players.size(); pi < pn; pi++) {
                ServerPlayer p = players.get(pi);
                if (!p.isAlive() || p.isSpectator()) continue;
                double ex = p.getX(), ey = p.getEyeY(), ez = p.getZ();
                int slot = playerCount++;
                px[slot] = ex; py[slot] = ey; pz[slot] = ez;
                int pcx = ((int) Math.floor(ex)) >> 4;
                int pcz = ((int) Math.floor(ez)) >> 4;
                for (int dx = -LOOK_CELL_RADIUS; dx <= LOOK_CELL_RADIUS; dx++) {
                    for (int dz = -LOOK_CELL_RADIUS; dz <= LOOK_CELL_RADIUS; dz++) {
                        long k = chunkKey(pcx + dx, pcz + dz);
                        if (wMap.containsKey(k) && seenKeys.add(k)) activeKeys.add(k);
                    }
                }
            }
            if (playerCount == 0 || activeKeys.isEmpty()) continue;

            int numCells = activeKeys.size();
            for (int done = 0; done < numCells; done++) {
                if (System.nanoTime() >= deadline) return checked;
                if (cellCursor >= numCells) cellCursor = 0;
                long k = activeKeys.get(cellCursor++);
                List<Slot> cell = wMap.get(k);
                if (cell == null || cell.isEmpty()) continue;
                for (int i = cell.size() - 1; i >= 0; i--) {
                    Slot sl = cell.get(i);
                    if (sl.dead || sl.body.isRemoved()) { sl.dead = true; removeSlot(sl); continue; }
                    if (sl.moveIdx >= 0) continue;
                    double bestD = LOOK_RANGE_SQ;
                    double tx = 0, ty = 0, tz = 0;
                    boolean found = false;
                    double by = sl.y + 1.62;
                    for (int pi = 0; pi < playerCount; pi++) {
                        double dx = px[pi] - sl.x, dy = py[pi] - by, dz = pz[pi] - sl.z;
                        double d = dx * dx + dy * dy + dz * dz;
                        if (d < bestD) { bestD = d; tx = px[pi]; ty = py[pi]; tz = pz[pi]; found = true; }
                    }
                    if (!found) continue;
                    checked++;
                    double dx = tx - sl.x, dy = ty - by, dz = tz - sl.z;
                    double horiz = Math.sqrt(dx * dx + dz * dz);
                    float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
                    float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.max(0.01, horiz)));
                    if (!Float.isNaN(sl.lastYaw)
                        && Math.abs(wrapDeg(yaw - sl.lastYaw)) < minAngle
                        && Math.abs(pitch - sl.lastPitch) < minAngle) {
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
