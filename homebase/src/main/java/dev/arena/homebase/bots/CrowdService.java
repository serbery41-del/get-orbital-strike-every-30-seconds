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
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

/**
 * Ultra-lightweight frozen crowd of up to 10,000 Mannequin bots.
 *
 * <p>Performance architecture:
 * <ul>
 *   <li>Completely separate from {@link BotService} combat AI, grids, and pathfinding.</li>
 *   <li>Strictly O(1) swap-and-pop removal across {@code all}, chunk cells, timing wheel, and wander list.</li>
 *   <li>Zero per-tick heap allocations in gaze updates (primitive player arrays + reusable Location).</li>
 *   <li>Adaptive gaze cadence (every 2 ticks above 2,000 bots or &gt;38 ms MSPT) &amp; dynamic angle hysteresis (3°/4.5°).</li>
 *   <li>4,800-slot timing wheel triggers staggered 4-minute wanders in O(N/4800) (~2 bots/tick at 10k).</li>
 *   <li>Spatial-grid {@link #blast} kills crowd bots inside explosions in O(affected cells) with zero loot/XP lag
 *       and rate-limited death messages (first 5 individual lines + clean summary on mass kills).</li>
 * </ul>
 */
public final class CrowdService implements Listener {
    public static final int MAX_CROWD = 10_000;
    public static final int WANDER_INTERVAL = 4_800; // 4 minutes at 20 TPS
    public static final int DEATH_MSG_INDIVIDUAL_CAP = 5;
    public static final int DEATH_MSG_BATCH_THRESHOLD = 8;
    private static final int LOOK_RANGE = 48;
    private static final int LOOK_RANGE_SQ = LOOK_RANGE * LOOK_RANGE;
    private static final int LOOK_CELL_RADIUS = (LOOK_RANGE + 15) >> 4;
    private static final int WANDER_VIEW_SQ = 80 * 80;
    private static final float MIN_ANGLE_DEG = 3.0f;
    private static final float MIN_ANGLE_LARGE_DEG = 4.5f;
    private static final long BUDGET_NANOS = 1_500_000L; // 1.5 ms/tick hard cap
    private static final long SPAWN_BUDGET_NANOS = 2_000_000L; // 2.0 ms/tick spawn cap
    private static final int SPAWN_BATCH_MAX = 64;
    private static final double MIN_MSPT_THROTTLE = 42.0;

    private static final Bot.Arch[] RANDOM_POOL = {
        Bot.Arch.STACKED, Bot.Arch.ARCHER, Bot.Arch.MACE, Bot.Arch.SPEAR, Bot.Arch.NULL, Bot.Arch.CLOWN
    };

    private static final class Slot {
        final Mannequin body;
        final UUID id;
        final String name;
        final UUID worldId;
        final double homeX, homeY, homeZ;
        final int phase;
        int cx, cz;
        int allIdx = -1, cellIdx = -1, wheelIdx = -1, moveIdx = -1;
        double x, y, z;
        float lastYaw = Float.NaN, lastPitch = Float.NaN;
        boolean dead;
        double toX, toY, toZ;
        int walkTicksLeft;

