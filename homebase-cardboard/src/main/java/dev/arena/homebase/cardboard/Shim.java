package dev.arena.homebase.cardboard;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;

/** Fabric entry point: the gaps that Fabric API events cover. The rest are mixins. */
public final class Shim implements ModInitializer {
    @Override
    public void onInitialize() {
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> Events.loaded(entity));
        ServerChunkEvents.CHUNK_GENERATE.register((level, chunk) -> Events.generated(level, chunk.getPos().x, chunk.getPos().z));
        ServerTickEvents.END_SERVER_TICK.register(server -> Events.tick(server.getTickCount()));
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> Events.releaseTickets());
        UseEntityCallback.EVENT.register((player, level, hand, entity, hit) ->
            player instanceof ServerPlayer p && Events.interact(p, entity, hand == InteractionHand.OFF_HAND) ? InteractionResult.FAIL : InteractionResult.PASS);
    }
}
