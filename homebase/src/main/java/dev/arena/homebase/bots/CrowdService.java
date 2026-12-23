package dev.arena.homebase.bots;

import dev.arena.homebase.HomebasePlugin;
import dev.arena.homebase.core.Platform;
import dev.arena.homebase.core.Ui;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
import io.papermc.paper.entity.LookAnchor;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.*;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

/**
 * Ultra-lightweight frozen crowd of up to 10,000 Mannequin bots.
 *
 * <p>Why it stays fast even at 10k bots:
 * <ul>
 *   <li>Completely separate from {@link BotService} combat AI, grids, and listeners.</li>
 *   <li>Every mannequin is frozen: no gravity, no collisions, no item pickup, invulnerable, silent, non-persistent, immovable.</li>
 *   <li>Spatial chunk grid: each tick only inspects cells within {@value #LOOK_RANGE} blocks of actual online players.</li>
 *   <li>Hard CPU budget ({@value #BUDGET_NANOS} ns/tick) with a round-robin cell cursor so gaze updates never spike MSPT.</li>
 *   <li>Angle hysteresis ({@value #MIN_ANGLE_DEG} deg) cuts outbound rotation packets by &gt;90%.</li>
 *   <li>4,800-slot timing wheel triggers staggered 4-minute wanders in O(N/4800) (~2 bots/tick at 10k).</li>
 *   <li>Outfit templates are cached once per archetype/rank instead of rebuilding ItemMeta 10,000 times.</li>
 * </ul>
 */
public final class CrowdService {
    public static final int MAX_CROWD = 10_000;
    public static final int WANDER_INTERVAL = 4_800; // 4 minutes at 20 TPS
    private static final int LOOK_RANGE = 48;
    private static final int LOOK_RANGE_SQ = LOOK_RANGE * LOOK_RANGE;
    private static final int LOOK_CELL_RADIUS = (LOOK_RANGE + 15) >> 4;
    private static final int WANDER_VIEW_SQ = 80 * 80;
    private static final float MIN_ANGLE_DEG = 3.0f;
    private static final long BUDGET_NANOS = 1_500_000L; // 1.5 ms/tick hard cap
    private static final long SPAWN_BUDGET_NANOS = 2_000_000L; // 2.0 ms/tick spawn cap
    private static final int SPAWN_BATCH_MAX = 64;
    private static final double MIN_MSPT_THROTTLE = 42.0;

    private static final Bot.Arch[] RANDOM_POOL = {
        Bot.Arch.STACKED, Bot.Arch.ARCHER, Bot.Arch.MACE, Bot.Arch.SPEAR, Bot.Arch.NULL, Bot.Arch.CLOWN
    };

    private static final class Slot {
        final Mannequin body;
        final UUID worldId;
        final double homeX, homeY, homeZ;
        final int phase;
        int cx, cz;
        double x, y, z;
        float lastYaw = Float.NaN, lastPitch = Float.NaN;
        // Wander state (only non-zero while inside moving list)
        boolean walking;
        double toX, toY, toZ;
        int walkTicksLeft;

        Slot(Mannequin body, UUID worldId, double x, double y, double z, int phase) {
            this.body = body;
            this.worldId = worldId;
            this.homeX = x; this.homeY = y; this.homeZ = z;
            this.x = x; this.y = y; this.z = z;
            this.cx = ((int) Math.floor(x)) >> 4;
            this.cz = ((int) Math.floor(z)) >> 4;
            this.phase = phase;
        }
    }

    private record PendingJob(
        UUID worldId, double centerX, double centerY, double centerZ,
        double radius, Bot.Arch arch, boolean randomArch, int total, boolean wander
    ) {}

    private static final class ActiveJob {
        final UUID worldId;
        final double cx, cy, cz, radius;
        final Bot.Arch arch;
        final boolean randomArch, wander;
        final int total;
        int spawned;
        int skippedUnloaded;
        final Map<String, ItemStack[]> kitCache = new HashMap<>();

