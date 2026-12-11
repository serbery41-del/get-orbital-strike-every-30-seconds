package com.voidfarlands;

import com.mojang.serialization.Codec;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.attachment.v1.*;
import net.fabricmc.fabric.api.event.lifecycle.v1.*;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.gamerule.v1.GameRuleBuilder;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.*;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.gamerules.GameRule;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

public final class VoidFarlands implements ModInitializer {
    public static final Logger LOG = LoggerFactory.getLogger("VoidFarlands");
    public static ModConfig CONFIG;
    public static final ResourceKey<Level> UNDER_END = ResourceKey.create(Registries.DIMENSION, id("under_end"));
    public static final GameRule<Boolean> UNSTABLE = GameRuleBuilder.forBoolean(false).buildAndRegister(id("unstable_generation"));
    private static final AttachmentType<Boolean> GENERATED = AttachmentRegistry.createPersistent(id("roof_generated"), Codec.BOOL);
    // Voice networking must never read Minecraft entities off-thread.
    public static volatile Set<UUID> INVISIBLE = Set.of();
    private final Map<UUID,Boolean> listedState = new HashMap<>();
    private final Map<UUID,Integer> falling = new HashMap<>();
    private final Map<UUID,Long> cooldown = new HashMap<>();
    private final ArrayDeque<RoofJob> pending = new ArrayDeque<>();
    private final Map<UUID,Arrival> arrivals = new HashMap<>();
    private int platformsThisTick;
    private UUID applyingVoidHit;
    private final Set<UUID> invisibleScratch=new HashSet<>();
    private static final class RoofJob {
        final ServerLevel level;
        final int x,z;
        final String template;
        int layer;
        RoofJob(ServerLevel level,int x,int z,String template) {
            this.level=level; this.x=x; this.z=z; this.template=template;
        }
    }
    private record Arrival(BlockPos pos,CompletableFuture<?> ready) {}
    public static Identifier id(String path) { return Identifier.fromNamespaceAndPath("voidfarlands",path); }

