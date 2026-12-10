package com.nullarena;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.NetherPortalBlock;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.RegistryKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.TeleportTarget;
import net.minecraft.world.World;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Manages NULL portal traversal and Spoke-style multi-portal reinforcement clusters on the server thread.
 * Never overwrites block entities or non-replaceable terrain, and restores every block on clear.
 */
public final class PortalClusterManager {
    private static final Logger LOG = LoggerFactory.getLogger("null_arena_portals");
    public static final int DEFAULT_CLUSTER_PORTALS = 10;
    public static final int MAX_CLUSTER_PORTALS = 24;
    private static final int MAX_CLUSTERS_PER_OWNER = 3;
    private static final int MAX_GLOBAL_CLUSTERS = 10;
    private static final long AUTO_COOLDOWN_TICKS = 20L * 30;
    private static final long MANUAL_COOLDOWN_TICKS = 20L * 8;

    private record PortalFrame(
        BlockPos base,
        Vec3d emergePos,
        float emergeYaw,
        List<BlockPos> portalBlocks,
        List<BlockPos> frameBlocks
    ) {
        boolean intact(ServerWorld world) {
            for (BlockPos p : portalBlocks) {
                if (world.isChunkLoaded(p) && world.getBlockState(p).isOf(Blocks.NETHER_PORTAL)) return true;
            }
            return false;
        }
    }

    private record Cluster(UUID owner, ServerWorld world, BlockPos center, List<PortalFrame> portals, long createdAt) { }

    private static final Map<UUID, List<Cluster>> clusters = new LinkedHashMap<>();
    private static final Map<UUID, Map<RegistryKey<World>, BlockPos>> ownerPortals = new HashMap<>();
    private static final Map<UUID, RegistryKey<World>> lastDimension = new HashMap<>();
    private static final Map<UUID, BlockPos> lastPosition = new HashMap<>();
    private static final Map<UUID, Long> autoCooldowns = new HashMap<>();
    private static final Map<UUID, Long> manualCooldowns = new HashMap<>();
    private static final Map<UUID, Boolean> autoCluster = new HashMap<>();
    private static final Map<UUID, Integer> preferredCount = new HashMap<>();
    private static final Map<String, Long> portalWalkStart = new HashMap<>();

    private PortalClusterManager() { }

    public static boolean isAutoEnabled(UUID owner) {
        return autoCluster.getOrDefault(owner, true);
    }

    public static int desiredCount(UUID owner) {
        return preferredCount.getOrDefault(owner, DEFAULT_CLUSTER_PORTALS);
    }

    public static String setAuto(ServerPlayerEntity owner, boolean enabled) {
        autoCluster.put(owner.getUuid(), enabled);
        return "NULL automatic combat portal clusters: " + (enabled ? "enabled" : "disabled") + ".";
    }

    /** Record owner-built/used portals so guards can walk through them when dimensions differ. */
    static void trackOwner(MinecraftServer server, ServerPlayerEntity owner, long now) {
        UUID id = owner.getUuid();
        ServerWorld world = owner.getEntityWorld();
        RegistryKey<World> dim = world.getRegistryKey();
        RegistryKey<World> prevDim = lastDimension.put(id, dim);
        BlockPos prevPos = lastPosition.put(id, owner.getBlockPos());
        if (prevDim != null && !prevDim.equals(dim) && prevPos != null) {
            ServerWorld prevWorld = server.getWorld(prevDim);
            if (prevWorld != null) {
                BlockPos departure = findNearestPortalBlock(prevWorld, prevPos, 12, 6);
                if (departure != null) {
                    ownerPortals.computeIfAbsent(id, k -> new HashMap<>()).put(prevDim, departure);
                }
            }
            BlockPos arrival = findNearestPortalBlock(world, owner.getBlockPos(), 12, 6);
            if (arrival != null) {
                ownerPortals.computeIfAbsent(id, k -> new HashMap<>()).put(dim, arrival);
            }
        } else if (now % 10 == 0) {
            BlockPos nearby = findNearestPortalBlock(world, owner.getBlockPos(), 6, 4);
            if (nearby != null) {
                ownerPortals.computeIfAbsent(id, k -> new HashMap<>()).put(dim, nearby);
            }
        }
    }