        ActiveJob(PendingJob j) {
            this.worldId = j.worldId; this.cx = j.centerX; this.cy = j.centerY; this.cz = j.centerZ;
            this.radius = j.radius; this.arch = j.arch; this.randomArch = j.randomArch;
            this.total = j.total; this.wander = j.wander;
        }
    }

    private final HomebasePlugin hb;
    private final NamespacedKey key;
    private final List<Slot> all = new ArrayList<>();
    private final Map<UUID, Map<Long, List<Slot>>> grid = new HashMap<>();
    @SuppressWarnings("unchecked")
    private final List<Slot>[] wheel = new List[WANDER_INTERVAL];
    private final List<Slot> moving = new ArrayList<>();
    private final Deque<ActiveJob> jobs = new ArrayDeque<>();
    private final List<double[]> playerScratch = new ArrayList<>();
    private final Location locScratch = new Location(null, 0, 0, 0);
    private final List<Long> activeKeys = new ArrayList<>();
    private final Set<Long> seenKeys = new HashSet<>();

    private BukkitTask task;
    private int tick;
    private int cellCursor;
    private boolean wanderEnabled = true;
    private double lastTickMs, totalTickMs;
    private long statTicks;
    private int lastLooked;
    private int spawnSeq;

    public CrowdService(HomebasePlugin hb) {
        this.hb = hb;
        this.key = new NamespacedKey(hb, "crowd");
    }

    private List<Slot> wheelBucket(int phase) {
        List<Slot> b = wheel[phase];
        if (b == null) { b = new ArrayList<>(2); wheel[phase] = b; }
        return b;
    }

    public int count() { return all.size(); }
    public int pending() {
        int sum = 0;
        for (ActiveJob j : jobs) sum += Math.max(0, j.total - j.spawned);
        return sum;
    }
    public int cells() {
        int sum = 0;
        for (var m : grid.values()) sum += m.size();
        return sum;
    }
    public boolean wanderEnabled() { return wanderEnabled; }
    public void setWanderEnabled(boolean on) { this.wanderEnabled = on; }
    public double lastTickMs() { return lastTickMs; }
    public double averageTickMs() { return statTicks == 0 ? 0 : totalTickMs / statTicks; }
    public void resetStats() { statTicks = 0; totalTickMs = 0; }

    public void start() {
        if (task != null) return;
        task = Bukkit.getScheduler().runTaskTimer(hb, this::tick, 1L, 1L);
    }

    public void stop() {
        if (task != null) { task.cancel(); task = null; }
        clear();
    }

    public int clear() {
        jobs.clear();
        int n = all.size();
        for (Slot s : all) {
            if (s.body.isValid()) s.body.remove();
        }
        all.clear();
        grid.clear();
        moving.clear();
        Arrays.fill(wheel, null);
        lastLooked = 0;
        if (task != null) { task.cancel(); task = null; }
        return n;
    }

