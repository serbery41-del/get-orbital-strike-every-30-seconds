package dev.silenttweaks;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Monster;

/**
 * Tick-driven maintenance engine: scheduled entity clearing, per-chunk soft caps,
 * hostile mob caps and the MSPT governor. Runs entirely server-side and writes nothing to chat.
 */
final class Sweeper {
    private static final Map<UUID, Long> ITEM_SEEN = new HashMap<>();
    private static final Map<UUID, Long> XP_SEEN = new HashMap<>();
    private static final Map<UUID, Long> PROJECTILE_SEEN = new HashMap<>();
    private static final Set<EntityType<?>> PROJECTILE_TYPES = Set.of(
        EntityType.ARROW, EntityType.SPECTRAL_ARROW, EntityType.TRIDENT);

    private static long tickStartNanos;
    private static boolean tickStartSet;

    private Sweeper() {}

    static void register() {
        ServerTickEvents.START_SERVER_TICK.register(server -> {
            tickStartNanos = System.nanoTime();
            tickStartSet = true;
        });
        ServerTickEvents.END_SERVER_TICK.register(Sweeper::onEndTick);
    }

    private static void onEndTick(MinecraftServer server) {
        Config cfg = SilentTweaks.CONFIG;
        if (cfg == null) return;
        int tick = server.getTickCount();

        updateGovernor(cfg);

        double ageFactor = SilentTweaks.governorActive ? cfg.governorClearAgeFactor : 1.0;

        if (cfg.itemSweeper && due(tick, cfg.itemSweepIntervalSeconds)) {
            sweepItems(server, cfg, ageFactor);
        }
        if (cfg.xpSweeper && due(tick, cfg.xpSweepIntervalSeconds)) {
            sweepXp(server, cfg, ageFactor);
        }
        if (cfg.projectileSweeper && due(tick, cfg.projectileSweepIntervalSeconds)) {
            sweepProjectiles(server, cfg);
        }
        if (cfg.fallingBlockCap && due(tick, cfg.fallingBlockSweepIntervalSeconds)) {
            sweepFallingBlocks(server, cfg);
        }
        if (cfg.chunkEntityCap && due(tick, cfg.fallingBlockSweepIntervalSeconds)) {
            enforceChunkCaps(server, cfg);
        }
        if (cfg.monsterCap && due(tick, cfg.monsterCapSweepIntervalSeconds)) {
            sweepMonsters(server, cfg);
        }
    }

    private static boolean due(int tick, int intervalSeconds) {
        int interval = Math.max(20, intervalSeconds * 20);
        return tick > 0 && tick % interval == 0;
    }

    /** Exponential moving average of tick time; toggles the governor with hysteresis. */
    private static void updateGovernor(Config cfg) {
        if (!tickStartSet) return;
        double ms = (System.nanoTime() - tickStartNanos) / 1_000_000.0;
        tickStartSet = false;
        double ema = SilentTweaks.msptEma;
        ema = ema <= 0.0 ? ms : ema * 0.95 + ms * 0.05;
        SilentTweaks.msptEma = ema;
        if (!cfg.governor) {
            SilentTweaks.governorActive = false;
            return;
        }
        if (SilentTweaks.governorActive) {
            if (ema < cfg.governorMsptThreshold * 0.7) SilentTweaks.governorActive = false;
        } else if (ema > cfg.governorMsptThreshold) {
            SilentTweaks.governorActive = true;
        }
    }

    private static void sweepItems(MinecraftServer server, Config cfg, double ageFactor) {
        long now = System.currentTimeMillis();
        long maxAgeMs = (long) (cfg.itemMaxAgeSeconds * 1000.0 * ageFactor);
        Set<UUID> present = new HashSet<>();
        int removed = 0;
        for (ServerLevel level : server.getAllLevels()) {
            for (Entity entity : level.getAllEntities()) {
                if (!(entity instanceof ItemEntity item)) continue;
                UUID id = item.getUUID();
                present.add(id);
                Long firstSeen = ITEM_SEEN.putIfAbsent(id, now);
                if (firstSeen != null && now - firstSeen > maxAgeMs) {
                    item.discard();
                    removed++;
                }
            }
        }
        ITEM_SEEN.keySet().retainAll(present);
        if (removed > 0 && cfg.logSweeps) {
            SilentTweaks.LOGGER.info("SilentTweaks: cleared {} aged item(s)", removed);
        }
    }

    private static void sweepXp(MinecraftServer server, Config cfg, double ageFactor) {
        long now = System.currentTimeMillis();
        long maxAgeMs = (long) (cfg.xpMaxAgeSeconds * 1000.0 * ageFactor);
        Set<UUID> present = new HashSet<>();
        int removed = 0;
        for (ServerLevel level : server.getAllLevels()) {
            for (Entity entity : level.getAllEntities()) {
                if (entity.getType() != EntityType.EXPERIENCE_ORB) continue;
                UUID id = entity.getUUID();
                present.add(id);
                Long firstSeen = XP_SEEN.putIfAbsent(id, now);
                if (firstSeen != null && now - firstSeen > maxAgeMs) {
                    entity.discard();
                    removed++;
                }
            }
        }
        XP_SEEN.keySet().retainAll(present);
        if (removed > 0 && cfg.logSweeps) {
            SilentTweaks.LOGGER.info("SilentTweaks: cleared {} aged XP orb(s)", removed);
        }
    }

