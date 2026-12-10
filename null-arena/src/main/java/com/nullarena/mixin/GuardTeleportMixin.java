package com.nullarena.mixin;

import com.nullarena.GuardManager;
import java.util.Set;
import net.minecraft.network.packet.s2c.play.PositionFlag;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.world.TeleportTarget;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Prevent VexBot's follow controller from randomly snap-teleporting NULL guards to their owner. */
@Mixin(ServerPlayerEntity.class)
abstract class GuardTeleportMixin {
    @Inject(
        method = "teleport(Lnet/minecraft/server/world/ServerWorld;DDDLjava/util/Set;FFZ)Z",
        at = @At("HEAD"),
        cancellable = true
    )
    private void nullArena$guardTeleport(
            ServerWorld world, double destX, double destY, double destZ,
            Set<PositionFlag> flags, float yaw, float pitch, boolean resetCamera,
            CallbackInfoReturnable<Boolean> cir) {
        ServerPlayerEntity self = (ServerPlayerEntity) (Object) this;
        if (GuardManager.shouldBlockTeleport(self, world, destX, destY, destZ)) {
            cir.setReturnValue(false);
        }
    }

    @Inject(
        method = "teleportTo(Lnet/minecraft/world/TeleportTarget;)Lnet/minecraft/server/network/ServerPlayerEntity;",
        at = @At("HEAD"),
        cancellable = true
    )
    private void nullArena$guardTeleportTo(
            TeleportTarget target, CallbackInfoReturnable<ServerPlayerEntity> cir) {
        ServerPlayerEntity self = (ServerPlayerEntity) (Object) this;
        if (target != null && GuardManager.shouldBlockTeleport(
                self, target.world(), target.position().x, target.position().y, target.position().z)) {
            cir.setReturnValue(self);
        }
    }

    @Inject(method = "requestTeleport(DDD)V", at = @At("HEAD"), cancellable = true)
    private void nullArena$guardRequestTeleport(double destX, double destY, double destZ, CallbackInfo ci) {
        ServerPlayerEntity self = (ServerPlayerEntity) (Object) this;
        if (GuardManager.shouldBlockTeleport(self, self.getEntityWorld(), destX, destY, destZ)) {
            ci.cancel();
        }
    }

    @Inject(method = "requestTeleportOffset(DDD)V", at = @At("HEAD"), cancellable = true)
    private void nullArena$guardRequestTeleportOffset(double offsetX, double offsetY, double offsetZ, CallbackInfo ci) {
        ServerPlayerEntity self = (ServerPlayerEntity) (Object) this;
        if (GuardManager.shouldBlockTeleport(
                self, self.getEntityWorld(), self.getX() + offsetX, self.getY() + offsetY, self.getZ() + offsetZ)) {
            ci.cancel();
        }
    }
}