    /** Handles /bot crowd ... and /homebase crowd ... */
    public void command(CommandSender s, String[] a) {
        String first = a.length == 0 ? "help" : a[0].toLowerCase(Locale.ROOT);
        switch (first) {
            case "clear", "remove", "dismiss" -> {
                int n = clear();
                Ui.ok(s, "Removed " + n + " frozen crowd bot(s).");
            }
            case "stats", "info", "list" -> {
                Ui.info(s, String.format(Locale.ROOT,
                    "Crowd: %d/%d frozen (+%d queued) · %d chunk cells · %d wandering · gaze avg %.3f ms/tick (last %.3f ms, %d checked) · 4m wander=%s",
                    count(), MAX_CROWD, pending(), cells(), moving.size(), averageTickMs(), lastTickMs, lastLooked,
                    wanderEnabled ? "on" : "off"));
            }
            case "wander" -> {
                if (a.length < 2) {
                    wanderEnabled = !wanderEnabled;
                } else {
                    String v = a[1].toLowerCase(Locale.ROOT);
                    if (v.equals("on") || v.equals("true") || v.equals("yes")) wanderEnabled = true;
                    else if (v.equals("off") || v.equals("false") || v.equals("no")) wanderEnabled = false;
                    else throw new IllegalArgumentException("/bot crowd wander <on|off>");
                }
                if (!wanderEnabled) {
                    for (Slot sl : moving) sl.walking = false;
                    moving.clear();
                }
                Ui.ok(s, "Frozen crowd 4-minute wander is now " + (wanderEnabled ? "ON" : "OFF") + ".");
            }
            case "help" -> Ui.info(s,
                "/bot crowd <count> [stacked|archer|mace|spear|slayer|null|clown|random] [wander|still] [radius] · "
                    + "/bot crowd wander [on|off] · /bot crowd stats · /bot crowd clear");
            default -> {
                Player p = Ui.player(s);
                int want;
                try { want = Integer.parseInt(first); }
                catch (NumberFormatException e) {
                    throw new IllegalArgumentException("/bot crowd <1-" + MAX_CROWD + "> [arch|random] [wander|still] [radius]");
                }
                if (want < 1) throw new IllegalArgumentException("Count must be at least 1.");
                int room = MAX_CROWD - count() - pending();
                if (room <= 0) throw new IllegalStateException("Crowd limit reached (" + MAX_CROWD + "). Run /bot crowd clear first.");
                int count = Math.min(want, room);
                boolean randomArch = true;
                Bot.Arch arch = Bot.Arch.STACKED;
                boolean wander = true;
                double radius = Math.max(6.0, Math.sqrt(count) * 1.45);
                if (a.length > 1 && !a[1].equalsIgnoreCase("random")) {
                    arch = BotMods.arch(a[1]);
                    randomArch = false;
                }
                if (a.length > 2) {
                    String w = a[2].toLowerCase(Locale.ROOT);
                    if (w.equals("still") || w.equals("freeze") || w.equals("frozen") || w.equals("off")) wander = false;
                    else if (w.equals("wander") || w.equals("on")) wander = true;
                    else {
                        try { radius = Math.max(2.0, Math.min(256.0, Double.parseDouble(w))); }
                        catch (NumberFormatException ignored) { throw new IllegalArgumentException("Use 'wander', 'still', or a radius number."); }
                    }
                }
                if (a.length > 3) {
                    radius = Math.max(2.0, Math.min(256.0, Double.parseDouble(a[3])));
                }
                this.wanderEnabled = wander;
                Location c = p.getLocation();
                summon(c.getWorld(), c.getX(), c.getY(), c.getZ(), count, arch, randomArch, wander, radius);
                Ui.ok(s, String.format(Locale.ROOT,
                    "Queueing %d frozen crowd bot(s) (radius %.0f, %s, 4m wander=%s). They freeze with zero AI/physics/sound and only turn toward the nearest player within %d blocks. /bot crowd stats · /bot crowd clear",
                    count, radius, randomArch ? "mixed kits" : arch.name().toLowerCase(Locale.ROOT), wander ? "on" : "off", LOOK_RANGE));
            }
        }
    }

    /** Queues a chunked batch of frozen crowd mannequins around (x, y, z). */
    public void summon(World w, double x, double y, double z, int count, Bot.Arch arch, boolean randomArch, boolean wander, double radius) {
        if (w == null || count <= 0) return;
        int clamped = Math.min(count, Math.max(0, MAX_CROWD - count() - pending()));
        if (clamped <= 0) return;
        jobs.add(new ActiveJob(new PendingJob(w.getUID(), x, y, z, radius, arch, randomArch, clamped, wander)));
        start();
    }

