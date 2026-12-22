package dev.arena.homebase.cardboard.mixin;

import dev.arena.homebase.cardboard.Events;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;

@Mixin(LivingEntity.class)
abstract class LivingEntityMixin {
    @Inject(method = "checkTotemDeathProtection", at = @At("HEAD"), cancellable = true)
    private void homebase$totem(DamageSource source, CallbackInfoReturnable<Boolean> ci) {
        if (Events.resurrectCancelled((LivingEntity) (Object) this)) ci.setReturnValue(false);
    }

    @Unique private Vec3 homebase$before;

    @Inject(method = "knockback", at = @At("HEAD"))
    private void homebase$beforeKnockback(double strength, double x, double z, CallbackInfo ci) {
        homebase$before = ((LivingEntity) (Object) this).getDeltaMovement();
    }

    @Inject(method = "knockback", at = @At("TAIL"))
    private void homebase$knockback(double strength, double x, double z, CallbackInfo ci) {
        if (homebase$before != null) Events.knockback((LivingEntity) (Object) this, homebase$before);
    }
}