    @Override public void onInitialize() {
        CONFIG = ModConfig.load();
        CapitalFeature.init();
        PearlReturn.init();
        RuinEncounters.init();
        ServerChunkEvents.CHUNK_GENERATE.register((world,chunk) -> {
            enqueueRoof(world,chunk);
        });
        ServerTickEvents.END_SERVER_TICK.register(this::tick);
        ServerPlayConnectionEvents.DISCONNECT.register((handler,server) -> {
            UUID id=handler.player.getUUID(); falling.remove(id); cooldown.remove(id); listedState.remove(id); arrivals.remove(id);
        });
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity,source,amount) -> {
            if (!(entity instanceof ServerPlayer p) || !source.is(DamageTypes.FELL_OUT_OF_WORLD)) return true;
            if (p.getUUID().equals(applyingVoidHit)) return true;
            // Suppress vanilla void hits BETWEEN the two scheduled hits, not combat damage.
            return !falling.containsKey(p.getUUID()) && !arrivals.containsKey(p.getUUID())
                && cooldown.getOrDefault(p.getUUID(),0L) <= p.level().getGameTime();
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            pending.clear(); listedState.clear(); falling.clear(); cooldown.clear(); arrivals.clear(); INVISIBLE=Set.of();
        });
        LOG.info("Void Farlands ready. Vanilla clients supported. Enable /gamerule voidfarlands:unstable_generation true to activate distant Nether roof content.");
    }
    private static boolean gate(ServerLevel level,long x,long z) {
        // Almost all generated chunks are irrelevant: reject before querying game rules.
        return level.dimension().equals(Level.NETHER) && FarlandsGate.far(x,z)
            && CONFIG.requireUnstableGeneration && CONFIG.unstableGenerationEnabled
            && level.getGameRules().get(UNSTABLE);
    }
    private void tick(MinecraftServer server) {
        platformsThisTick=0;
        // A layer contains at most 15*15 blocks. Never place entire towers in one tick.
        long deadline=System.nanoTime()+(long)(CONFIG.roofBudgetMillis*1_000_000);
        for (int i=0;i<CONFIG.roofLayersPerTick && !pending.isEmpty() && System.nanoTime()<deadline;i++) {
            RoofJob job=pending.removeFirst();
            if (placeRoofLayer(job)) pending.addLast(job);
        }
        Set<UUID> invisible=invisibleScratch;
        invisible.clear();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            UUID uuid=p.getUUID();
            boolean hidden=CONFIG.hideInvisibleFromTab && p.isInvisible();
            if (p.isInvisible() && CONFIG.invisibleVoiceEnabled) invisible.add(uuid);
            Boolean previous=listedState.put(uuid,hidden);
            if (previous==null || previous!=hidden) {
                server.getPlayerList().broadcastAll(new ClientboundPlayerInfoUpdatePacket(ClientboundPlayerInfoUpdatePacket.Action.UPDATE_LISTED,p));
            }
            if (!p.isAlive() || p.isSpectator()) { falling.remove(uuid); arrivals.remove(uuid); continue; }
            transition(server,p);
            if (CONFIG.anomaliesEnabled && p.getY()>=128 && Math.floorMod(p.tickCount+p.getId(),200)==0 && gate(p.level(),p.blockPosition().getX(),p.blockPosition().getZ())) anomaly(p);
        }
        if (!invisible.equals(INVISIBLE)) INVISIBLE=Set.copyOf(invisible);
    }
    private void enqueueRoof(ServerLevel world,LevelChunk chunk) {
        int x=chunk.getPos().getMinBlockX(), z=chunk.getPos().getMinBlockZ();
        if (!gate(world,x,z) || Boolean.TRUE.equals(chunk.getAttached(GENERATED))) return;
        RandomSource random=RandomSource.create(world.getSeed() ^ ((long)x*341873128712L) ^ ((long)z*132897987541L));
        // Roll before queueing: ordinary chunks consume no queue entries or attachment writes.
        if (random.nextInt(CONFIG.structureChance)!=0 || pending.size()>=CONFIG.maxPendingRoofStructures) return;
        pending.addLast(new RoofJob(world,x,z,(random.nextBoolean() ? "farlands_monolith" : "farlands_spire")+new String[]{"","_fractured","_arcane"}[random.nextInt(3)]));
    }
    private boolean placeRoofLayer(RoofJob job) {
        if (!gate(job.level,job.x,job.z)) return false;
        // Non-loading lookup: never retain a chunk or synchronously regenerate an unloaded one.
        LevelChunk chunk=job.level.getChunkSource().getChunkNow(job.x>>4,job.z>>4);
        if (chunk==null) return false;
        if (job.layer==0) {
            if (Boolean.TRUE.equals(chunk.getAttached(GENERATED))) return false;
            chunk.setAttached(GENERATED,true);
        }
        var template=job.level.getStructureManager().get(id(job.template));
        if (template.isEmpty()) return false;
        int y=128+job.layer;
        var settings=new StructurePlaceSettings().setIgnoreEntities(true).setKnownShape(true)
            .setBoundingBox(new BoundingBox(job.x,y,job.z,job.x+14,y,job.z+14));
        BlockPos origin=new BlockPos(job.x,128,job.z);
        // Imported roof block states include authored stairs/walls. No redstone, liquids or spawners.
        // Keep their explicit shapes rather than reconciling thousands of neighbors.
        template.get().placeInWorld(job.level,origin,origin,settings,job.level.random,2 | 16);
        if(++job.layer<template.get().getSize().getY()) return true;
        // Persist the completed roof bounding box so defenders can be discovered after reload.
        chunk.setAttached(RuinEncounters.ROOF_HEIGHT,template.get().getSize().getY());
        RuinEncounters.discoverRoof(job.level,chunk);
        return false;
    }
    public static boolean place(ServerLevel world,String name,BlockPos pos) {
        var template=world.getStructureManager().get(id(name));
        if (template.isEmpty()) { LOG.error("Missing structure template {}",name); return false; }
        return template.get().placeInWorld(world,pos,pos,new StructurePlaceSettings().setIgnoreEntities(true),world.random,2);
    }
    private void transition(MinecraftServer server,ServerPlayer p) {
        UUID uuid=p.getUUID(); long now=p.level().getGameTime();
        if (!CONFIG.underEndEnabled || !p.level().dimension().equals(Level.END) || p.getY()>=0 || cooldown.getOrDefault(uuid,0L)>now) {
            falling.remove(uuid); arrivals.remove(uuid); return;
        }
        ServerLevel target=server.getLevel(UNDER_END);
        if (target==null) { LOG.error("Under-End dimension is unavailable; check datapacks"); return; }
        Arrival request=arrivals.get(uuid);
        if (request==null) {
            int elapsed=falling.merge(uuid,1,Integer::sum);
            if (!VoidHitSchedule.shouldHit(elapsed,CONFIG.voidDamageIntervalTicks)) {
                holdFall(p); return;
            }
            int hit=elapsed==1 ? 1 : 2;
            p.invulnerableTime=0;
            float before=p.getHealth();
            boolean accepted;
            applyingVoidHit=uuid;
            try { accepted=p.hurtServer(p.level(),p.damageSources().fellOutOfWorld(),4.0F); }
            finally { applyingVoidHit=null; }
            if (Boolean.getBoolean("voidfarlands.diagnostics"))
                LOG.info("END_VOID_TICK {} tick={} accepted={} healthBefore={} healthAfter={} elapsedTicks={}",p.getName().getString(),hit,accepted,before,p.getHealth(),elapsed);
            if (!p.isAlive()) return;
            if (hit<2) { holdFall(p); return; }
            BlockPos pos=new BlockPos(Math.clamp(p.blockPosition().getX(),-29_999_968,29_999_968),180,
                Math.clamp(p.blockPosition().getZ(),-29_999_968,29_999_968));
            if (Boolean.getBoolean("voidfarlands.diagnostics"))
                LOG.info("UNDER_END_DESTINATION cold={}",!arrivalChunksLoaded(target,pos));
            List<CompletableFuture<?>> futures=new ArrayList<>(4);
            for(int cx=(pos.getX()-4)>>4;cx<=((pos.getX()+4)>>4);cx++)
                for(int cz=(pos.getZ()-4)>>4;cz<=((pos.getZ()+4)>>4);cz++)
                    futures.add(target.getChunkSource().getChunkFuture(cx,cz,ChunkStatus.FULL,true));
            request=new Arrival(pos,CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)));
            arrivals.put(uuid,request);
        }
        // Generating a destination must not block the server tick. Only poll, never join/get.
        p.fallDistance=0; p.setDeltaMovement(Vec3.ZERO);
        if (request.ready().isCompletedExceptionally()) {
            LOG.warn("Under-End chunk generation failed for {}; will retry",uuid);
            arrivals.remove(uuid); return;
        }
        if (!request.ready().isDone() || platformsThisTick>=1 || !arrivalChunksLoaded(target,request.pos())) {
            // Hold below the End while generation completes, with no additional void hits.
            holdFall(p);
            return;
        }
        platformsThisTick++;
        BlockPos arrival=arrival(target,request.pos());
        arrivals.remove(uuid);
        cooldown.put(uuid,now+CONFIG.transitionCooldownTicks);
        falling.remove(uuid);
        p.stopRiding(); p.fallDistance=0; p.setDeltaMovement(Vec3.ZERO);
        p.teleportTo(target,arrival.getX()+0.5,arrival.getY(),arrival.getZ()+0.5,Set.of(),p.getYRot(),p.getXRot(),true);
        p.fallDistance=0; p.setDeltaMovement(Vec3.ZERO);
        LOG.debug("UNDER_END_TRANSITION {} after 2 spaced void hits (conceptual offset -600)",p.getName().getString());
        if (Boolean.getBoolean("voidfarlands.diagnostics")) LOG.info("UNDER_END_TRANSITION {} after 2 spaced void hits",p.getName().getString());
    }
    private static void holdFall(ServerPlayer p) {
        p.fallDistance=0; p.setDeltaMovement(Vec3.ZERO);
        if (p.tickCount%10==0 || p.getY() < -8)
            p.teleportTo(p.level(),p.getX(),-1,p.getZ(),Set.of(),p.getYRot(),p.getXRot(),true);
    }
    private static boolean arrivalChunksLoaded(ServerLevel world,BlockPos pos) {
        for(int cx=(pos.getX()-4)>>4;cx<=((pos.getX()+4)>>4);cx++)
            for(int cz=(pos.getZ()-4)>>4;cz<=((pos.getZ()+4)>>4);cz++)
                if (world.getChunkSource().getChunkNow(cx,cz)==null) return false;
        return true;
    }
    private static BlockPos arrival(ServerLevel world,BlockPos pos) {
        // Only already-loaded chunks. Skip unchanged blocks, especially the 324 air cells.
        BlockPos.MutableBlockPos cursor=new BlockPos.MutableBlockPos();
        for(int dx=-4;dx<=4;dx++) for(int dz=-4;dz<=4;dz++) {
            cursor.setWithOffset(pos,dx,-1,dz);
            var state=(Math.abs(dx)==4||Math.abs(dz)==4 ? Blocks.OBSIDIAN : Blocks.END_STONE).defaultBlockState();
            if (world.getBlockState(cursor)!=state) world.setBlock(cursor,state,2 | 16);
            for(int dy=0;dy<4;dy++) {
                cursor.setWithOffset(pos,dx,dy,dz);
                if (!world.getBlockState(cursor).isAir()) world.setBlock(cursor,Blocks.AIR.defaultBlockState(),2 | 16);
            }
        }
        return pos;
    }
    private static void anomaly(ServerPlayer p) {
        ServerLevel world=p.level(); var r=world.random;
        world.sendParticles(ParticleTypes.PORTAL,p.getX(),p.getY()+1,p.getZ(),12,1.4,1.2,1.4,0.15);
        if (r.nextInt(4)!=0) return;
        switch(r.nextInt(3)) {
            case 0 -> p.addEffect(new MobEffectInstance(MobEffects.LEVITATION,30,0));
            case 1 -> p.addEffect(new MobEffectInstance(MobEffects.DARKNESS,50,0));
            default -> {
                double x=p.getX()+r.nextInt(5)-2,z=p.getZ()+r.nextInt(5)-2;
                BlockPos at=BlockPos.containing(x,p.getY(),z);
                if (world.hasChunkAt(at) && world.getBlockState(at.below()).isSolidRender() && world.getBlockState(at).isAir() && world.getBlockState(at.above()).isAir()) {
                    p.teleportTo(world,x,p.getY(),z,Set.of(),p.getYRot(),p.getXRot(),true);
                    p.fallDistance=0;
                }
            }
        }
    }
}