    private void tick() {
        long start = System.nanoTime();
        tick++;
        processSpawnQueue(start);
        int looked = 0;

        if (!all.isEmpty()) {
            // 1) Process O(N/4800) timing-wheel slot (~2 bots/tick at 10,000!)
            if (wanderEnabled) {
                List<Slot> due = wheel[tick % WANDER_INTERVAL];
                if (due != null && !due.isEmpty()) {
                    for (int i = due.size() - 1; i >= 0; i--) {
                        Slot sl = due.get(i);
                        if (!sl.body.isValid()) { removeSlotFromGridAndAll(sl, due, i); continue; }
                        if (!sl.walking && anyPlayerWithin(sl.worldId, sl.x, sl.z, WANDER_VIEW_SQ)) {
                            beginWander(sl);
                        }
                    }
                }
            }

            // 2) Step active wanderers (usually 0-5 bots even at 10k crowd)
            if (!moving.isEmpty()) stepWanderers();

            // 3) Budgeted gaze updates ONLY in chunk cells near real online players
            looked = updateGaze(start);
        }

        lastLooked = looked;
        lastTickMs = (System.nanoTime() - start) / 1e6;
        totalTickMs += lastTickMs;
        statTicks++;
    }

    private void processSpawnQueue(long tickStart) {
        if (jobs.isEmpty()) return;
        if (all.size() >= MAX_CROWD) { jobs.clear(); return; }
        if (all.size() > 100 && Bukkit.getAverageTickTime() > MIN_MSPT_THROTTLE) return;

        int spawnedThisTick = 0;
        long deadline = tickStart + SPAWN_BUDGET_NANOS;
        while (!jobs.isEmpty() && spawnedThisTick < SPAWN_BATCH_MAX && all.size() < MAX_CROWD && System.nanoTime() < deadline) {
            ActiveJob job = jobs.peek();
            World w = Bukkit.getWorld(job.worldId);
            if (w == null) { jobs.poll(); continue; }
            if (job.spawned >= job.total) { jobs.poll(); continue; }

            // Golden-angle disk distribution gives uniform density without grid lines or stacking.
            int idx = job.spawned++;
            double frac = (idx + 0.5) / Math.max(1, job.total);
            double r = Math.sqrt(frac) * job.radius;
            double ang = idx * 2.399963229728653; // golden angle in radians
            double tx = job.cx + Math.cos(ang) * r;
            double tz = job.cz + Math.sin(ang) * r;
            int chunkX = ((int) Math.floor(tx)) >> 4;
            int chunkZ = ((int) Math.floor(tz)) >> 4;
            if (!w.isChunkLoaded(chunkX, chunkZ)) {
                job.skippedUnloaded++;
                continue;
            }
            Location at = new Location(w, tx, job.cy, tz);
            at.setY(BotMods.standY(at, job.cy));
            Bot.Arch arch = job.randomArch ? RANDOM_POOL[ThreadLocalRandom.current().nextInt(RANDOM_POOL.length)] : job.arch;
            spawnFrozen(w, at, arch, job);
            spawnedThisTick++;
        }
    }