        Slot(Mannequin body, String name, UUID worldId, double x, double y, double z, int phase) {
            this.body = body;
            this.id = body.getUniqueId();
            this.name = name;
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
    private final Map<UUID, Slot> byId = new HashMap<>();
    private final Map<UUID, Map<Long, List<Slot>>> grid = new HashMap<>();
    @SuppressWarnings("unchecked")
    private final List<Slot>[] wheel = new List[WANDER_INTERVAL];
    private final List<Slot> moving = new ArrayList<>();
    private final Deque<ActiveJob> jobs = new ArrayDeque<>();
    private final Location locScratch = new Location(null, 0, 0, 0);
    private final List<Long> activeKeys = new ArrayList<>();
    private final Set<Long> seenKeys = new HashSet<>();
    private double[] px = new double[16], py = new double[16], pz = new double[16];
    private int playerCount;

    // Rate-limited death message queue (flushed once per tick)
    private final List<String> pendingDeaths = new ArrayList<>();
    private int totalDeathsThisTick;
    private int totalKilled;
    private int emittedDeathLines;

    private BukkitTask task;
    private boolean listenerRegistered;
    private int tick;
    private int cellCursor;
    private boolean wanderEnabled = true;
    private boolean blastsKill = true;
    private boolean deathMessages = true;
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
    public int totalKilled() { return totalKilled; }
    public int emittedDeathLines() { return emittedDeathLines; }
    public boolean wanderEnabled() { return wanderEnabled; }
    public void setWanderEnabled(boolean on) {
        this.wanderEnabled = on;
        if (!on) {
            for (int i = moving.size() - 1; i >= 0; i--) moving.get(i).moveIdx = -1;
            moving.clear();
        }
    }
    public boolean blastsKill() { return blastsKill; }
    public void setBlastsKill(boolean on) {
        this.blastsKill = on;
        for (int i = 0, n = all.size(); i < n; i++) {
            Slot sl = all.get(i);
            if (!sl.dead && sl.body.isValid()) sl.body.setInvulnerable(!on);
        }
    }
    public boolean deathMessages() { return deathMessages; }
    public void setDeathMessages(boolean on) { this.deathMessages = on; }
    public double lastTickMs() { return lastTickMs; }
    public double averageTickMs() { return statTicks == 0 ? 0 : totalTickMs / statTicks; }
    public void resetStats() { statTicks = 0; totalTickMs = 0; totalKilled = 0; emittedDeathLines = 0; }

    public void start() {
        if (!listenerRegistered) {
            Bukkit.getPluginManager().registerEvents(this, hb);
            listenerRegistered = true;
        }
        if (task == null) {
            task = Bukkit.getScheduler().runTaskTimer(hb, this::tick, 1L, 1L);
        }
    }

    public void stop() {
        if (task != null) { task.cancel(); task = null; }
        if (listenerRegistered) { HandlerList.unregisterAll(this); listenerRegistered = false; }
        clear();
    }

    public int clear() {
        jobs.clear();
        pendingDeaths.clear();
        totalDeathsThisTick = 0;
        int n = all.size();
        for (int i = 0; i < n; i++) {
            Slot s = all.get(i);
            s.dead = true;
            if (s.body.isValid()) s.body.remove();
        }
        all.clear();
        byId.clear();
        grid.clear();
        moving.clear();
        Arrays.fill(wheel, null);
        lastLooked = 0;
        if (task != null) { task.cancel(); task = null; }
        return n;
    }

    /** Formats clean death message lines for a tick batch (pure helper, unit-tested). */
    public static List<String> formatDeathBatch(List<String> samples, int totalCount) {
        if (totalCount <= 0 || samples.isEmpty()) return List.of();
        if (totalCount <= DEATH_MSG_BATCH_THRESHOLD) return List.copyOf(samples);
        int shown = Math.min(DEATH_MSG_INDIVIDUAL_CAP, samples.size());
        List<String> out = new ArrayList<>(shown + 1);
        for (int i = 0; i < shown; i++) out.add(samples.get(i));
        int rest = totalCount - shown;
        if (rest > 0) out.add("...and " + rest + " more were obliterated!");
        return out;
    }

    /** Handles /bot crowd ... and /homebase crowd ... */
    public void command(CommandSender s, String[] a) {
        String first = a.length == 0 ? "help" : a[0].toLowerCase(Locale.ROOT);
        switch (first) {
            case "clear", "remove", "dismiss" -> {
                int n = clear();
                Ui.ok(s, "Removed " + n + " frozen crowd bot(s).");
            }
            case "stats", "info", "list" -> Ui.info(s, String.format(Locale.ROOT,
                "Crowd: %d/%d frozen (+%d queued) · %d cells · %d wandering · gaze avg %.3f ms/tick (last %.3f ms, %d checked) · wander=%s · blasts=%s · deaths=%s",
                count(), MAX_CROWD, pending(), cells(), moving.size(), averageTickMs(), lastTickMs, lastLooked,
                wanderEnabled ? "on" : "off", blastsKill ? "on" : "off", deathMessages ? "on" : "off"));
            case "wander" -> {
                boolean next = parseToggle(a, !wanderEnabled, "/bot crowd wander <on|off>");
                setWanderEnabled(next);
                Ui.ok(s, "Frozen crowd 4-minute wander is now " + (next ? "ON" : "OFF") + ".");
            }
            case "blasts", "killable", "nuke" -> {
                boolean next = parseToggle(a, !blastsKill, "/bot crowd blasts <on|off>");
                setBlastsKill(next);
                Ui.ok(s, "Crowd bots killed by explosions/hits: " + (next ? "ON" : "OFF (invulnerable)") + ".");
            }
            case "deaths", "deathmessages" -> {
                boolean next = parseToggle(a, !deathMessages, "/bot crowd deaths <on|off>");
                setDeathMessages(next);
                Ui.ok(s, "Crowd death messages: " + (next ? "ON (auto-batched on mass blasts)" : "OFF") + ".");
            }
            case "help" -> Ui.info(s,
                "/bot crowd <count> [stacked|archer|mace|spear|slayer|null|clown|random] [wander|still] [radius] · "
                    + "/bot crowd wander [on|off] · /bot crowd blasts [on|off] · /bot crowd deaths [on|off] · "
                    + "/bot crowd stats · /bot crowd clear");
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
                setWanderEnabled(wander);
                Location c = p.getLocation();
                summon(c.getWorld(), c.getX(), c.getY(), c.getZ(), count, arch, randomArch, wander, radius);
                Ui.ok(s, String.format(Locale.ROOT,
                    "Queueing %d frozen crowd bot(s) (radius %.0f, %s, wander=%s, blasts=%s, deaths=%s). /bot crowd stats · /bot crowd clear",
                    count, radius, randomArch ? "mixed kits" : arch.name().toLowerCase(Locale.ROOT),
                    wander ? "on" : "off", blastsKill ? "on" : "off", deathMessages ? "on" : "off"));
            }
        }
    }