    /** Guide a cross-dimension guard to the owner's portal and send it through. */
    static boolean tickCrossDimensionGuard(
            MinecraftServer server, ServerPlayerEntity owner, ServerPlayerEntity bot, String guardName, long now) {
        ServerWorld botWorld = bot.getEntityWorld();
        ServerWorld ownerWorld = owner.getEntityWorld();
        if (botWorld == ownerWorld) {
            portalWalkStart.remove(guardName);
            return false;
        }
        Map<RegistryKey<World>, BlockPos> known = ownerPortals.get(owner.getUuid());
        BlockPos portalPos = known == null ? null : known.get(botWorld.getRegistryKey());
        if (portalPos == null || !botWorld.isChunkLoaded(portalPos)
                || !botWorld.getBlockState(portalPos).isOf(Blocks.NETHER_PORTAL)) {
            portalPos = findNearestPortalBlock(botWorld, bot.getBlockPos(), 24, 8);
            if (portalPos != null) {
                ownerPortals.computeIfAbsent(owner.getUuid(), k -> new HashMap<>()).put(botWorld.getRegistryKey(), portalPos);
            }
        }
        if (portalPos == null) return false;

        long started = portalWalkStart.computeIfAbsent(guardName, k -> now);
        Vec3d portalCenter = Vec3d.ofBottomCenter(portalPos);
        double distSq = bot.squaredDistanceTo(portalCenter);
        if (distSq > 5.5 && now - started < 50) {
            GuardManager.walkBotToward(bot, portalCenter, 0.28);
            return false;
        }
        portalWalkStart.remove(guardName);
        Vec3d arrival = resolveArrivalPosition(owner, ownerWorld, botWorld, bot, portalPos);
        if (arrival == null) return false;

        TeleportTarget target = new TeleportTarget(
            ownerWorld, arrival, Vec3d.ZERO, owner.getYaw(), 0.0f, TeleportTarget.ADD_PORTAL_CHUNK_TICKET);
        ServerPlayerEntity moved = GuardManager.supplyAuthorizedTeleport(() -> bot.teleportTo(target));
        if (moved != null) {
            moved.setPortalCooldown(60);
            ownerWorld.playSound(null, BlockPos.ofFloored(arrival),
                SoundEvents.BLOCK_PORTAL_TRAVEL, SoundCategory.PLAYERS, 0.7f, 1.0f);
            ownerWorld.spawnParticles(
                ParticleTypes.PORTAL, arrival.x, arrival.y + 1.0, arrival.z, 24, 0.35, 0.8, 0.35, 0.25);
            LOG.info("Guard {} travelled through portal into {} for {}",
                guardName, ownerWorld.getRegistryKey().getValue(), owner.getGameProfile().name());
            return true;
        }
        return false;
    }

    private static Vec3d resolveArrivalPosition(
            ServerPlayerEntity owner, ServerWorld ownerWorld, ServerWorld botWorld,
            ServerPlayerEntity bot, BlockPos sourcePortal) {
        Cluster nearbyCluster = findNearbyIntactCluster(owner.getUuid(), ownerWorld, owner.getBlockPos(), 28.0);
        if (nearbyCluster != null && !nearbyCluster.portals().isEmpty()) {
            PortalFrame frame = nearbyCluster.portals().get(
                Math.floorMod(bot.getUuid().hashCode(), nearbyCluster.portals().size()));
            return frame.emergePos();
        }
        BlockPos destPortal = findNearestPortalBlock(ownerWorld, owner.getBlockPos(), 20, 8);
        if (destPortal != null) {
            Vec3d beside = findSafeStandNear(ownerWorld, destPortal, 3);
            if (beside != null) return beside;
        }
        return findSafeStandNear(ownerWorld, owner.getBlockPos(), 4);
    }