    private void spawnFrozen(World w, Location at, Bot.Arch arch, ActiveJob job) {
        int id = spawnSeq++;
        String name = switch (arch) {
            case NULL -> Names.nullName();
            case CLOWN -> Names.clownSoldier(id);
            default -> Names.normalName(id);
        };
        Names.NullRank rank = arch == Bot.Arch.NULL ? Names.nullRank(name) : Names.NullRank.SOLDIER;
        String cacheKey = arch == Bot.Arch.NULL ? "NULL:" + rank.name() : arch.name();
        ItemStack[] cached = job.kitCache.get(cacheKey);

        Mannequin m = Platform.spawn(at, Mannequin.class, b -> {
            b.setPersistent(false);
            b.setImmovable(true);
            b.setGravity(false);
            b.setCollidable(false);
            b.setInvulnerable(true);
            b.setSilent(true);
            b.setCanPickupItems(false);
            b.setRemoveWhenFarAway(false);
            b.customName(Component.text(name));
            b.setCustomNameVisible(hb.bots.vanillaLook);
            b.setDescription(null);
            b.getPersistentDataContainer().set(key, PersistentDataType.STRING, "1");
            EntityEquipment eq = b.getEquipment();
            if (eq != null) {
                if (cached != null) {
                    eq.setHelmet(cached[0]);
                    eq.setChestplate(cached[1]);
                    eq.setLeggings(cached[2]);
                    eq.setBoots(cached[3]);
                    eq.setItemInMainHand(cached[4]);
                    eq.setItemInOffHand(cached[5]);
                } else {
                    if (arch == Bot.Arch.NULL) {
                        var k = hb.kits.nullKit(rank);
                        if (k != null) hb.kits.wear(eq, k);
                        else hb.bots.equip(eq, arch, Bot.Tier.NORMAL);
                    } else {
                        hb.bots.equip(eq, arch, Bot.Tier.NORMAL);
                    }
                    job.kitCache.put(cacheKey, new ItemStack[]{
                        eq.getHelmet(), eq.getChestplate(), eq.getLeggings(),
                        eq.getBoots(), eq.getItemInMainHand(), eq.getItemInOffHand()
                    });
                }
            }
            if (arch == Bot.Arch.NULL) {
                b.addScoreboardTag("homebase_black_skin");
                if (!Platform.CARDBOARD) {
                    b.setProfile(ResolvableProfile.resolvableProfile()
                        .skinPatch(p -> p.body(Key.key("minecraft", "block/black_concrete")))
                        .build());
                }
            }
        });

        int phase = ThreadLocalRandom.current().nextInt(WANDER_INTERVAL);
        Slot sl = new Slot(m, w.getUID(), at.getX(), at.getY(), at.getZ(), phase);
        all.add(sl);
        wheelBucket(phase).add(sl);
        addToGrid(sl);
    }

    private void addToGrid(Slot sl) {
        grid.computeIfAbsent(sl.worldId, k -> new HashMap<>())
            .computeIfAbsent(chunkKey(sl.cx, sl.cz), k -> new ArrayList<>(4))
            .add(sl);
    }

    private void moveGridCell(Slot sl, int newCx, int newCz) {
        if (sl.cx == newCx && sl.cz == newCz) return;
        Map<Long, List<Slot>> wMap = grid.get(sl.worldId);
        if (wMap != null) {
            long oldK = chunkKey(sl.cx, sl.cz);
            List<Slot> oldList = wMap.get(oldK);
            if (oldList != null) {
                oldList.remove(sl);
                if (oldList.isEmpty()) wMap.remove(oldK);
            }
        }
        sl.cx = newCx;
        sl.cz = newCz;
        addToGrid(sl);
    }

    private void removeSlotFromGridAndAll(Slot sl, List<Slot> wheelBucket, int wheelIndex) {
        wheelBucket.remove(wheelIndex);
        all.remove(sl);
        moving.remove(sl);
        Map<Long, List<Slot>> wMap = grid.get(sl.worldId);
        if (wMap != null) {
            long k = chunkKey(sl.cx, sl.cz);
            List<Slot> list = wMap.get(k);
            if (list != null) {
                list.remove(sl);
                if (list.isEmpty()) wMap.remove(k);
            }
        }
    }

    private boolean anyPlayerWithin(UUID worldId, double x, double z, double distSq) {
        World w = Bukkit.getWorld(worldId);
        if (w == null) return false;
        for (Player p : w.getPlayers()) {
            if (hb.vex.isVexBot(p)) continue;
            p.getLocation(locScratch);
            double dx = locScratch.getX() - x, dz = locScratch.getZ() - z;
            if (dx * dx + dz * dz <= distSq) return true;
        }
        return false;
    }

