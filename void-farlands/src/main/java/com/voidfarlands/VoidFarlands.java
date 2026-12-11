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
import java.util.concurrent.ConcurrentHashMap;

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
    private final ArrayDeque<Pending> pending = new ArrayDeque<>();
    private record Pending(ServerLevel level, LevelChunk chunk) {}
    public static Identifier id(String path) { return Identifier.fromNamespaceAndPath("voidfarlands",path); }

    @Override public void onInitialize() {
        CONFIG = ModConfig.load();
        ServerChunkEvents.CHUNK_GENERATE.register((world,chunk) -> {
            if (gate(world,chunk.getPos().getMinBlockX(),chunk.getPos().getMinBlockZ())) pending.add(new Pending(world,chunk));
        });
        ServerTickEvents.END_SERVER_TICK.register(this::tick);
        ServerPlayConnectionEvents.DISCONNECT.register((handler,server) -> {
            UUID id=handler.player.getUUID(); falling.remove(id); cooldown.remove(id); listedState.remove(id);
        });
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity,source,amount) -> {
            if (!(entity instanceof ServerPlayer p) || !source.is(DamageTypes.FELL_OUT_OF_WORLD)) return true;
            return cooldown.getOrDefault(p.getUUID(),0L) <= p.level().getGameTime();
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            pending.clear(); listedState.clear(); falling.clear(); cooldown.clear(); INVISIBLE=Set.of();
        });
        LOG.info("Void Farlands ready. Vanilla clients supported. Enable /gamerule voidfarlands:unstable_generation true to activate distant Nether roof content.");
    }
    private static boolean gate(ServerLevel level,long x,long z) {
        return FarlandsGate.active(CONFIG.requireUnstableGeneration,CONFIG.unstableGenerationEnabled,
            level.getGameRules().get(UNSTABLE),level.dimension().equals(Level.NETHER),x,z);
    }
    private void tick(MinecraftServer server) {
        // Bounded world-edit budget, always re-check config/rule immediately before placement.
        for (int i=0;i<2 && !pending.isEmpty();i++) {
            Pending p=pending.removeFirst();
            if (p.level.hasChunk(p.chunk.getPos().x,p.chunk.getPos().z)) decorate(p.level,p.chunk);
        }
        Set<UUID> invisible=new HashSet<>();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            UUID uuid=p.getUUID();
            boolean hidden=CONFIG.hideInvisibleFromTab && p.isInvisible();
            if (p.isInvisible() && CONFIG.invisibleVoiceEnabled) invisible.add(uuid);
            Boolean previous=listedState.put(uuid,hidden);
            if (previous==null || previous!=hidden) {
                server.getPlayerList().broadcastAll(new ClientboundPlayerInfoUpdatePacket(ClientboundPlayerInfoUpdatePacket.Action.UPDATE_LISTED,p));
            }
            if (!p.isAlive() || p.isSpectator()) { falling.remove(uuid); continue; }
            transition(server,p);
            if (CONFIG.anomaliesEnabled && p.getY()>=128 && p.tickCount%100==0 && gate(p.level(),p.blockPosition().getX(),p.blockPosition().getZ())) anomaly(p);
        }
        INVISIBLE=Set.copyOf(invisible);
    }
    private static void decorate(ServerLevel world,LevelChunk chunk) {
        int x=chunk.getPos().getMinBlockX(), z=chunk.getPos().getMinBlockZ();
        if (!gate(world,x,z) || Boolean.TRUE.equals(chunk.getAttached(GENERATED))) return;
        chunk.setAttached(GENERATED,true);
        RandomSource random=RandomSource.create(world.getSeed() ^ ((long)x*341873128712L) ^ ((long)z*132897987541L));
        if (random.nextInt(CONFIG.structureChance)!=0) return;
        String name=random.nextInt(5)==0 ? "farlands_monolith" : "farlands_spire";
        // Templates are at most 15x15 and anchored at +0, never access an adjacent unloaded chunk.
        if (place(world,name,new BlockPos(x,128,z))) LOG.debug("Placed {} at {},128,{}",name,x,z);
    }
    public static boolean place(ServerLevel world,String name,BlockPos pos) {
        var template=world.getStructureManager().get(id(name));
        if (template.isEmpty()) { LOG.error("Missing structure template {}",name); return false; }
        return template.get().placeInWorld(world,pos,pos,new StructurePlaceSettings().setIgnoreEntities(true),world.random,2);
    }
    private void transition(MinecraftServer server,ServerPlayer p) {
        UUID uuid=p.getUUID(); long now=p.level().getGameTime();
        if (!CONFIG.underEndEnabled || !p.level().dimension().equals(Level.END) || p.getY()>=0 || cooldown.getOrDefault(uuid,0L)>now) { falling.remove(uuid); return; }
        ServerLevel target=server.getLevel(UNDER_END);
        if (target==null) { LOG.error("Under-End dimension is unavailable; check datapacks"); return; }
        int ticks=falling.merge(uuid,1,Integer::sum);
        // Vanilla doesn't normally hurt at y=-1. Apply real void damage on each of two ticks.
        // Four health per tick matches a vanilla void hit; fragile players may die normally.
        p.invulnerableTime=0;
        float before=p.getHealth();
        boolean accepted=p.hurtServer(p.level(),p.damageSources().fellOutOfWorld(),4.0F);
        LOG.info("END_VOID_TICK {} tick={} accepted={} healthBefore={} healthAfter={}",p.getName().getString(),ticks,accepted,before,p.getHealth());
        if (!p.isAlive() || ticks<2) return;
        BlockPos arrival=arrival(target,p.blockPosition().getX(),p.blockPosition().getZ());
        cooldown.put(uuid,now+CONFIG.transitionCooldownTicks);
        falling.remove(uuid);
        p.stopRiding(); p.fallDistance=0; p.setDeltaMovement(Vec3.ZERO);
        p.teleportTo(target,arrival.getX()+0.5,arrival.getY(),arrival.getZ()+0.5,Set.of(),p.getYRot(),p.getXRot(),true);
        p.fallDistance=0; p.setDeltaMovement(Vec3.ZERO);
        LOG.info("UNDER_END_TRANSITION {} after {} void ticks (conceptual offset -600)",p.getName().getString(),ticks);
    }
    private static BlockPos arrival(ServerLevel world,int x,int z) {
        // Personal 9x9 platform, built only at an empty high-altitude arrival site.
        x=Math.clamp(x,-29_999_968,29_999_968); z=Math.clamp(z,-29_999_968,29_999_968);
        BlockPos pos=new BlockPos(x,180,z);
        // Generate all involved chunks first to avoid recursive worldgen while editing.
        for(int cx=(x-4)>>4;cx<=((x+4)>>4);cx++) for(int cz=(z-4)>>4;cz<=((z+4)>>4);cz++) world.getChunk(cx,cz);
        for(int dx=-4;dx<=4;dx++) for(int dz=-4;dz<=4;dz++) {
            world.setBlock(pos.offset(dx,-1,dz),(Math.abs(dx)==4||Math.abs(dz)==4 ? Blocks.OBSIDIAN : Blocks.END_STONE).defaultBlockState(),2);
            for(int dy=0;dy<4;dy++) world.setBlock(pos.offset(dx,dy,dz),Blocks.AIR.defaultBlockState(),2);
        }
        return pos;
    }
    private static void anomaly(ServerPlayer p) {
        ServerLevel world=p.level(); var r=world.random;
        world.sendParticles(ParticleTypes.PORTAL,p.getX(),p.getY()+1,p.getZ(),36,1.4,1.2,1.4,0.15);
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