    /** Called when an active squad owner is attacked by an entity; forms a Spoke-style portal cluster and channels reinforcements. */
    static int onOwnerAttacked(ServerPlayerEntity owner, List<ServerPlayerEntity> reinforceCandidates, long now) {
        UUID id = owner.getUuid();
        ServerWorld world = owner.getEntityWorld();
        if (!world.getRegistryKey().equals(World.OVERWORLD) && !world.getRegistryKey().equals(World.NETHER)) {
            return 0;
        }
        Cluster cluster = findNearbyIntactCluster(id, world, owner.getBlockPos(), 24.0);
        if (cluster == null && isAutoEnabled(id) && now >= autoCooldowns.getOrDefault(id, 0L)) {
            cluster = buildCluster(owner, desiredCount(id), now);
            if (cluster != null) {
                autoCooldowns.put(id, now + AUTO_COOLDOWN_TICKS);
            }
        }
        if (cluster == null || reinforceCandidates.isEmpty()) return 0;
        return channelGuardsThroughCluster(owner, cluster, reinforceCandidates);
    }

    public static String manualCluster(ServerPlayerEntity owner, int requestedCount, long now) {
        if (owner.isSpectator() || !owner.isAlive()) return "Cannot create a portal cluster while dead or in spectator mode.";
        ServerWorld world = owner.getEntityWorld();
        if (!world.getRegistryKey().equals(World.OVERWORLD) && !world.getRegistryKey().equals(World.NETHER)) {
            return "NULL portal clusters can only be formed in the Overworld or Nether.";
        }
        long until = manualCooldowns.getOrDefault(owner.getUuid(), 0L);
        if (until > now) {
            long sec = (until - now + 19) / 20;
            return "Portal cluster is cooling down (" + sec + "s).";
        }
        int clamped = Math.max(1, Math.min(MAX_CLUSTER_PORTALS, requestedCount));
        preferredCount.put(owner.getUuid(), clamped);
        Cluster cluster = buildCluster(owner, clamped, now);
        if (cluster == null) {
            return "No clear, safe ground nearby to form a NULL portal cluster.";
        }
        manualCooldowns.put(owner.getUuid(), now + MANUAL_COOLDOWN_TICKS);
        List<ServerPlayerEntity> distant = GuardManager.distantOrCrossWorldGuards(owner, 8.0);
        int arrived = channelGuardsThroughCluster(owner, cluster, distant);
        return "Formed NULL portal cluster (" + cluster.portals().size() + " portals); "
            + arrived + " guard(s) deployed through the cluster.";
    }

    public static String manualCluster(ServerPlayerEntity owner, long now) {
        return manualCluster(owner, desiredCount(owner.getUuid()), now);
    }

    /** Spoke-style portal army wave: surrounds the area with portals and marches the entire active squad out of them. */
    public static String portalWave(ServerPlayerEntity owner, long now) {
        if (owner.isSpectator() || !owner.isAlive()) return "Cannot trigger a portal wave while dead or in spectator mode.";
        ServerWorld world = owner.getEntityWorld();
        if (!world.getRegistryKey().equals(World.OVERWORLD) && !world.getRegistryKey().equals(World.NETHER)) {
            return "NULL portal waves can only be formed in the Overworld or Nether.";
        }
        long until = manualCooldowns.getOrDefault(owner.getUuid(), 0L);
        if (until > now) {
            long sec = (until - now + 19) / 20;
            return "Portal cluster is cooling down (" + sec + "s).";
        }
        int desired = Math.max(DEFAULT_CLUSTER_PORTALS, desiredCount(owner.getUuid()));
        Cluster cluster = findNearbyIntactCluster(owner.getUuid(), world, owner.getBlockPos(), 20.0);
        if (cluster == null || cluster.portals().size() < Math.min(6, desired)) {
            cluster = buildCluster(owner, desired, now);
        }
        if (cluster == null) {
            return "No clear, safe ground nearby to form a NULL portal wave.";
        }
        manualCooldowns.put(owner.getUuid(), now + MANUAL_COOLDOWN_TICKS);
        List<ServerPlayerEntity> allActive = GuardManager.distantOrCrossWorldGuards(owner, 0.0);
        int arrived = channelGuardsThroughCluster(owner, cluster, allActive);
        return "Unleashed NULL portal wave (" + cluster.portals().size() + " portals); "
            + arrived + " guard(s) emerged around you.";
    }

