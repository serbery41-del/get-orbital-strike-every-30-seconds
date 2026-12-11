package com.voidfarlands;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.event.lifecycle.v1.*;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.*;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.Vec3;

/** Vanilla pearls are intercepted BEFORE their own void discard/impact handling. */
public final class PearlReturn {
    private record Request(CompletableFuture<?> ready,long started) {}
    private static final Map<UUID,Request> pending=new LinkedHashMap<>();
    private PearlReturn() {}
    public static void init() {
        ServerPlayConnectionEvents.DISCONNECT.register((handler,server)->pending.remove(handler.player.getUUID()));
        ServerLifecycleEvents.SERVER_STOPPED.register(server->pending.clear());
        ServerTickEvents.END_SERVER_TICK.register(server->{
            if(pending.isEmpty()) return;
            ServerLevel end=server.getLevel(Level.END);
            var iterator=pending.entrySet().iterator();
            while(iterator.hasNext()) {
                var entry=iterator.next(); var request=entry.getValue();
                ServerPlayer p=server.getPlayerList().getPlayer(entry.getKey());
                if(p==null || !p.isAlive() || !p.level().dimension().equals(VoidFarlands.UNDER_END) || end==null) { iterator.remove(); continue; }
                if(request.ready().isCompletedExceptionally() || server.getTickCount()-request.started()>600) {
                    iterator.remove();p.displayClientMessage(Component.literal("The return rift failed to stabilize. Try another pearl."),false);continue;
                }
                if(!request.ready().isDone() || end.getChunkSource().getChunkNow(6,-1)==null || end.getChunkSource().getChunkNow(6,0)==null) continue;
                // Vanilla End arrival platform: five-by-five obsidian floor at Y=48.
                for(int x=98;x<=102;x++) for(int z=-2;z<=2;z++) {
                    BlockPos floor=new BlockPos(x,48,z);
                    if(!end.getBlockState(floor).is(Blocks.OBSIDIAN)) end.setBlock(floor,Blocks.OBSIDIAN.defaultBlockState(),18);
                    for(int y=49;y<=51;y++) {
                        BlockPos air=new BlockPos(x,y,z);
                        if(!end.getBlockState(air).isAir()) end.setBlock(air,Blocks.AIR.defaultBlockState(),18);
                    }
                }
                p.stopRiding();p.fallDistance=0;p.setDeltaMovement(Vec3.ZERO);
                p.teleportTo(end,100.5,49,0.5,Set.of(),90,0,true);
                p.fallDistance=0;p.setDeltaMovement(Vec3.ZERO);
                p.displayClientMessage(Component.literal("The pearl tears open a path back to the End."),false);
                iterator.remove();
                if(Boolean.getBoolean("voidfarlands.diagnostics")) VoidFarlands.LOG.info("PEARL_RETURN {} to normal End platform",p.getName().getString());
                break; // At most one platform/transfer per tick; no blocking chunk requests.
            }
        });
    }
    public static boolean intercept(ThrownEnderpearl pearl) {
        if(!VoidFarlands.CONFIG.pearlReturnEnabled || !pearl.level().dimension().equals(VoidFarlands.UNDER_END) || pearl.getY()>=0) return false;
        if(!(pearl.getOwner() instanceof ServerPlayer p) || !p.isAlive() || !p.level().dimension().equals(VoidFarlands.UNDER_END)) return false;
        if(!pending.containsKey(p.getUUID())) {
            var server=p.level().getServer();var end=server.getLevel(Level.END);
            if(end==null) return false;
            var a=end.getChunkSource().getChunkFuture(6,-1,ChunkStatus.FULL,true);
            var b=end.getChunkSource().getChunkFuture(6,0,ChunkStatus.FULL,true);
            pending.put(p.getUUID(),new Request(CompletableFuture.allOf(a,b),server.getTickCount()));
            p.displayClientMessage(Component.literal("Your pearl opens a return rift..."),true);
        }
        pearl.discard(); // A thrown pearl is consumed normally; no duplicate impact teleport.
        return true;
    }
}
