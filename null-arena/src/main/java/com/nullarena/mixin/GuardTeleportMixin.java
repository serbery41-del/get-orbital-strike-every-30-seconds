package com.nullarena.mixin;

import com.nullarena.GuardManager;
import java.util.Set;
import net.minecraft.command.argument.EntityAnchorArgumentType;
import net.minecraft.entity.Entity;
import net.minecraft.network.packet.s2c.play.PositionFlag;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Hand;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.TeleportTarget;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Prevent VexBot's follow controller from randomly snap-teleporting NULL guards,
 * stop guards from ever swinging at/attacking fellow guards or allies, and align forward march gaze.
 */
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

    @Inject(method = "attack(Lnet/minecraft/entity/Entity;)V", at = @At("HEAD"), cancellable = true)
    private void nullArena$blockFriendlyGuardAttack(Entity target, CallbackInfo ci) {
        ServerPlayerEntity self = (ServerPlayerEntity) (Object) this;
        if (GuardManager.shouldBlockAttack(self, target)) {
            ci.cancel();
        }
    }

    @Inject(method = "swingHand(Lnet/minecraft/util/Hand;Z)V", at = @At("HEAD"), cancellable = true, require = 0)
    private void nullArena$blockFriendlyGuardSwing(Hand hand, boolean fromServerPlayer, CallbackInfo ci) {
        ServerPlayerEntity self = (ServerPlayerEntity) (Object) this;
        if (GuardManager.shouldSuppressFriendlySwing(self)) {
            ci.cancel();
        }
    }

    @Inject(
        method = "lookAt(Lnet/minecraft/command/argument/EntityAnchorArgumentType$EntityAnchor;Lnet/minecraft/util/math/Vec3d;)V",
        at = @At("HEAD"),
        cancellable = true,
        require = 0
    )
    private void nullArena$suppressServerPlayerLookAt(
            EntityAnchorArgumentType.EntityAnchor anchorPoint, Vec3d target, CallbackInfo ci) {
        if (GuardManager.shouldSuppressFollowGaze((ServerPlayerEntity) (Object) this)) {
            ci.cancel();
        }
    }

    @Inject(
        method = "lookAtEntity(Lnet/minecraft/command/argument/EntityAnchorArgumentType$EntityAnchor;Lnet/minecraft/entity/Entity;Lnet/minecraft/command/argument/EntityAnchorArgumentType$EntityAnchor;)V",
        at = @At("HEAD"),
        cancellable = true,
        require = 0
    )
    private void nullArena$suppressServerPlayerLookAtEntity(
            EntityAnchorArgumentType.EntityAnchor anchorPoint,
            Entity targetEntity,
            EntityAnchorArgumentType.EntityAnchor targetAnchor,
            CallbackInfo ci) {
        if (GuardManager.shouldSuppressFollowGaze((ServerPlayerEntity) (Object) this)) {
            ci.cancel();
        }
    }

    @Inject(method = "tick()V", at = @At("TAIL"), require = 0)
    private void nullArena$alignMarchGazeBeforePacketSync(CallbackInfo ci) {
        GuardManager.onBotEntityTickTail((ServerPlayerEntity) (Object) this);
    }
}