    public static String status(ServerPlayerEntity owner, long now) {
        List<Cluster> list = clusters.getOrDefault(owner.getUuid(), List.of());
        int intactPortals = 0;
        for (Cluster c : list) {
            for (PortalFrame f : c.portals()) if (f.intact(c.world())) intactPortals++;
        }
        long cd = (Math.max(0L, autoCooldowns.getOrDefault(owner.getUuid(), 0L) - now) + 19) / 20;
        return "NULL portals: " + list.size() + " cluster(s) (" + intactPortals + " active portals), target size "
            + desiredCount(owner.getUuid()) + ", auto-cluster "
            + (isAutoEnabled(owner.getUuid()) ? "on" : "off") + ", combat cooldown " + cd + "s.";
    }

    public static String clear(ServerPlayerEntity owner) {
        List<Cluster> removed = clusters.remove(owner.getUuid());
        if (removed == null || removed.isEmpty()) return "You have no active NULL portal clusters to clear.";
        int blocks = 0;
        for (Cluster c : removed) blocks += removeClusterBlocks(c);
        LOG.info("Cleared {} NULL portal cluster(s) ({} blocks) for {}",
            removed.size(), blocks, owner.getGameProfile().name());
        return "Cleared " + removed.size() + " NULL portal cluster(s) (" + blocks + " blocks restored).";
    }

    private static int channelGuardsThroughCluster(
            ServerPlayerEntity owner, Cluster cluster, List<ServerPlayerEntity> bots) {
        if (cluster.portals().isEmpty() || bots.isEmpty()) return 0;
        int count = 0;
        for (int i = 0; i < bots.size(); i++) {
            ServerPlayerEntity bot = bots.get(i);
            PortalFrame portal = cluster.portals().get(i % cluster.portals().size());
            TeleportTarget target = new TeleportTarget(
                cluster.world(), portal.emergePos(), Vec3d.ZERO, portal.emergeYaw(), 0.0f,
                TeleportTarget.ADD_PORTAL_CHUNK_TICKET);
            ServerPlayerEntity moved = GuardManager.supplyAuthorizedTeleport(() -> bot.teleportTo(target));
            if (moved != null) {
                moved.setPortalCooldown(60);
                portalWalkStart.remove(moved.getGameProfile().name());
                cluster.world().spawnParticles(
                    ParticleTypes.PORTAL,
                    portal.emergePos().x, portal.emergePos().y + 1.1, portal.emergePos().z,
                    20, 0.35, 0.85, 0.35, 0.22);
                count++;
                LOG.info("Guard {} reinforced {} through portal cluster at {}",
                    moved.getGameProfile().name(), owner.getGameProfile().name(), portal.base().toShortString());
            }
        }
        if (count > 0) {
            cluster.world().playSound(null, cluster.center(),
                SoundEvents.BLOCK_PORTAL_TRAVEL, SoundCategory.PLAYERS, 0.9f, 1.0f);
        }
        return count;
    }

