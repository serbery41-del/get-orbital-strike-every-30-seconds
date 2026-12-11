package com.voidfarlands;

import java.util.*;
import com.mojang.serialization.Codec;
import net.fabricmc.fabric.api.attachment.v1.*;
import net.fabricmc.fabric.api.event.lifecycle.v1.*;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.core.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.*;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.*;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.LodestoneTracker;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/** Loaded-chunk encounter discovery only. No structure locator scans or forced chunk loads. */
public final class RuinEncounters {
    public static final AttachmentType<Integer> ROOF_HEIGHT=AttachmentRegistry.createPersistent(VoidFarlands.id("roof_height"),Codec.INT);
    private static final AttachmentType<List<String>> GUARDED=AttachmentRegistry.createPersistent(VoidFarlands.id("defended_ruins"),Codec.STRING.listOf());
    private static final Map<String,Encounter> known=new LinkedHashMap<>();
    private static final ArrayDeque<String> roundRobin=new ArrayDeque<>();
    private static final Set<UUID> loadedGuards=new HashSet<>();
    private static final Map<UUID,Encounter> fights=new HashMap<>();
    private static final Map<UUID,Long> compassCooldown=new HashMap<>();
    private static final class Encounter {
        final ServerLevel world;final int cx,cz;final String key;final BoundingBox box;
        final Set<UUID> guards=new HashSet<>();
        BlockPos reward;boolean playerKill;long nextAttempt;
        Encounter(ServerLevel world,int cx,int cz,String key,BoundingBox box) {
            this.world=world;this.cx=cx;this.cz=cz;this.key=key;this.box=box;
        }
        BlockPos center() { return new BlockPos((box.minX()+box.maxX())/2,(box.minY()+box.maxY())/2,(box.minZ()+box.maxZ())/2); }
    }
    private RuinEncounters() {}
    public static void init() {
        ServerChunkEvents.CHUNK_LOAD.register((world,chunk)->{
            if(world.dimension().equals(VoidFarlands.UNDER_END) && !(VoidFarlands.CONFIG.capitalEnabled && CapitalFeature.containsChunk(chunk.getPos().x,chunk.getPos().z))) {
                var registry=world.registryAccess().lookupOrThrow(Registries.STRUCTURE);
                chunk.getAllStarts().forEach((structure,start)->{
                    var id=registry.getKey(structure);
                    if(id!=null && id.getNamespace().equals("voidfarlands") && start.isValid())
                        discover(world,chunk,id.toString()+":"+chunk.getPos().toLong(),start.getBoundingBox());
                });
            }
            if(world.dimension().equals(VoidFarlands.UNDER_END) && VoidFarlands.CONFIG.capitalEnabled
                && CapitalFeature.containsChunk(chunk.getPos().x,chunk.getPos().z)) {
                // One reusable, capped encounter per purpose-built dungeon, not thousands of source mobs.
                for(int x=64;x<=1024;x+=160) for(int z=64;z<=1024;z+=160) {
                    int wx=CapitalFeature.MIN_X+x,wz=CapitalFeature.MIN_Z+z;
                    if((wx>>4)==chunk.getPos().x && (wz>>4)==chunk.getPos().z)
                        discover(world,chunk,"capital:"+wx+":"+wz,new BoundingBox(wx-6,39,wz-6,wx+6,47,wz+6));
                }
            }
            discoverRoof(world,chunk);
        });
        ServerChunkEvents.CHUNK_UNLOAD.register((world,chunk)->{
            var iterator=known.values().iterator();
            while(iterator.hasNext()) {
                var e=iterator.next();
                if(e.world==world && e.cx==chunk.getPos().x && e.cz==chunk.getPos().z) {
                    e.guards.forEach(fights::remove);iterator.remove();roundRobin.remove(e.key);
                }
            }
        });
        ServerEntityEvents.ENTITY_LOAD.register((entity,world)->{ if(entity.getTags().contains("voidfarlands_guard")) loadedGuards.add(entity.getUUID()); });
        ServerEntityEvents.ENTITY_UNLOAD.register((entity,world)->loadedGuards.remove(entity.getUUID()));
        ServerLivingEntityEvents.AFTER_DEATH.register((entity,source)->{
            loadedGuards.remove(entity.getUUID());
            Encounter e=fights.remove(entity.getUUID());
            if(e==null) return;
            e.guards.remove(entity.getUUID());
            if(source.getEntity() instanceof ServerPlayer) e.playerKill=true;
            if(e.guards.isEmpty() && e.reward!=null && e.playerKill) reward(e);
        });
        UseItemCallback.EVENT.register((player,world,hand)->{
            if(!(player instanceof ServerPlayer p) || p.isSpectator() || !VoidFarlands.CONFIG.ruinCompassEnabled
                || !world.dimension().equals(VoidFarlands.UNDER_END) || !p.getItemInHand(hand).is(Items.COMPASS)) return InteractionResult.PASS;
            long now=world.getGameTime();
            if(compassCooldown.getOrDefault(p.getUUID(),0L)>now) return InteractionResult.SUCCESS;
            compassCooldown.put(p.getUUID(),now+20);
            Encounter nearest=null;double distance=512.0*512;
            for(Encounter e:known.values()) if(e.world==world) {
                double d=e.center().distSqr(p.blockPosition());
                if(d<distance) { distance=d;nearest=e; }
            }
            if(nearest==null) p.displayClientMessage(Component.literal("No loaded ruin within 512 blocks. Explore farther."),true);
            else {
                p.getItemInHand(hand).set(DataComponents.LODESTONE_TRACKER,new LodestoneTracker(Optional.of(GlobalPos.of(world.dimension(),nearest.center())),false));
                p.displayClientMessage(Component.literal("Void Compass: ruin at "+nearest.center().getX()+", "+nearest.center().getZ()+" ("+(int)Math.sqrt(distance)+" blocks)"),true);
                if(Boolean.getBoolean("voidfarlands.diagnostics")) VoidFarlands.LOG.info("RUIN_COMPASS {}",nearest.key);
            }
            return InteractionResult.SUCCESS;
        });
        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.DISCONNECT.register((handler,server)->compassCooldown.remove(handler.player.getUUID()));
        ServerTickEvents.END_SERVER_TICK.register(server->{
            if(!VoidFarlands.CONFIG.defendersEnabled || known.isEmpty()) return;
            for(int i=0;i<4 && !roundRobin.isEmpty();i++) {
                String key=roundRobin.removeFirst();Encounter e=known.get(key);
                if(e==null) continue;
                roundRobin.addLast(key);
                if(tryDefend(e)) break; // At most one new encounter per tick.
            }
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server->{known.clear();roundRobin.clear();loadedGuards.clear();fights.clear();compassCooldown.clear();});
    }
    public static void discoverRoof(ServerLevel world,LevelChunk chunk) {
        Integer height=chunk.getAttached(ROOF_HEIGHT);
        if(!world.dimension().equals(Level.NETHER) || height==null) return;
        int x=chunk.getPos().getMinBlockX(),z=chunk.getPos().getMinBlockZ();
        discover(world,chunk,"roof:"+chunk.getPos().toLong(),new BoundingBox(x,128,z,x+14,128+height-1,z+14));
    }
    private static void discover(ServerLevel world,LevelChunk chunk,String key,BoundingBox box) {
        key=world.dimension()+"/"+key;
        if(known.containsKey(key) || known.size()>=512) return;
        var e=new Encounter(world,chunk.getPos().x,chunk.getPos().z,key,box);
        known.put(key,e);roundRobin.addLast(key);
    }
    private static boolean tryDefend(Encounter e) {
        if(e.world.getDifficulty()==Difficulty.PEACEFUL || loadedGuards.size()>=VoidFarlands.CONFIG.maxLoadedDefenders) return false;
        LevelChunk anchor=e.world.getChunkSource().getChunkNow(e.cx,e.cz);
        if(anchor==null) return false;
        List<String> done=anchor.getAttached(GUARDED);
        if(done!=null && done.contains(e.key)) return false;
        if(e.world.players().stream().noneMatch(p->p.isAlive() && !p.isSpectator() && p.blockPosition().distSqr(e.center())<64*64)) return false;
        if(e.nextAttempt>e.world.getGameTime()) return false;
        e.nextAttempt=e.world.getGameTime()+40;
        boolean surge=VoidFarlands.CONFIG.realitySurgesEnabled && Math.floorMod(e.key.hashCode(),VoidFarlands.CONFIG.realitySurgeChance)==0;
        int count=Math.min(3,VoidFarlands.CONFIG.defendersPerStructure+(surge?1:0));
        count=Math.min(count,VoidFarlands.CONFIG.maxLoadedDefenders-loadedGuards.size());
        List<BlockPos> positions=new ArrayList<>();
        for(int attempt=0;attempt<32 && positions.size()<count;attempt++) {
            int width=e.box.maxX()-e.box.minX()+1,depth=e.box.maxZ()-e.box.minZ()+1;
            int x=e.box.minX()+Math.floorMod(attempt*7+3,width),z=e.box.minZ()+Math.floorMod(attempt*11+5,depth);
            BlockPos found=findSurface(e,x,z);
            if(found!=null && positions.stream().noneMatch(p->p.distSqr(found)<9)) positions.add(found);
        }
        if(positions.isEmpty()) return false;
        for(BlockPos pos:positions) {
            EntityType<? extends Mob> type=e.world.dimension().equals(Level.NETHER)
                ? (e.world.random.nextBoolean()?EntityType.BLAZE:EntityType.SKELETON) : EntityType.SHULKER;
            Mob mob=type.spawn(e.world,pos,EntitySpawnReason.STRUCTURE);
            if(mob==null) continue;
            mob.setPersistenceRequired();mob.addTag("voidfarlands_guard");
            mob.setCustomName(Component.literal(surge?"Rift Sentinel":"Ruin Sentinel"));
            // ENTITY_LOAD precedes adding the tag, so also register here.
            loadedGuards.add(mob.getUUID());e.guards.add(mob.getUUID());
            if(surge) fights.put(mob.getUUID(),e);
        }
        if(e.guards.isEmpty()) return false;
        var updated=new ArrayList<>(done==null?List.<String>of():done);updated.add(e.key);anchor.setAttached(GUARDED,List.copyOf(updated));
        if(surge) {
            e.reward=positions.getFirst();
            for(var p:e.world.players()) if(p.blockPosition().distSqr(e.center())<64*64)
                p.displayClientMessage(Component.literal("Reality surge! Defeat the Rift Sentinels to reveal their cache."),false);
        }
        if(Boolean.getBoolean("voidfarlands.diagnostics")) VoidFarlands.LOG.info("RUIN_DEFENDERS count={} surge={} key={}",e.guards.size(),surge,e.key);
        return true;
    }
    private static BlockPos findSurface(Encounter e,int x,int z) {
        if(e.world.getChunkSource().getChunkNow(x>>4,z>>4)==null) return null;
        for(int y=e.box.maxY()+1;y>e.box.minY();y--) {
            var p=new BlockPos(x,y,z);
            if(e.world.getBlockState(p.below()).isSolidRender() && e.world.getBlockState(p).isAir() && e.world.getBlockState(p.above()).isAir()) return p;
        }
        return null;
    }
    private static void reward(Encounter e) {
        BlockPos pos=e.reward;
        if(e.world.getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4)==null || !e.world.getBlockState(pos).isAir()) return;
        e.world.setBlock(pos,Blocks.CHEST.defaultBlockState(),3);
        if(e.world.getBlockEntity(pos) instanceof ChestBlockEntity chest) {
            chest.setLootTable(ResourceKey.create(Registries.LOOT_TABLE,VoidFarlands.id("chests/reality_surge")),e.world.random.nextLong());
            if(Boolean.getBoolean("voidfarlands.diagnostics")) VoidFarlands.LOG.info("REALITY_SURGE_REWARD {}",pos);
        }
    }
}