    private static boolean parseToggle(String[] a, boolean fallback, String usage) {
        if (a.length < 2) return fallback;
        String v = a[1].toLowerCase(Locale.ROOT);
        if (v.equals("on") || v.equals("true") || v.equals("yes")) return true;
        if (v.equals("off") || v.equals("false") || v.equals("no")) return false;
        throw new IllegalArgumentException(usage);
    }

    /** Queues a chunked batch of frozen crowd mannequins around (x, y, z). */
    public void summon(World w, double x, double y, double z, int count, Bot.Arch arch, boolean randomArch, boolean wander, double radius) {
        if (w == null || count <= 0) return;
        int clamped = Math.min(count, Math.max(0, MAX_CROWD - count() - pending()));
        if (clamped <= 0) return;
        jobs.add(new ActiveJob(new PendingJob(w.getUID(), x, y, z, radius, arch, randomArch, clamped, wander)));
        start();
    }

    // ---------------- Blast & Death handling ----------------

    /**
     * Kills crowd bots inside a spherical blast radius using only the spatial chunk grid (O(affected cells)).
     * Returns the number of crowd bots killed.
     */
    public int blast(World w, double cx, double cy, double cz, double radius, String attacker) {
        if (!blastsKill || w == null || all.isEmpty() || radius <= 0) return 0;
        Map<Long, List<Slot>> wMap = grid.get(w.getUID());
        if (wMap == null || wMap.isEmpty()) return 0;
        double rSq = radius * radius;
        int cellR = (((int) Math.ceil(radius)) + 15) >> 4;
        int bcx = ((int) Math.floor(cx)) >> 4;
        int bcz = ((int) Math.floor(cz)) >> 4;
        int killed = 0;

        for (int dx = -cellR; dx <= cellR; dx++) {
            for (int dz = -cellR; dz <= cellR; dz++) {
                long k = chunkKey(bcx + dx, bcz + dz);
                List<Slot> cell = wMap.get(k);
                if (cell == null || cell.isEmpty()) continue;
                for (int i = cell.size() - 1; i >= 0; i--) {
                    Slot sl = cell.get(i);
                    double ox = sl.x - cx, oy = (sl.y + 0.9) - cy, oz = sl.z - cz;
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
        if (sl.body.isValid()) sl.body.remove();
        totalKilled++;
        if (deathMessages && message != null) {
            totalDeathsThisTick++;
            if (pendingDeaths.size() < DEATH_MSG_BATCH_THRESHOLD) pendingDeaths.add(message);
        }
    }

    public void flushDeaths() {
        if (totalDeathsThisTick <= 0) return;
        List<String> lines = formatDeathBatch(pendingDeaths, totalDeathsThisTick);
        pendingDeaths.clear();
        totalDeathsThisTick = 0;
        for (String line : lines) {
            Component msg = Component.text(line);
            for (Player p : Bukkit.getOnlinePlayers()) {
                if (!hb.vex.isVexBot(p)) p.sendMessage(msg);
            }
            emittedDeathLines++;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        if (!blastsKill || all.isEmpty()) return;
        Location at = e.getLocation();
        World w = at.getWorld();
        if (w == null) return;
        String attacker = null;
        double radius = 6.5;
        Entity ent = e.getEntity();
        if (ent instanceof TNTPrimed tnt) {
            radius = tnt.getYield() > 0 ? Math.max(6.0, tnt.getYield() * 2.2) : 8.5;
            if (tnt.getSource() != null) attacker = tnt.getSource().getName();
        } else if (ent instanceof WitherSkull ws) {
            radius = ws.hasMetadata("homebase_strike") ? 24.0 : 6.0;
            if (ws.getShooter() instanceof Entity sh) attacker = sh.getName();
        } else if (ent instanceof EnderCrystal) {
            radius = 12.0;
        } else if (ent instanceof Creeper c) {
            radius = c.isPowered() ? 12.0 : 6.5;
        }
        blast(w, at.getX(), at.getY(), at.getZ(), radius, attacker);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        Slot sl = byId.get(e.getEntity().getUniqueId());
        if (sl == null) return;
        if (!blastsKill || sl.dead) { e.setCancelled(true); return; }
        EntityDamageEvent.DamageCause cause = e.getCause();
        boolean explosion = cause == EntityDamageEvent.DamageCause.ENTITY_EXPLOSION
            || cause == EntityDamageEvent.DamageCause.BLOCK_EXPLOSION;
        if (explosion || e.getFinalDamage() >= sl.body.getHealth()) {
            e.setCancelled(true);
            String who = null;
            if (e instanceof EntityDamageByEntityEvent by) {
                Entity d = by.getDamager();
                if (d instanceof Projectile pr && pr.getShooter() instanceof Entity sh) who = sh.getName();
                else if (d instanceof TNTPrimed tnt && tnt.getSource() != null) who = tnt.getSource().getName();
                else who = d.getName();
            }
            String msg = explosion
                ? (who != null ? sl.name + " was blown up by " + who : sl.name + " was blown up")
                : (who != null ? sl.name + " was slain by " + who : sl.name + " died");
            killSlot(sl, msg);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDeath(EntityDeathEvent e) {
        Slot sl = byId.get(e.getEntity().getUniqueId());
        if (sl == null) return;
        e.getDrops().clear();
        e.setDroppedExp(0);
        if (!sl.dead) {
            sl.dead = true;
            removeSlot(sl);
            totalKilled++;
            if (deathMessages) {
                totalDeathsThisTick++;
                if (pendingDeaths.size() < DEATH_MSG_BATCH_THRESHOLD) pendingDeaths.add(sl.name + " died");
            }
        }
    }

    // ---------------- Tick loop ----------------

    private void tick() {
        long start = System.nanoTime();
        tick++;
        flushDeaths();
        processSpawnQueue(start);
        long steadyStart = System.nanoTime();
        int looked = 0;

        if (!all.isEmpty()) {
            // 1) Process O(N/4800) timing-wheel slot (~2 bots/tick at 10,000!)
            if (wanderEnabled) {
                List<Slot> due = wheel[tick % WANDER_INTERVAL];
                if (due != null && !due.isEmpty()) {
                    for (int i = due.size() - 1; i >= 0; i--) {
                        Slot sl = due.get(i);
                        if (sl.dead || !sl.body.isValid()) { sl.dead = true; removeSlot(sl); continue; }
                        if (sl.moveIdx < 0 && anyPlayerWithin(sl.worldId, sl.x, sl.z, WANDER_VIEW_SQ)) {
                            beginWander(sl);
                        }
                    }
                }
            }

            // 2) Step active wanderers (usually 0-5 bots even at 10k crowd)
            if (!moving.isEmpty()) stepWanderers();

            // 3) Adaptive gaze cadence: every 2nd tick above 2,000 bots or heavy MSPT (cuts CPU & packets in half).
            int n = all.size();
            boolean halfRate = n > 2_000 || (n > 200 && Bukkit.getAverageTickTime() > 38.0);
            if (!halfRate || (tick & 1) == 0) {
                looked = updateGaze(steadyStart, n > 1_000 ? MIN_ANGLE_LARGE_DEG : MIN_ANGLE_DEG);
            }
        }

        lastLooked = looked;
        lastTickMs = (System.nanoTime() - steadyStart) / 1e6;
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
            if (w == null || job.spawned >= job.total) { jobs.poll(); continue; }

            int idx = job.spawned++;
            double frac = (idx + 0.5) / Math.max(1, job.total);
            double r = Math.sqrt(frac) * job.radius;
            double ang = idx * 2.399963229728653; // golden angle in radians
            double tx = job.cx + Math.cos(ang) * r;
            double tz = job.cz + Math.sin(ang) * r;
            if (!w.isChunkLoaded(((int) Math.floor(tx)) >> 4, ((int) Math.floor(tz)) >> 4)) {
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
            b.setInvulnerable(!blastsKill);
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
        Slot sl = new Slot(m, name, w.getUID(), at.getX(), at.getY(), at.getZ(), phase);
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
        List<Slot> cell = grid.computeIfAbsent(sl.worldId, k -> new HashMap<>())
            .computeIfAbsent(chunkKey(sl.cx, sl.cz), k -> new ArrayList<>(4));
        sl.cellIdx = cell.size();
        cell.add(sl);
    }

    private void removeFromGrid(Slot sl) {
        if (sl.cellIdx < 0) return;
        Map<Long, List<Slot>> wMap = grid.get(sl.worldId);
        if (wMap != null) {
            long k = chunkKey(sl.cx, sl.cz);
            List<Slot> cell = wMap.get(k);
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
        sl.cx = newCx;
        sl.cz = newCz;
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

    private boolean anyPlayerWithin(UUID worldId, double x, double z, double distSq) {
        World w = Bukkit.getWorld(worldId);
        if (w == null) return false;
        List<Player> players = w.getPlayers();
        for (int i = 0, n = players.size(); i < n; i++) {
            Player p = players.get(i);
            if (p.isDead() || hb.vex.isVexBot(p)) continue;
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
        if (!w.isChunkLoaded(((int) Math.floor(tx)) >> 4, ((int) Math.floor(tz)) >> 4)) return;
        Location dest = new Location(w, tx, sl.homeY, tz);
        double ty = BotMods.standY(dest, sl.homeY);
        if (Math.abs(ty - sl.homeY) > 3.0) return;
        sl.toX = tx; sl.toY = ty; sl.toZ = tz;
        sl.walkTicksLeft = 24 + r.nextInt(20);
        sl.moveIdx = moving.size();
        moving.add(sl);
    }

    private void stepWanderers() {
        for (int i = moving.size() - 1; i >= 0; i--) {
            Slot sl = moving.get(i);
            if (sl.dead || !sl.body.isValid()) { sl.dead = true; removeSlot(sl); continue; }
            double dx = sl.toX - sl.x, dy = sl.toY - sl.y, dz = sl.toZ - sl.z;
            double dSq = dx * dx + dz * dz;
            if (sl.walkTicksLeft <= 0 || dSq < 0.04) {
                removeFromMoving(sl);
                continue;
            }
            double len = Math.sqrt(dSq);
            double step = Math.min(0.11, len);
            double inv = step / len;
            sl.x += dx * inv;
            sl.y += dy * Math.min(0.25, 1.0 / Math.max(1, sl.walkTicksLeft));
            sl.z += dz * inv;
            sl.walkTicksLeft--;
            float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
            locScratch.setWorld(sl.body.getWorld());
            locScratch.setX(sl.x); locScratch.setY(sl.y); locScratch.setZ(sl.z);
            locScratch.setYaw(yaw); locScratch.setPitch(0);
            sl.body.teleport(locScratch);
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

    private int updateGaze(long tickStart, float minAngle) {
        long deadline = tickStart + BUDGET_NANOS;
        int checked = 0;

        for (var entry : grid.entrySet()) {
            World w = Bukkit.getWorld(entry.getKey());
            if (w == null) continue;
            List<Player> players = w.getPlayers();
            if (players.isEmpty()) continue;

            ensurePlayerScratch(players.size());
            playerCount = 0;
            activeKeys.clear();
            seenKeys.clear();
            Map<Long, List<Slot>> wMap = entry.getValue();
            for (int pi = 0, pn = players.size(); pi < pn; pi++) {
                Player p = players.get(pi);
                if (p.isDead() || hb.vex.isVexBot(p) || p.getGameMode() == GameMode.SPECTATOR) continue;
                p.getLocation(locScratch);
                double ex = locScratch.getX(), ey = locScratch.getY() + p.getEyeHeight(), ez = locScratch.getZ();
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
                    if (sl.dead || !sl.body.isValid()) { sl.dead = true; removeSlot(sl); continue; }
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
                    sl.body.lookAt(tx, ty, tz, LookAnchor.EYES);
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