    private void beginWander(Slot sl) {
        World w = Bukkit.getWorld(sl.worldId);
        if (w == null) return;
        ThreadLocalRandom r = ThreadLocalRandom.current();
        double ang = r.nextDouble() * Math.PI * 2.0;
        double dist = 2.0 + r.nextDouble() * 3.0;
        double tx = sl.homeX + Math.cos(ang) * dist;
        double tz = sl.homeZ + Math.sin(ang) * dist;
        int ncx = ((int) Math.floor(tx)) >> 4, ncz = ((int) Math.floor(tz)) >> 4;
        if (!w.isChunkLoaded(ncx, ncz)) return;
        Location dest = new Location(w, tx, sl.homeY, tz);
        double ty = BotMods.standY(dest, sl.homeY);
        if (Math.abs(ty - sl.homeY) > 3.0) return;
        sl.toX = tx; sl.toY = ty; sl.toZ = tz;
        sl.walkTicksLeft = 24 + r.nextInt(20);
        sl.walking = true;
        moving.add(sl);
    }

    private void stepWanderers() {
        for (int i = moving.size() - 1; i >= 0; i--) {
            Slot sl = moving.get(i);
            if (!sl.body.isValid()) {
                sl.walking = false;
                moving.remove(i);
                continue;
            }
            World w = sl.body.getWorld();
            double dx = sl.toX - sl.x, dy = sl.toY - sl.y, dz = sl.toZ - sl.z;
            double dSq = dx * dx + dz * dz;
            if (sl.walkTicksLeft <= 0 || dSq < 0.04) {
                sl.walking = false;
                moving.remove(i);
                continue;
            }
            double step = Math.min(0.11, Math.sqrt(dSq));
            double inv = step / Math.sqrt(dSq);
            sl.x += dx * inv;
            sl.y += dy * Math.min(0.25, 1.0 / Math.max(1, sl.walkTicksLeft));
            sl.z += dz * inv;
            sl.walkTicksLeft--;
            float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
            locScratch.setWorld(w);
            locScratch.setX(sl.x); locScratch.setY(sl.y); locScratch.setZ(sl.z);
            locScratch.setYaw(yaw); locScratch.setPitch(0);
            sl.body.teleport(locScratch);
            sl.lastYaw = yaw;
            moveGridCell(sl, ((int) Math.floor(sl.x)) >> 4, ((int) Math.floor(sl.z)) >> 4);
        }
    }

    private int updateGaze(long tickStart) {
        long deadline = tickStart + BUDGET_NANOS;
        int checked = 0;

        for (var entry : grid.entrySet()) {
            UUID worldId = entry.getKey();
            World w = Bukkit.getWorld(worldId);
            if (w == null) continue;
            List<Player> players = w.getPlayers();
            if (players.isEmpty()) continue;

            playerScratch.clear();
            activeKeys.clear();
            seenKeys.clear();
            for (Player p : players) {
                if (hb.vex.isVexBot(p) || p.getGameMode() == GameMode.SPECTATOR) continue;
                Location eye = p.getEyeLocation();
                double ex = eye.getX(), ey = eye.getY(), ez = eye.getZ();
                playerScratch.add(new double[]{ex, ey, ez});
                int pcx = ((int) Math.floor(ex)) >> 4;
                int pcz = ((int) Math.floor(ez)) >> 4;
                for (int dx = -LOOK_CELL_RADIUS; dx <= LOOK_CELL_RADIUS; dx++) {
                    for (int dz = -LOOK_CELL_RADIUS; dz <= LOOK_CELL_RADIUS; dz++) {
                        long k = chunkKey(pcx + dx, pcz + dz);
                        if (entry.getValue().containsKey(k) && seenKeys.add(k)) {
                            activeKeys.add(k);
                        }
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
                    if (!sl.body.isValid()) {
                        cell.remove(i);
                        all.remove(sl);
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
                    sl.body.lookAt(tx, ty, tz, LookAnchor.EYES);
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
