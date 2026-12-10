package com.nullarena.mixin;

import com.nullarena.GuardManager;
import com.nullarena.PearlCannon;
import net.minecraft.entity.projectile.thrown.EnderPearlEntity;
import net.minecraft.util.hit.HitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Refuse impact teleport if ownership or the active squad changed mid-flight. */
@Mixin(EnderPearlEntity.class)
abstract class OrbitalPearlMixin {
    @Unique private boolean nullArena$authorizedPearl;

    @Inject(method = "onCollision", at = @At("HEAD"), cancellable = true)
    private void nullArena$verifyPearl(HitResult hit, CallbackInfo ci) {
        EnderPearlEntity pearl = (EnderPearlEntity) (Object) this;
        if (!PearlCannon.allowImpact(pearl)) {
            pearl.discard();
            ci.cancel();
            return;
        }
        nullArena$authorizedPearl = true;
        GuardManager.beginAuthorizedTeleport();
    }

    @Inject(method = "onCollision", at = @At("RETURN"))
    private void nullArena$reportImpact(HitResult hit, CallbackInfo ci) {
        if (nullArena$authorizedPearl) {
            nullArena$authorizedPearl = false;
            GuardManager.endAuthorizedTeleport();
        }
        PearlCannon.reportImpact((EnderPearlEntity) (Object) this);
    }
}