    private static Cluster buildCluster(ServerPlayerEntity owner, int desiredPortals, long now) {
        ServerWorld world = owner.getEntityWorld();
        BlockPos origin = owner.getBlockPos();
        int totalGlobal = clusters.values().stream().mapToInt(List::size).sum();
        if (totalGlobal >= MAX_GLOBAL_CLUSTERS) {
            evictOldestGlobalCluster();
        }
        List<Cluster> mine = clusters.computeIfAbsent(owner.getUuid(), k -> new ArrayList<>());
        while (mine.size() >= MAX_CLUSTERS_PER_OWNER) {
            removeClusterBlocks(mine.remove(0));
        }

        List<PortalFrame> built = new ArrayList<>();
        // Yaw=0 looks +Z (south), yaw=90 looks -X (west): forward vector is (-sin(yaw), cos(yaw)).
        double forwardAngle = Math.atan2(Math.cos(Math.toRadians(owner.getYaw())), -Math.sin(Math.toRadians(owner.getYaw())));
        int[][] ringBands = { { 6, 9, 8 }, { 10, 14, 12 }, { 15, 20, 16 } };
        for (int bandIdx = 0; bandIdx < ringBands.length && built.size() < desiredPortals; bandIdx++) {
            int rMin = ringBands[bandIdx][0];
            int rMax = ringBands[bandIdx][1];
            int rays = ringBands[bandIdx][2];
            double phase = bandIdx * (Math.PI / rays);
            for (int step = 0; step < rays && built.size() < desiredPortals; step++) {
                // Alternate left/right from forward facing so portals fan out dramatically in front first, then surround.
                int signedStep = (step == 0) ? 0 : ((step % 2 == 1) ? (step + 1) / 2 : -(step / 2));
                double angle = forwardAngle + phase + signedStep * (2.0 * Math.PI / rays);
                PortalFrame placed = tryPlaceAlongRay(world, origin, angle, rMin, rMax, built);
                if (placed != null) built.add(placed);
            }
        }
        if (built.isEmpty()) return null;

        world.playSound(null, origin, SoundEvents.BLOCK_PORTAL_TRIGGER, SoundCategory.BLOCKS, 1.1f, 0.95f);
        world.playSound(null, origin, SoundEvents.BLOCK_RESPAWN_ANCHOR_CHARGE, SoundCategory.BLOCKS, 1.0f, 0.75f);
        Cluster cluster = new Cluster(owner.getUuid(), world, origin, built, now);
        mine.add(cluster);
        LOG.info("Created NULL portal cluster ({} portals) for {} at {}",
            built.size(), owner.getGameProfile().name(), origin.toShortString());
        return cluster;
    }

    private static PortalFrame tryPlaceAlongRay(
            ServerWorld world, BlockPos ownerPos, double angle, int rMin, int rMax, List<PortalFrame> existing) {
        double cos = Math.cos(angle);
        double sin = Math.sin(angle);
        boolean xAligned = Math.abs(cos) >= Math.abs(sin);
        Direction widthDir = xAligned ? Direction.SOUTH : Direction.EAST;
        Direction frontDir = xAligned
            ? (cos > 0 ? Direction.WEST : Direction.EAST)
            : (sin > 0 ? Direction.NORTH : Direction.SOUTH);

        int[] dyOrder = { 0, 1, -1, 2, -2, 3, -3, 4, -4 };
        for (int radius = rMin; radius <= rMax; radius++) {
            int cx = ownerPos.getX() + (int) Math.round(cos * radius);
            int cz = ownerPos.getZ() + (int) Math.round(sin * radius);
            for (int dy : dyOrder) {
                BlockPos base = new BlockPos(cx, ownerPos.getY() + dy, cz)
                    .offset(widthDir.getOpposite(), 1);
                if (!farEnoughFromExisting(base, existing)) continue;
                PortalFrame frame = tryBuildFrame(world, base, widthDir, frontDir);
                if (frame != null) return frame;
            }
        }
        return null;
    }

    private static boolean farEnoughFromExisting(BlockPos candidate, List<PortalFrame> existing) {
        for (PortalFrame other : existing) {
            if (other.base().getSquaredDistance(candidate) < 20.0) return false;
        }
        return true;
    }

