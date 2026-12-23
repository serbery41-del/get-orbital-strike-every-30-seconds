package dev.arena.homebase.cardboard.mixin;

import dev.arena.homebase.cardboard.Events;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.BlocksAttacks;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;

@Mixin(BlocksAttacks.class)
abstract class BlocksAttacksMixin {
    @Inject(method = "disable", at = @At("TAIL"))
    private void homebase$shield(ServerLevel level, LivingEntity user, float seconds, ItemStack stack, CallbackInfo ci) {
        if (seconds > 0) Events.shieldDisabled(user, stack);
    }
}