    private static void sweepProjectiles(MinecraftServer server, Config cfg) {
        // Flying projectiles vanish on their own within seconds; anything still present
        // after the max age is a stuck arrow/trident (in the ground, or in an inactive chunk).
        long now = System.currentTimeMillis();
        long maxAgeMs = cfg.projectileMaxAgeSeconds * 1000L;
        Set<UUID> present = new HashSet<>();
        int removed = 0;
        for (ServerLevel level : server.getAllLevels()) {
            for (Entity entity : level.getAllEntities()) {
                if (!PROJECTILE_TYPES.contains(entity.getType())) continue;
                UUID id = entity.getUUID();
                present.add(id);
                Long firstSeen = PROJECTILE_SEEN.putIfAbsent(id, now);
                if (firstSeen != null && now - firstSeen > maxAgeMs) {
                    entity.discard();
                    removed++;
                }
            }
        }
        PROJECTILE_SEEN.keySet().retainAll(present);
        if (removed > 0 && cfg.logSweeps) {
            SilentTweaks.LOGGER.info("SilentTweaks: cleared {} stuck projectile(s)", removed);
        }
    }

    private static void sweepFallingBlocks(MinecraftServer server, Config cfg) {
        Map<Long, List<FallingBlockEntity>> byChunk = new HashMap<>();
        for (ServerLevel level : server.getAllLevels()) {
            for (Entity entity : level.getAllEntities()) {
                if (entity instanceof FallingBlockEntity falling) {
                    byChunk.computeIfAbsent(falling.chunkPosition().toLong(), k -> new ArrayList<>()).add(falling);
                }
            }
        }
        int removed = 0;
        for (List<FallingBlockEntity> list : byChunk.values()) {
            for (int i = cfg.fallingBlockCapPerChunk; i < list.size(); i++) {
                list.get(i).discard();
                removed++;
            }
        }
        if (removed > 0 && cfg.logSweeps) {
            SilentTweaks.LOGGER.info("SilentTweaks: removed {} excess falling-block entit(y/ies)", removed);
        }
    }

    /** Soft cap on junk entities per chunk: when over the cap, oldest dropped items go first. */
    private static void enforceChunkCaps(MinecraftServer server, Config cfg) {
        Map<Long, Integer> counts = new HashMap<>();
        Map<Long, List<ItemEntity>> itemsByChunk = new HashMap<>();
        for (ServerLevel level : server.getAllLevels()) {
            for (Entity entity : level.getAllEntities()) {
                boolean junk = entity instanceof ItemEntity
                    || entity instanceof FallingBlockEntity
                    || PROJECTILE_TYPES.contains(entity.getType());
                if (!junk) continue;
                long key = entity.chunkPosition().toLong();
                counts.merge(key, 1, Integer::sum);
                if (entity instanceof ItemEntity item) {
                    itemsByChunk.computeIfAbsent(key, k -> new ArrayList<>()).add(item);
                }
            }
        }
        int removed = 0;
        for (Map.Entry<Long, Integer> entry : counts.entrySet()) {
            int excess = entry.getValue() - cfg.chunkEntitySoftCap;
            if (excess <= 0) continue;
            List<ItemEntity> items = itemsByChunk.getOrDefault(entry.getKey(), List.of());
            // Youngest-first trim is fine here: any excess removal relieves the chunk.
            for (ItemEntity item : items) {
                if (excess-- <= 0) break;
                item.discard();
                removed++;
            }
        }
        if (removed > 0 && cfg.logSweeps) {
            SilentTweaks.LOGGER.info("SilentTweaks: trimmed {} item(s) over chunk caps", removed);
        }
    }

    /** Cull monsters above the per-chunk soft cap, furthest from players first. */
    private static void sweepMonsters(MinecraftServer server, Config cfg) {
        double minDistSq = cfg.monsterCapMinDistanceBlocks * cfg.monsterCapMinDistanceBlocks;
        Map<Long, List<Monster>> byChunk = new HashMap<>();
        for (ServerLevel level : server.getAllLevels()) {
            for (Entity entity : level.getAllEntities()) {
                if (entity instanceof Monster monster) {
                    byChunk.computeIfAbsent(monster.chunkPosition().toLong(), k -> new ArrayList<>()).add(monster);
                }
            }
        }
        int removed = 0;
        for (Map.Entry<Long, List<Monster>> entry : byChunk.entrySet()) {
            List<Monster> monsters = entry.getValue();
            if (monsters.size() <= cfg.monsterCapPerChunk) continue;
            // Farthest-from-any-player first, so nearby fights are never culled.
            monsters.sort((a, b) -> Double.compare(nearestPlayerDistSq(b), nearestPlayerDistSq(a)));
            int excess = monsters.size() - cfg.monsterCapPerChunk;
            for (Monster monster : monsters) {
                if (excess-- <= 0) break;
                if (nearestPlayerDistSq(monster) <= minDistSq) continue;
                monster.discard();
                removed++;
            }
        }
        if (removed > 0 && cfg.logSweeps) {
            SilentTweaks.LOGGER.info("SilentTweaks: culled {} excess monster(s)", removed);
        }
    }

    private static double nearestPlayerDistSq(Entity entity) {
        if (!(entity.level() instanceof ServerLevel level)) return Double.MAX_VALUE;
        double best = Double.MAX_VALUE;
        for (ServerPlayer player : level.players()) {
            double d = player.distanceToSqr(entity);
            if (d < best) best = d;
        }
        return best;
    }
}
