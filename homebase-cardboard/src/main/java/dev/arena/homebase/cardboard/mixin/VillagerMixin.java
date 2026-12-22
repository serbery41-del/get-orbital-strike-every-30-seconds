package dev.arena.homebase.cardboard.mixin;

import dev.arena.homebase.cardboard.Events;
import net.minecraft.world.entity.npc.villager.AbstractVillager;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.wanderingtrader.WanderingTrader;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;

@Mixin({Villager.class, WanderingTrader.class})
abstract class VillagerMixin {
    @Inject(method = "updateTrades", at = @At("TAIL"))
    private void homebase$trades(CallbackInfo ci) {
        Events.trades((AbstractVillager) (Object) this);
    }
}