    private static PortalFrame tryBuildFrame(
            ServerWorld world, BlockPos base, Direction widthDir, Direction frontDir) {
        List<BlockPos> framePositions = new ArrayList<>(18);
        List<BlockPos> portalPositions = new ArrayList<>(6);
        int directSolidFloors = 0;
        for (int w = 0; w < 4; w++) {
            BlockPos floor = base.offset(widthDir, w).down();
            if (!world.isChunkLoaded(floor)) return null;
            if (world.getBlockState(floor).isSolidBlock(world, floor)) {
                directSolidFloors++;
            } else {
                // Bridge 1-2 block natural slope dips with removable obsidian foundation.
                boolean bridged = false;
                List<BlockPos> pillar = new ArrayList<>(2);
                for (int depth = 1; depth <= 2; depth++) {
                    BlockPos stepDown = base.offset(widthDir, w).down(depth);
                    if (!world.isChunkLoaded(stepDown) || world.isOutOfHeightLimit(stepDown)
                            || world.getBlockEntity(stepDown) != null) {
                        return null;
                    }
                    BlockState st = world.getBlockState(stepDown);
                    if (st.isSolidBlock(world, stepDown)) {
                        bridged = true;
                        break;
                    }
                    if (!st.isAir() && !st.isReplaceable()) return null;
                    pillar.add(stepDown);
                }
                if (!bridged) {
                    BlockPos belowTwo = base.offset(widthDir, w).down(3);
                    if (!world.isChunkLoaded(belowTwo) || !world.getBlockState(belowTwo).isSolidBlock(world, belowTwo)) {
                        return null;
                    }
                }
                framePositions.addAll(pillar);
            }
            for (int h = 0; h < 5; h++) {
                BlockPos pos = base.offset(widthDir, w).up(h);
                if (world.isOutOfHeightLimit(pos) || !world.getWorldBorder().contains(pos)
                        || !world.isChunkLoaded(pos) || world.getBlockEntity(pos) != null) {
                    return null;
                }
                BlockState state = world.getBlockState(pos);
                if (!state.isAir() && !state.isReplaceable()) return null;
                if (w == 0 || w == 3 || h == 0 || h == 4) framePositions.add(pos);
                else portalPositions.add(pos);
            }
        }
        if (directSolidFloors < 2) return null;

        // Verify step-out space in front of the portal so emerging guards do not suffocate.
        BlockPos emergeBlock = base.offset(widthDir, 1).offset(frontDir, 1);
        BlockPos emergeFloor = emergeBlock.down();
        if (!world.isChunkLoaded(emergeBlock) || !isPassable(world, emergeBlock) || !isPassable(world, emergeBlock.up())) {
            return null;
        }
        if (!world.getBlockState(emergeFloor).isSolidBlock(world, emergeFloor)) {
            BlockPos belowFloor = emergeFloor.down();
            if (!world.isChunkLoaded(belowFloor) || !world.getBlockState(belowFloor).isSolidBlock(world, belowFloor)
                    || !isPassable(world, emergeFloor) || world.getBlockEntity(emergeFloor) != null) {
                return null;
            }
            framePositions.add(emergeFloor);
        }

        BlockPos cornerA = base;
        BlockPos cornerB = base.offset(widthDir, 3).up(4);
        Box box = new Box(
            Math.min(cornerA.getX(), cornerB.getX()), cornerA.getY(), Math.min(cornerA.getZ(), cornerB.getZ()),
            Math.max(cornerA.getX(), cornerB.getX()) + 1, cornerB.getY() + 1, Math.max(cornerA.getZ(), cornerB.getZ()) + 1);
        if (!world.getOtherEntities(null, box, e -> e instanceof ServerPlayerEntity).isEmpty()) {
            return null;
        }

        BlockState obsidian = Blocks.OBSIDIAN.getDefaultState();
        for (BlockPos pos : framePositions) {
            world.setBlockState(pos, obsidian, Block.NOTIFY_LISTENERS);
        }
        BlockState portal = Blocks.NETHER_PORTAL.getDefaultState()
            .with(NetherPortalBlock.AXIS, widthDir.getAxis());
        for (BlockPos pos : portalPositions) {
            world.setBlockState(pos, portal, Block.NOTIFY_LISTENERS | Block.FORCE_STATE);
        }
        Vec3d center = Vec3d.ofCenter(base.offset(widthDir, 1).up(2));
        world.spawnParticles(ParticleTypes.REVERSE_PORTAL, center.x, center.y, center.z, 18, 0.5, 1.1, 0.5, 0.08);
        Vec3d emergePos = new Vec3d(
            emergeBlock.getX() + 0.5 + widthDir.getOffsetX() * 0.5,
            emergeBlock.getY(),
            emergeBlock.getZ() + 0.5 + widthDir.getOffsetZ() * 0.5);
        return new PortalFrame(base, emergePos, frontDir.getPositiveHorizontalDegrees(), portalPositions, framePositions);
    }

