package dev.arena.homebase.cardboard;

import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.block.FireBlock;
import net.minecraft.world.level.block.FarmBlock;
import net.minecraft.world.item.component.BlocksAttacks;
import net.minecraft.world.inventory.SmithingMenu;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.entity.projectile.hurtingprojectile.WitherSkull;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.npc.wanderingtrader.WanderingTrader;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Entity;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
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
    /** Loads every class the mixins change, so one that no longer applies fails at start-up instead of mid-game. */
    private static void audit() {
        Class<?>[] targets = {Animal.class, AnvilMenu.class, BlocksAttacks.class, ServerCommonPacketListenerImpl.class, ServerGamePacketListenerImpl.class,
            Entity.class, FarmBlock.class, FireBlock.class, LivingEntity.class, Mob.class, Player.class, SmithingMenu.class, StructureStart.class,
            Villager.class, WanderingTrader.class, WitherBoss.class, WitherSkull.class};
        System.out.println("HOMEBASE_SHIM_AUDIT ok " + targets.length);
    }

    @Override
    public void onInitialize() {
        if (Boolean.getBoolean("homebase.audit")) audit();
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> Events.loaded(entity));
        ServerChunkEvents.CHUNK_GENERATE.register((level, chunk) -> Events.generated(level, chunk.getPos().x, chunk.getPos().z));
        ServerTickEvents.END_SERVER_TICK.register(server -> Events.tick(server.getTickCount()));
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> Events.releaseTickets());
        UseEntityCallback.EVENT.register((player, level, hand, entity, hit) ->
            player instanceof ServerPlayer p && Events.interact(p, entity, hand == InteractionHand.OFF_HAND) ? InteractionResult.FAIL : InteractionResult.PASS);
    }
}
