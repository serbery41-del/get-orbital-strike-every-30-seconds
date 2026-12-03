package com.nullarena.mixin;

import com.nullarena.GuardManager;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.item.ItemStack;
import net.minecraft.server.network.ServerPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LivingEntity.class)
abstract class DeathProtectorMixin {
    @Unique private boolean nullArena$markedProtector;
    @Inject(method = "tryUseDeathProtector", at = @At("HEAD"))
    private void nullArena$beforePop(DamageSource source, CallbackInfoReturnable<Boolean> info) {
        LivingEntity self = (LivingEntity) (Object) this;
        ItemStack main = self.getMainHandStack();
        ItemStack selected = main.contains(DataComponentTypes.DEATH_PROTECTION) ? main : self.getOffHandStack();
        nullArena$markedProtector = GuardManager.isNullTotem(selected);
    }
    @Inject(method = "tryUseDeathProtector", at = @At("RETURN"))
    private void nullArena$afterPop(DamageSource source, CallbackInfoReturnable<Boolean> info) {
        if (info.getReturnValueZ() && nullArena$markedProtector && (Object) this instanceof ServerPlayerEntity player)
            GuardManager.popped(player);
        nullArena$markedProtector = false;
    }
}