    private static int removeClusterBlocks(Cluster cluster) {
        int removed = 0;
        ServerWorld world = cluster.world();
        BlockState air = Blocks.AIR.getDefaultState();
        for (PortalFrame frame : cluster.portals()) {
            for (BlockPos p : frame.portalBlocks()) {
                if (world.isChunkLoaded(p) && world.getBlockState(p).isOf(Blocks.NETHER_PORTAL)) {
                    if (world.setBlockState(p, air, Block.NOTIFY_LISTENERS | Block.FORCE_STATE | Block.SKIP_DROPS)) removed++;
                }
            }
            for (BlockPos p : frame.frameBlocks()) {
                if (world.isChunkLoaded(p) && world.getBlockState(p).isOf(Blocks.OBSIDIAN)) {
                    if (world.setBlockState(p, air, Block.NOTIFY_ALL | Block.SKIP_DROPS)) removed++;
                }
            }
        }
        return removed;
    }

    private static void evictOldestGlobalCluster() {
        UUID oldestOwner = null;
        long oldestTime = Long.MAX_VALUE;
        for (var entry : clusters.entrySet()) {
            if (!entry.getValue().isEmpty() && entry.getValue().get(0).createdAt() < oldestTime) {
                oldestTime = entry.getValue().get(0).createdAt();
                oldestOwner = entry.getKey();
            }
        }
        if (oldestOwner != null) {
            List<Cluster> list = clusters.get(oldestOwner);
            removeClusterBlocks(list.remove(0));
            if (list.isEmpty()) clusters.remove(oldestOwner);
        }
    }

    private static Cluster findNearbyIntactCluster(UUID owner, ServerWorld world, BlockPos pos, double range) {
        List<Cluster> list = clusters.get(owner);
        if (list == null) return null;
        double maxSq = range * range;
        for (int i = list.size() - 1; i >= 0; i--) {
            Cluster c = list.get(i);
            if (c.world() == world && c.center().getSquaredDistance(pos) <= maxSq) {
                for (PortalFrame f : c.portals()) {
                    if (f.intact(world)) return c;
                }
            }
        }
        return null;
    }

    private static BlockPos findNearestPortalBlock(ServerWorld world, BlockPos origin, int hRadius, int vRadius) {
        BlockPos best = null;
        double bestSq = Double.MAX_VALUE;
        for (int dy = -vRadius; dy <= vRadius; dy++) {
            for (int dx = -hRadius; dx <= hRadius; dx++) {
                for (int dz = -hRadius; dz <= hRadius; dz++) {
                    BlockPos p = origin.add(dx, dy, dz);
                    if (!world.isChunkLoaded(p)) continue;
                    if (world.getBlockState(p).isOf(Blocks.NETHER_PORTAL)) {
                        double d = origin.getSquaredDistance(p);
                        if (d < bestSq) { bestSq = d; best = p.toImmutable(); }
                    }
                }
            }
        }
        return best;
    }

    private static Vec3d findSafeStandNear(ServerWorld world, BlockPos center, int radius) {
        for (int r = 1; r <= radius; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.abs(dx) != r && Math.abs(dz) != r) continue;
                    for (int dy : new int[]{ 0, 1, -1, 2, -2 }) {
                        BlockPos p = center.add(dx, dy, dz);
                        if (world.isChunkLoaded(p)
                                && world.getBlockState(p.down()).isSolidBlock(world, p.down())
                                && isPassable(world, p) && isPassable(world, p.up())) {
                            return Vec3d.ofBottomCenter(p);
                        }
                    }
                }
            }
        }
        return null;
    }

    private static boolean isPassable(ServerWorld world, BlockPos pos) {
        BlockState state = world.getBlockState(pos);
        return state.isAir() || (state.isReplaceable() && !state.isOf(Blocks.LAVA));
    }

    static void stop() {
        clusters.clear();
        ownerPortals.clear();
        lastDimension.clear();
        lastPosition.clear();
        autoCooldowns.clear();
        manualCooldowns.clear();
        autoCluster.clear();
        preferredCount.clear();
        portalWalkStart.clear();
    }
}
