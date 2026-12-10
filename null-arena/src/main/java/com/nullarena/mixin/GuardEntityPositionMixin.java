package com.nullarena.mixin;

import com.nullarena.GuardManager;
import net.minecraft.entity.Entity;
import net.minecraft.server.network.ServerPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Catch direct refreshPositionAndAngles / setPosition catch-up snaps from VexBot follow goals. */
@Mixin(Entity.class)
abstract class GuardEntityPositionMixin {
    @Inject(method = "refreshPositionAndAngles(DDDFF)V", at = @At("HEAD"), cancellable = true)
    private void nullArena$guardRefreshPos(double x, double y, double z, float yaw, float pitch, CallbackInfo ci) {
        if ((Object) this instanceof ServerPlayerEntity player
                && player.age >= 1
                && GuardManager.shouldBlockTeleport(player, player.getEntityWorld(), x, y, z)) {
            ci.cancel();
        }
    }

    @Inject(method = "setPosition(DDD)V", at = @At("HEAD"), cancellable = true)
    private void nullArena$guardSetPos(double x, double y, double z, CallbackInfo ci) {
        if ((Object) this instanceof ServerPlayerEntity player
                && player.age >= 1
                && GuardManager.shouldBlockTeleport(player, player.getEntityWorld(), x, y, z)) {
            ci.cancel();
        }
    }
}
